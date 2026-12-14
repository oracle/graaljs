/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import com.oracle.js.parser.ir.ClassNode;
import com.oracle.js.parser.ir.FunctionNode;
import com.oracle.js.parser.ir.LexicalContext;
import com.oracle.js.parser.ir.Scope;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.bytecode.BytecodeParser;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JSFrameDescriptor;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.parser.env.Environment;
import com.oracle.truffle.js.parser.env.EvalEnvironment;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSParserOptions;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.objects.JSModuleData;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;

/**
 * Owns all bytecode roots translated from one source. The retained bytecode parser reparses the
 * source and creates a transient translation pass instead of retaining the parser IR and
 * {@link ParseResult} closure graph.
 */
final class BytecodeSourceUnit implements BytecodeParser<JSBytecodeRootNodeGen.Builder> {

    private static final Comparator<RootPlan> ROOT_ORDER = Comparator.comparingInt((RootPlan plan) -> plan.functionId).thenComparingInt(plan -> plan.role.ordinal());

    private final TranslationRecipe recipe;
    private final IdentityRepository identities = new IdentityRepository();
    private FunctionNode initialTree;

    private BytecodeSourceUnit(TranslationRecipe recipe, FunctionNode initialTree) {
        this.recipe = recipe;
        this.initialTree = initialTree;
    }

    static ScriptNode createScript(NodeFactory factory, JSContext context, Source parseSource, Source source, boolean isParentStrict, boolean isEval,
                    boolean evalInFunction, DirectEvalContext directEval, String prologue, String epilogue, List<String> argumentNames, ScriptOrModule script,
                    FunctionNode initialTree) {
        Environment parentEnvironment = directEval == null ? null : directEval.env;
        Scope parentScope = directEval == null ? null : directEval.scope;
        ClassNode enclosingClass = directEval == null ? null : directEval.enclosingClass;
        ScriptRecipe recipe = new ScriptRecipe(factory, context, parseSource, source, context.getParserOptions().withStrict(isParentStrict), isParentStrict, isEval,
                        evalInFunction, directEval != null, parentEnvironment, parentScope, enclosingClass, prologue, epilogue,
                        argumentNames == null ? null : List.copyOf(argumentNames), initialTree.getSource().getExplicitURL(), script);
        BytecodeSourceUnit sourceUnit = new BytecodeSourceUnit(recipe, initialTree);
        JSFunctionData entryFunctionData = sourceUnit.create();
        // fromFunctionData eagerly initializes the entry call target, after create() has
        // emitted and bound the bytecode roots. This also covers eval and the wrapper used by Function
        // constructors; requesting the target during translation would be too early.
        return ScriptNode.fromFunctionData(entryFunctionData);
    }

    static JSFunctionData createModule(NodeFactory factory, JSContext context, Source source, JSModuleData moduleData, FunctionNode initialTree) {
        ModuleRecipe recipe = new ModuleRecipe(factory, context, source, context.getParserOptions().withStrict(true), moduleData);
        BytecodeSourceUnit sourceUnit = new BytecodeSourceUnit(recipe, initialTree);
        JSFunctionData entryFunctionData = sourceUnit.create();
        moduleData.setFunctionData(entryFunctionData);
        return entryFunctionData;
    }

    private JSFunctionData create() {
        JSContext context = recipe.context();
        BytecodeRootNodes<JSBytecodeRootNode> roots = JSBytecodeRootNodeGen.create(context.getLanguage(), context.getLanguageOptions().bytecodeConfig(), this);
        publish(roots);
        return identities.functions.get(0);
    }

    @Override
    public void parse(JSBytecodeRootNodeGen.Builder builder) {
        FunctionNode tree = initialTree;
        initialTree = null;
        if (tree == null) {
            tree = recipe.parse();
        }
        TranslationPass pass = new TranslationPass(identities);
        try {
            BytecodeTranslator translator = recipe.newTranslator(pass);
            translator.translateSource(tree, builder);
            pass.finish();
        } finally {
            tree = null;
        }
    }

