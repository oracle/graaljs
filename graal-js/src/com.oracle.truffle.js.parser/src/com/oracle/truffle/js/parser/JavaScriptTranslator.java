/*
 * Copyright (c) 2018, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * The Universal Permissive License (UPL), Version 1.0
 *
 * Subject to the condition set forth below, permission is hereby granted to any
 * person obtaining a copy of this software, associated documentation and/or
 * data (collectively the "Software"), free of charge and under any and all
 * copyright rights in the Software, and any and all patent rights owned or
 * freely licensable by each licensor hereunder covering either (i) the
 * unmodified Software as contributed to or provided by such licensor, or (ii)
 * the Larger Works (as defined below), to deal in both
 *
 * (a) the Software, and
 *
 * (b) any piece of software and/or hardware listed in the lrgrwrks.txt file if
 * one is included with the Software each a "Larger Work" to which the Software
 * is contributed by such licensors),
 *
 * without restriction, including without limitation the rights to copy, create
 * derivative works of, display, perform, and distribute the Software and make,
 * use, sell, offer for sale, import, export, have made, and have sold the
 * Software and the Larger Work(s), and to sublicense the foregoing rights on
 * either these or other terms.
 *
 * This license is subject to the following condition:
 *
 * The above copyright notice and either this complete permission notice or at a
 * minimum a reference to the UPL must be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.oracle.truffle.js.parser;

import java.util.List;

import org.graalvm.polyglot.SandboxPolicy;

import com.oracle.js.parser.ir.FunctionNode;
import com.oracle.js.parser.ir.LexicalContext;
import com.oracle.js.parser.ir.Scope;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.function.JSFunctionExpressionNode;
import com.oracle.truffle.js.parser.env.Environment;
import com.oracle.truffle.js.parser.env.EvalEnvironment;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSLanguageOptions;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.objects.JSModuleData;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;

public final class JavaScriptTranslator {

    private static Translator newTranslator(LexicalContext lc, NodeFactory factory, JSContext context, Source source,
                    List<String> argumentNames, int prologLength, Environment env, boolean isParentStrict, ScriptOrModule script) {
        return context.getLanguageOptions().bytecodeInterpreter()
                        ? new BytecodeTranslator(lc, factory, context, source, argumentNames, prologLength, env, isParentStrict, script)
                        : new GraalJSTranslator(lc, factory, context, source, argumentNames, prologLength, env, isParentStrict, script);
    }

    private static Translator newTranslator(NodeFactory factory, JSContext context, Source source,
                    int prologLength, Environment env, boolean isParentStrict, ScriptOrModule script) {
        return context.getLanguageOptions().bytecodeInterpreter()
                        ? new BytecodeTranslator(factory, context, source, prologLength, env, isParentStrict, script)
                        : new GraalJSTranslator(factory, context, source, prologLength, env, isParentStrict, script);
    }

    public static ScriptNode translateScript(NodeFactory factory, JSContext context, Source source, boolean isParentStrict, String prologue, String epilogue) {
        return translateScript(factory, context, source, isParentStrict, prologue, epilogue, null);
    }

    public static ScriptNode translateScript(NodeFactory factory, JSContext context, Source source, boolean isParentStrict, String prologue,
                    String epilogue, List<String> argumentNames) {
        ScriptOrModule script = factory.createScript(context, source);
        return translateScript(factory, context, null, source, isParentStrict, false, false, false, null, prologue, epilogue, argumentNames, script);
    }

    public static ScriptNode translateEvalScript(NodeFactory factory, JSContext context, Source source, boolean isParentStrict, DirectEvalContext directEval, ScriptOrModule activeScriptOrModule) {
        Environment parentEnv = directEval == null ? null : directEval.env;
        EvalEnvironment env = new EvalEnvironment(parentEnv, factory, context, directEval != null);
        boolean evalInFunction = parentEnv != null && (parentEnv.function() == null || !parentEnv.function().isGlobal());
        return translateScript(factory, context, env, source, isParentStrict, true, evalInFunction, false, directEval, "", "", null, activeScriptOrModule);
    }

    public static ScriptNode translateInlineScript(NodeFactory factory, JSContext context, Environment env, Source source, boolean isParentStrict, ScriptOrModule activeScriptOrModule) {
        boolean evalInFunction = env != null && env.getParent() != null;
        return translateScript(factory, context, env, source, isParentStrict, true, evalInFunction, true, null, "", "", null, activeScriptOrModule);
    }

    private static ScriptNode translateScript(NodeFactory factory, JSContext context, Environment env, Source source, boolean isParentStrict,
                    boolean isEval, boolean evalInFunction, boolean isInline, DirectEvalContext directEval, String prologue, String epilogue, List<String> argumentNames,
                    ScriptOrModule activeScriptOrModule) {
        Scope parentScope = directEval == null ? null : directEval.scope;
        FunctionNode parserFunctionNode = GraalJSParserHelper.parseScript(context, source, context.getParserOptions().withStrict(isParentStrict), isEval, evalInFunction, parentScope, prologue,
                        epilogue, argumentNames);
        JSLanguageOptions languageOptions = context.getLanguageOptions();
        Source src = applyExplicitSourceURL(source, parserFunctionNode, languageOptions);
        LexicalContext lc = new LexicalContext();
        if (directEval != null && directEval.enclosingClass != null) {
            lc.push(directEval.enclosingClass);
        }
        ScriptOrModule script = activeScriptOrModule != null ? activeScriptOrModule : factory.createScript(context, source);
        boolean sourceWideBytecode = languageOptions.bytecodeInterpreter() && !isInline;
        if (sourceWideBytecode) {
            return BytecodeSourceUnit.createScript(factory, context, source, src, isParentStrict, isEval, evalInFunction, directEval, prologue, epilogue,
                            argumentNames, script, parserFunctionNode);
        }
        Translator translator = newTranslator(lc, factory, context, src, argumentNames, prologue.length(), env, isParentStrict, script);
        return translateScript(translator, parserFunctionNode);
    }

    private static Source applyExplicitSourceURL(Source source, FunctionNode parserFunctionNode, JSLanguageOptions languageOptions) {
        String explicitURL = parserFunctionNode.getSource().getExplicitURL();
        if (explicitURL != null) {
            boolean internal = source.isInternal() || (explicitURL.startsWith(JavaScriptLanguage.INTERNAL_SOURCE_URL_PREFIX) &&
                            languageOptions.sandboxPolicy() == SandboxPolicy.TRUSTED);
            if (!(explicitURL.equals(source.getName()) && internal == source.isInternal())) {
                return Source.newBuilder(source).name(explicitURL).internal(internal).build();
            }
        }
        return source;
    }

    public static ScriptNode translateFunction(NodeFactory factory, JSContext context, Environment env, Source source, boolean isParentStrict,
                    com.oracle.js.parser.ir.FunctionNode rootNode) {
        return translateFunction(factory, context, env, source, 0, isParentStrict, rootNode);
    }

    public static ScriptNode translateFunction(NodeFactory factory, JSContext context, Environment env, Source source, int prologLength, boolean isParentStrict,
                    com.oracle.js.parser.ir.FunctionNode rootNode) {
        ScriptOrModule script = factory.createScript(context, source);
        Translator translator = newTranslator(factory, context, source, prologLength, env, isParentStrict, script);
        return translateScript(translator, rootNode);
    }

    public static JSModuleData translateModule(NodeFactory factory, JSContext context, Source source) {
        FunctionNode parsed = GraalJSParserHelper.parseModule(context, source, context.getParserOptions().withStrict(true));
        JSModuleData moduleData = new JSModuleData(parsed.getModule(), context, source);
        if (context.getLanguageOptions().bytecodeInterpreter()) {
            BytecodeSourceUnit.createModule(factory, context, source, moduleData, parsed);
            return moduleData;
        }
        Translator translator = newTranslator(factory, context, source, 0, null, true, moduleData);
        return translateModule(translator, parsed, moduleData);
    }

    private static ScriptNode translateScript(Translator translator, FunctionNode functionNode) {
        if (!functionNode.isScript()) {
            throw new IllegalArgumentException("root function node is not a script");
        }
        JSFunctionExpressionNode functionExpression = (JSFunctionExpressionNode) translator.transformFunction(functionNode);
        JSFunctionData functionData = functionExpression.getFunctionData();
        ScriptNode script = ScriptNode.fromFunctionData(functionData);
        return script;
    }

    private static JSModuleData translateModule(Translator translator, com.oracle.js.parser.ir.FunctionNode functionNode, JSModuleData moduleData) {
        if (!functionNode.isModule()) {
            throw new IllegalArgumentException("root function node is not a module");
        }
        JSFunctionExpressionNode functionExpression = (JSFunctionExpressionNode) translator.transformFunction(functionNode);
        JSFunctionData functionData = functionExpression.getFunctionData();
        moduleData.setFunctionData(functionData);
        return moduleData;
    }
}