    private void publish(BytecodeRootNodes<JSBytecodeRootNode> roots) {
        if (!identities.frozen) {
            throw new IllegalStateException("initial bytecode translation did not complete");
        }
        if (roots.count() != identities.roots.size()) {
            throw new IllegalStateException("unexpected bytecode root count: " + roots.count() + " != " + identities.roots.size());
        }
        for (RootEntry entry : identities.roots) {
            JSBytecodeRootNode root = roots.getNode(entry.rootIndex);
            JSFunctionData functionData = identities.functions.get(entry.functionId);
            root.setFunctionData(functionData, entry.internalName, recipe.scriptOrModule());
        }
        for (RootEntry entry : identities.roots) {
            if (entry.role == RootRole.FUNCTION) {
                JSBytecodeRootNode root = roots.getNode(entry.rootIndex);
                JSFunctionData functionData = identities.functions.get(entry.functionId);
                if (functionData.setRootNode(root) != root) {
                    throw new IllegalStateException("function root was already initialized: " + entry.functionId);
                }
            }
        }
        RootEntry moduleLink = identities.findRoot(0, RootRole.MODULE_LINK);
        if (moduleLink != null) {
            RootEntry moduleEval = Objects.requireNonNull(identities.findRoot(0, RootRole.MODULE_EVAL));
            JSBytecodeRootNode linkRoot = roots.getNode(moduleLink.rootIndex);
            JSBytecodeRootNode evalRoot = roots.getNode(moduleEval.rootIndex);
            JSFunctionData functionData = identities.functions.get(0);
            CallTarget evalTarget = evalRoot.getCallTarget();
            CallTarget linkTarget = linkRoot.getCallTarget();
            if (functionData.setRootNode(linkRoot) != linkRoot || functionData.setCallTarget(evalTarget) != evalTarget || functionData.setConstructTarget(linkTarget) != linkTarget) {
                throw new IllegalStateException("module roots were already initialized");
            }
        }
        identities.roots = null;
        if (Boolean.getBoolean("truffle.js.dump")) {
            for (JSBytecodeRootNode root : roots.getNodes()) {
                System.out.println(root.dump());
            }
        }
    }

    interface TranslationRecipe {
        NodeFactory factory();

        JSContext context();

        Source source();

        ScriptOrModule scriptOrModule();

        FunctionNode parse();

        BytecodeTranslator newTranslator(TranslationPass pass);
    }

    record ScriptRecipe(NodeFactory factory, JSContext context, Source parseSource, Source source, JSParserOptions parserOptions, boolean parentStrict,
                    boolean eval, boolean evalInFunction, boolean directEval, Environment parentEnvironment, Scope parentScope, ClassNode enclosingClass, String prologue,
                    String epilogue, List<String> argumentNames, String explicitURL,
                    ScriptOrModule scriptOrModule) implements TranslationRecipe {

        @Override
        public FunctionNode parse() {
            FunctionNode parsed = GraalJSParserHelper.reparseScript(context, parseSource, parserOptions, eval, evalInFunction, parentScope, prologue, epilogue, argumentNames);
            if (!Objects.equals(parsed.getSource().getExplicitURL(), explicitURL)) {
                throw new IllegalStateException("sourceURL changed while reparsing " + parseSource.getName());
            }
            return parsed;
        }

        @Override
        public BytecodeTranslator newTranslator(TranslationPass pass) {
            LexicalContext lexicalContext = new LexicalContext();
            if (enclosingClass != null) {
                lexicalContext.push(enclosingClass);
            }
            Environment environment = eval ? new EvalEnvironment(parentEnvironment, factory, context, directEval) : null;
            return new BytecodeTranslator(lexicalContext, factory, context, source, argumentNames, prologue.length(), environment, parentStrict, scriptOrModule, pass);
        }
    }

    record ModuleRecipe(NodeFactory factory, JSContext context, Source source, JSParserOptions parserOptions, JSModuleData scriptOrModule) implements TranslationRecipe {

        @Override
        public FunctionNode parse() {
            return GraalJSParserHelper.reparseModule(context, source, parserOptions);
        }

        @Override
        public BytecodeTranslator newTranslator(TranslationPass pass) {
            return new BytecodeTranslator(factory, context, source, 0, null, true, scriptOrModule, pass);
        }
    }

    enum RootRole {
        FUNCTION,
        MODULE_LINK,
        MODULE_EVAL
    }

    record RootEntry(int rootIndex, int functionId, RootRole role, TruffleString internalName) {
    }

    record RootPlan(int functionId, RootRole role, TruffleString internalName, ParseResult.Expr emitter) {
        void emit(JSBytecodeRootNodeGen.Builder builder) {
            emitter.accept(builder);
        }
    }

    private static final class IdentityRepository {
        private final List<JSFunctionData> functions = new ArrayList<>();
        private List<RootEntry> roots = new ArrayList<>();
        private final List<Object> templateIdentities = new ArrayList<>();
        private final List<FrameDescriptor> frames = new ArrayList<>();
        private boolean frozen;

        void reset() {
            functions.clear();
            roots.clear();
            templateIdentities.clear();
            frames.clear();
        }

        RootEntry findRoot(int functionId, RootRole role) {
            for (RootEntry root : roots) {
                if (root.functionId == functionId && root.role == role) {
                    return root;
                }
            }
            return null;
        }
    }

    static final class TranslationPass {
        private final IdentityRepository identities;
        private final boolean replay;
        private final List<RootPlan> roots = new ArrayList<>();
        private final IdentityHashMap<JSFrameDescriptor, FrameDescriptor> resolvedFrames = new IdentityHashMap<>();
        private int functionCursor;
        private int templateCursor;
        private int frameCursor;

        TranslationPass(IdentityRepository identities) {
            this.identities = identities;
            this.replay = identities.frozen;
            if (!replay) {
                identities.reset();
            }
        }

        int enterFunction() {
            int functionId = functionCursor++;
            if (!replay) {
                while (identities.functions.size() <= functionId) {
                    identities.functions.add(null);
                }
            }
            return functionId;
        }

        JSFunctionData resolveFunctionData(int functionId, Supplier<JSFunctionData> factory) {
            if (replay) {
                return identities.functions.get(functionId);
            }
            JSFunctionData functionData = factory.get();
            identities.functions.set(functionId, functionData);
            return functionData;
        }

        void addRoot(int functionId, RootRole role, TruffleString internalName, ParseResult.Expr emitter) {
            roots.add(new RootPlan(functionId, role, internalName, emitter));
        }

        Object nextTemplateIdentity() {
            int index = templateCursor++;
            if (replay) {
                if (index >= identities.templateIdentities.size()) {
                    throw mismatch("additional tagged template", index);
                }
                return identities.templateIdentities.get(index);
            }
            Object identity = new Object();
            identities.templateIdentities.add(identity);
            return identity;
        }

        FrameDescriptor canonicalizeFrame(JSFrameDescriptor logicalDescriptor) {
            FrameDescriptor resolved = resolvedFrames.get(logicalDescriptor);
            if (resolved != null) {
                return resolved;
            }
            FrameDescriptor fresh = logicalDescriptor.toFrameDescriptor();
            int index = frameCursor++;
            if (replay) {
                resolved = identities.frames.get(index);
            } else {
                resolved = fresh;
                identities.frames.add(resolved);
            }
            resolvedFrames.put(logicalDescriptor, resolved);
            return resolved;
        }

        void emitRoots(JSBytecodeRootNodeGen.Builder builder) {
            roots.sort(ROOT_ORDER);
            if (!replay) {
                for (int i = 0; i < roots.size(); i++) {
                    RootPlan plan = roots.get(i);
                    identities.roots.add(new RootEntry(i, plan.functionId, plan.role, plan.internalName));
                }
            }
            for (RootPlan root : roots) {
                root.emit(builder);
            }
        }

        void finish() {
            if (!replay) {
                identities.frozen = true;
            }
        }

        private static IllegalStateException mismatch(String kind, int index) {
            return new IllegalStateException("non-deterministic bytecode reparse: " + kind + " at " + index);
        }
    }
}
