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

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.UnaryOperator;

import com.oracle.js.parser.Lexer;
import com.oracle.js.parser.Token;
import com.oracle.js.parser.TokenType;
import com.oracle.js.parser.ir.AccessNode;
import com.oracle.js.parser.ir.BaseNode;
import com.oracle.js.parser.ir.BinaryNode;
import com.oracle.js.parser.ir.Block;
import com.oracle.js.parser.ir.BlockExpression;
import com.oracle.js.parser.ir.BlockStatement;
import com.oracle.js.parser.ir.CallNode;
import com.oracle.js.parser.ir.CaseNode;
import com.oracle.js.parser.ir.CatchNode;
import com.oracle.js.parser.ir.ClassElement;
import com.oracle.js.parser.ir.ClassNode;
import com.oracle.js.parser.ir.DebuggerNode;
import com.oracle.js.parser.ir.Expression;
import com.oracle.js.parser.ir.ExpressionStatement;
import com.oracle.js.parser.ir.ForNode;
import com.oracle.js.parser.ir.FunctionNode;
import com.oracle.js.parser.ir.IdentNode;
import com.oracle.js.parser.ir.IfNode;
import com.oracle.js.parser.ir.IndexNode;
import com.oracle.js.parser.ir.JoinPredecessorExpression;
import com.oracle.js.parser.ir.LexicalContext;
import com.oracle.js.parser.ir.LiteralNode;
import com.oracle.js.parser.ir.LoopNode;
import com.oracle.js.parser.ir.Module;
import com.oracle.js.parser.ir.Module.ImportEntry;
import com.oracle.js.parser.ir.Module.ImportPhase;
import com.oracle.js.parser.ir.Module.ModuleRequest;
import com.oracle.js.parser.ir.ObjectNode;
import com.oracle.js.parser.ir.OptionalExpression;
import com.oracle.js.parser.ir.ParameterNode;
import com.oracle.js.parser.ir.PropertyNode;
import com.oracle.js.parser.ir.Scope;
import com.oracle.js.parser.ir.Statement;
import com.oracle.js.parser.ir.SwitchNode;
import com.oracle.js.parser.ir.Symbol;
import com.oracle.js.parser.ir.TemplateLiteralNode;
import com.oracle.js.parser.ir.TernaryNode;
import com.oracle.js.parser.ir.TryNode;
import com.oracle.js.parser.ir.UnaryNode;
import com.oracle.js.parser.ir.VarNode;
import com.oracle.js.parser.ir.WithNode;
import com.oracle.js.parser.ir.visitor.NodeVisitor;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.instrumentation.StandardTags;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JSFrameDescriptor;
import com.oracle.truffle.js.nodes.JSFrameSlot;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.NodeFactory.BinaryOperation;
import com.oracle.truffle.js.nodes.NodeFactory.UnaryOperation;
import com.oracle.truffle.js.nodes.access.DeclareGlobalNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.nodes.control.BreakTarget;
import com.oracle.truffle.js.nodes.control.ContinueTarget;
import com.oracle.truffle.js.parser.BytecodeSourceUnit.RootRole;
import com.oracle.truffle.js.parser.BytecodeSourceUnit.TranslationPass;
import com.oracle.truffle.js.parser.env.BlockEnvironment;
import com.oracle.truffle.js.parser.env.DebugEnvironment;
import com.oracle.truffle.js.parser.env.Environment;
import com.oracle.truffle.js.parser.env.Environment.AbstractFrameVarRef;
import com.oracle.truffle.js.parser.env.Environment.FrameSlotVarRef;
import com.oracle.truffle.js.parser.env.Environment.VarRef;
import com.oracle.truffle.js.parser.env.EvalEnvironment;
import com.oracle.truffle.js.parser.env.FunctionEnvironment;
import com.oracle.truffle.js.parser.env.FunctionEnvironment.JumpTargetCloseable;
import com.oracle.truffle.js.parser.env.GlobalEnvironment;
import com.oracle.truffle.js.parser.env.PrivateEnvironment;
import com.oracle.truffle.js.parser.env.StrictEnvironment;
import com.oracle.truffle.js.parser.env.WithEnvironment;
import com.oracle.truffle.js.parser.internal.ir.debug.PrintVisitor;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.JSRuntime;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.array.ScriptArray;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.objects.JSAttributes;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.InternalSlotId;

/**
 * Translates a JS parse tree into a bytecode format.
 */
@SuppressWarnings({"try", "static-method", "hiding"})
public final class BytecodeTranslator extends com.oracle.js.parser.ir.visitor.TranslatorNodeVisitor<LexicalContext, ParseResult.Expr> implements Translator {

    public static final String SUPER_CALLED_TWICE = "super() called twice";
    public static final String UNSUPPORTED_REFERENCE_TO_SUPER = "Unsupported reference to 'super'";
    public static final String INVALID_LHS = "Invalid left-hand side in assignment";
    public static final String LINE__ = "__LINE__";
    public static final String FILE__ = "__FILE__";
    public static final String DIR__ = "__DIR__";
    public static final String ARGUMENTS = "arguments";

    public static final ParseResult.Expr[] EMPTY_EXPR_ARRAY = new ParseResult.Expr[0];

    private static final int TAG_EXPRESSION = 1 << 0;
    private static final int TAG_STATEMENT = 1 << 1;
    private static final int TAG_CALL = 1 << 2;
    private static final int TAG_ROOT_BODY = 1 << 3;
    private static final int TAG_ROOT = 1 << 4;
    private static final Class<?>[][] TAGS_BY_MASK = createTagsByMask();

    private static final InternalSlotId APPLY_CALL_ARGUMENTS = new InternalSlotId("apply-call-arguments", 0);

    private static final boolean DumpBytecode = Boolean.getBoolean("truffle.js.dump");

    private Environment environment;
    protected final JSContext context;
    protected final NodeFactory nodeFactory;
    protected final BytecodeFactory factory;
    protected final Source source;
    protected final List<String> argumentNames;
    protected final int sourceLength;
    protected final int prologLength;
    protected final ScriptOrModule activeScriptOrModule;
    private final boolean isParentStrict;
    private final TranslationPass translationPass;
    private UsingScopeInfo currentUsingScope;

    private static final class UsingScopeInfo {
        final VarRef capabilityVar;
        final VarRef errorVar;
        final boolean async;

        UsingScopeInfo(VarRef capabilityVar, VarRef errorVar, boolean async) {
            this.capabilityVar = capabilityVar;
            this.errorVar = errorVar;
            this.async = async;
        }
    }

    private abstract static class ChainExpr implements ParseResult.Expr {
        @Override
        public final void accept(JSBytecodeRootNodeGen.Builder b) {
            throw new UnsupportedOperationException("ChainExpr requires a short-circuit label");
        }
    }

    private record OptionalChainResult(ParseResult.Expr value, ParseResult.Reference reference) {
        OptionalChainResult(ParseResult.Expr value) {
            this(value, null);
        }
    }

    private record ModuleBodyParts(ParseResult.Void linkBody, ParseResult.Expr evalBody, JSFrameSlot blockScopeSlot) {
    }

    private record TranslatedFunctionBody(ParseResult.Expr body, ModuleBodyParts moduleParts) implements ParseResult.Expr {
        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            body.accept(b);
        }

        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
            body.accept(b, shortCircuitLabel);
        }
    }

    private record ScopedReference(ParseResult.Reference reference, ScopedValue receiver, ParseResult.Expr read) {
        void bind(JSBytecodeRootNodeGen.Builder b) {
            receiver.bind(b, reference.receiver());
        }

        void bind(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
            receiver.bind(b, reference.receiver(), shortCircuitLabel);
        }
    }

    private static ScopedReference createScopedReference(ParseResult.Reference reference, String name) {
        ScopedValue receiver = ScopedValue.create(name);
        return new ScopedReference(reference, receiver, reference.readWithReceiver(receiver));
    }

    private static ScopedReference createScopedCallReference(ParseResult.Reference reference, String name) {
        ScopedValue receiver = ScopedValue.create(name);
        return new ScopedReference(reference, receiver, reference.readForCallWithReceiver(receiver));
    }

    BytecodeTranslator(LexicalContext lc, NodeFactory factory, JSContext context, Source source, List<String> argumentNames, int prologLength, Environment environment,
                    boolean isParentStrict, ScriptOrModule scriptOrModule) {
        this(lc, factory, context, source, argumentNames, prologLength, environment, isParentStrict, scriptOrModule, null);
    }

    BytecodeTranslator(LexicalContext lc, NodeFactory factory, JSContext context, Source source, List<String> argumentNames, int prologLength, Environment environment,
                    boolean isParentStrict, ScriptOrModule scriptOrModule, TranslationPass translationPass) {
        super(lc);
        this.context = context;
        this.environment = environment;
        this.nodeFactory = factory;
        this.factory = BytecodeFactory.getDefaultInstance();
        this.source = source;
        this.argumentNames = argumentNames;
        this.isParentStrict = isParentStrict;
        this.sourceLength = source.getCharacters().length();
        this.prologLength = prologLength;
        this.activeScriptOrModule = scriptOrModule;
        this.translationPass = translationPass;
    }

    BytecodeTranslator(NodeFactory factory, JSContext context, Source source, int prologLength, Environment environment, boolean isParentStrict, ScriptOrModule scriptOrModule) {
        this(new LexicalContext(), factory, context, source, null, prologLength, environment, isParentStrict, scriptOrModule, null);
    }

    BytecodeTranslator(NodeFactory factory, JSContext context, Source source, int prologLength, Environment environment, boolean isParentStrict, ScriptOrModule scriptOrModule,
                    TranslationPass translationPass) {
        this(new LexicalContext(), factory, context, source, null, prologLength, environment, isParentStrict, scriptOrModule, translationPass);
    }

    protected ParseResult.Expr transform(com.oracle.js.parser.ir.Node node) {
        if (node != null) {
            return node.accept(this);
        }
        return null;
    }

    private ParseResult.Bool createIsNullish(ParseResult.Expr value) {
        return ParseResult.bool(b -> {
            b.beginIsNullish();
            value.accept(b);
            b.endIsNullish();
        });
    }

    private void emitShortCircuitIfNullish(ParseResult.Expr value, JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
        b.beginIfThen();
        createIsNullish(value).accept(b);
        b.emitBranch(shortCircuitLabel);
        b.endIfThen();
    }

    private static boolean isOptionalChainSpine(Expression node) {
        Expression current = node;
        while (current instanceof JoinPredecessorExpression join) {
            current = join.getExpression();
        }
        if (current instanceof CallNode callNode) {
            return callNode.isOptional() || (!callNode.getFunction().isParenthesized() && (callNode.isOptionalChain() || isOptionalChainSpine(callNode.getFunction())));
        }
        return current instanceof OptionalExpression optional && optional.isOptionalChain();
    }

    private OptionalChainResult lowerOptionalBase(Expression node) {
        if (node instanceof JoinPredecessorExpression join) {
            return lowerOptionalBase(join.getExpression());
        }
        if (isOptionalChainSpine(node)) {
            return lowerOptionalChain(node);
        }
        if (node instanceof BaseNode baseNode) {
            // Share the lowered base/key between value reads and reference calls.
            ParseResult.Reference reference = lowerReference(baseNode);
            return new OptionalChainResult(emitReferenceRead(reference, baseNode.isSuper()), reference);
        }
        ParseResult.Expr value = transform(node);
        return new OptionalChainResult(value, node instanceof IdentNode ? lowerReference(node) : null);
    }

    private ParseResult.Expr emitOptionalChainRoot(OptionalChainResult chain, Object shortCircuitResult) {
        return emitOptionalChainRoot(chain.value(), shortCircuitResult);
    }

    private ParseResult.Expr emitOptionalChainRoot(ParseResult.Expr chain, Object shortCircuitResult) {
        return (b) -> emitOptionalChainRootValue(chain, shortCircuitResult, b);
    }

    private static void emitOptionalChainRootValue(ParseResult.Expr chain, Object shortCircuitResult, JSBytecodeRootNodeGen.Builder b) {
        b.beginBlock();
        ScopedValue result = ScopedValue.create("(optchain)");
        result.bind(b, b1 -> b1.emitLoadConstant(shortCircuitResult));
        BytecodeLabel doneLabel = b.createLabel();
        result.emitStore(chain, doneLabel).acceptVoid(b);
        b.emitLabel(doneLabel);
        result.accept(b);
        b.endBlock();
    }

    private ParseResult.Expr composeOptionalChainValueExpr(ParseResult.Expr base, boolean optionalHop, UnaryOperator<ParseResult.Expr> access) {
        return new ChainExpr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                ScopedValue baseValue = ScopedValue.create("(optchain-base)");
                baseValue.bind(b, base, shortCircuitLabel);
                ParseResult.Expr baseRead = baseValue;
                if (optionalHop) {
                    b.beginIfThen();
                    createIsNullish(baseRead).accept(b);
                    b.emitBranch(shortCircuitLabel);
                    b.endIfThen();
                }
                access.apply(baseRead).accept(b);
                b.endBlock();
            }
        };
    }

    private ParseResult.Expr composeOptionalChainReceiverExpr(ParseResult.Expr base, boolean optionalHop) {
        if (!optionalHop) {
            return base;
        }
        return new ChainExpr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                ScopedValue baseValue = ScopedValue.create("(optchain-receiver)");
                baseValue.bind(b, base, shortCircuitLabel);
                ParseResult.Expr baseRead = baseValue;
                b.beginIfThen();
                createIsNullish(baseRead).accept(b);
                b.emitBranch(shortCircuitLabel);
                b.endIfThen();
                baseRead.accept(b);
                b.endBlock();
            }
        };
    }

    private ParseResult.Expr composeOptionalValue(ParseResult.Expr base, boolean optionalHop, UnaryOperator<ParseResult.Expr> access) {
        return composeOptionalChainValueExpr(base, optionalHop, access);
    }

    private OptionalChainResult lowerOptionalChain(Expression node) {
        if (node instanceof JoinPredecessorExpression join) {
            return lowerOptionalChain(join.getExpression());
        } else if (node instanceof AccessNode accessNode) {
            return lowerOptionalAccess(accessNode);
        } else if (node instanceof IndexNode indexNode) {
            return lowerOptionalIndex(indexNode);
        } else if (node instanceof CallNode callNode) {
            return lowerOptionalCall(callNode);
        }
        return lowerOptionalBase(node);
    }

    private OptionalChainResult lowerOptionalAccess(AccessNode accessNode) {
        if (accessNode.isSuper()) {
            ParseResult.Expr receiver = checkThisBindingInitialized(environment.findThisVar().emitRead());
            ParseResult.Expr superBase = factory.createGetPrototype(environment.findSuperVar().emitRead());
            UnaryOperator<ParseResult.Expr> access = newReceiver -> tagExpression(
                            factory.createReadPropertyWithReceiver(superBase, accessNode.getPropertyTS(), false, newReceiver), accessNode);
            ParseResult.Reference reference = new ParseResult.Reference(receiver, access);
            return new OptionalChainResult(emitReferenceRead(reference, true), reference);
        }
        ParseResult.Expr base = lowerOptionalBase(accessNode.getBase()).value();
        UnaryOperator<ParseResult.Expr> access;
        if (accessNode.isPrivate()) {
            VarRef privateNameVar = environment.findLocalVar(accessNode.getPrivateNameTS());
            ParseResult.Expr privateName = privateNameVar.emitRead();
            JSFrameSlot frameSlot = privateNameVar.getFrameSlot();
            ParseResult.Expr privateBrand = JSFrameUtil.needsPrivateBrandCheck(frameSlot) ? getPrivateBrandNode(frameSlot, privateNameVar) : null;
            access = newBase -> tagExpression(createPrivateFieldGet(newBase, privateName, privateBrand, accessNode.getPrivateNameTS()), accessNode);
        } else {
            access = newBase -> tagExpression(createReadProperty(accessNode, newBase), accessNode);
        }
        ParseResult.Expr value = composeOptionalChainValueExpr(base, accessNode.isOptional(), access);
        ParseResult.Expr receiver = composeOptionalChainReceiverExpr(base, accessNode.isOptional());
        return new OptionalChainResult(value, accessNode.isPrivate() ? new ParseResult.Reference(receiver, access) : createPropertyReference(accessNode, receiver));
    }

    private OptionalChainResult lowerOptionalIndex(IndexNode indexNode) {
        ParseResult.Expr index = transform(indexNode.getIndex());
        if (indexNode.isSuper()) {
            // For super[key], evaluate and save the computed key before GetSuperBase.
            ParseResult.Expr receiver = checkThisBindingInitialized(environment.findThisVar().emitRead());
            VarRef indexTemp = environment.createTempVar();
            ParseResult.Expr superBase = indexTemp.emitWrite(index).andThen(factory.createGetPrototype(environment.findSuperVar().emitRead()));
            UnaryOperator<ParseResult.Expr> access = newReceiver -> tagExpression(factory.createReadElementWithReceiver(superBase, indexTemp.emitRead(), newReceiver), indexNode);
            ParseResult.Reference reference = new ParseResult.Reference(receiver, access);
            return new OptionalChainResult(emitReferenceRead(reference, true), reference);
        }
        ParseResult.Expr base = lowerOptionalBase(indexNode.getBase()).value();
        UnaryOperator<ParseResult.Expr> access = newBase -> tagExpression(factory.createReadElementNode(context, newBase, index), indexNode);
        ParseResult.Expr value = composeOptionalChainValueExpr(base, indexNode.isOptional(), access);
        ParseResult.Expr receiver = composeOptionalChainReceiverExpr(base, indexNode.isOptional());
        return new OptionalChainResult(value, new ParseResult.Reference(receiver, access));
    }

    private OptionalChainResult lowerOptionalCall(CallNode callNode) {
        Expression functionExpression = callNode.getFunction();
        SourceSection functionSource = createSourceSection(functionExpression);
        int functionSourceIndex = functionSource.isAvailable() ? functionSource.getCharIndex() : -1;
        int functionSourceLength = functionSource.isAvailable() ? functionSource.getCharLength() : 0;
        // The nullish test needs the identifier's value, not a Nashorn method fallback.
        OptionalChainResult function = lowerOptionalBase(functionExpression);
        ParseResult.Expr[] args = transformArgs(callNode.getArgs());
        if (callNode.isEval() && args.length >= 1) {
            return new OptionalChainResult(composeOptionalValue(function.value(), callNode.isOptional(), callee -> createCallEvalNode(callee, args)));
        } else if (callNode.getFunction() instanceof IdentNode identNode && identNode.isDirectSuper()) {
            ParseResult.Reference reference = createDirectSuperReference();
            return new OptionalChainResult(new ChainExpr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                    createCallDirectSuper(reference, args, callNode.isDefaultDerivedConstructorSuperCall()).accept(b, shortCircuitLabel);
                }
            });
        } else if (callNode.isImport()) {
            return new OptionalChainResult(composeOptionalValue(function.value(), callNode.isOptionalChain(), ignored -> createImportCallNode(args, getImportPhase(callNode))));
        }
        ParseResult.Reference reference = function.reference();
        if (reference != null) {
            // Optional calls need the actual property value for the nullish check, not a foreign
            // receiver returned by a method-mode read.
            ScopedReference scopedReference = callNode.isOptional()
                            ? createScopedReference(reference, "(receiver)")
                            : createScopedCallReference(reference, "(receiver)");
            return new OptionalChainResult(new ChainExpr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                    emitReferenceCall(scopedReference, args, functionSourceIndex, functionSourceLength, b, shortCircuitLabel, callNode.isOptional());
                }
            });
        }
        return new OptionalChainResult(new ChainExpr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                emitValueCall(function.value(), args, functionSourceIndex, functionSourceLength, b, shortCircuitLabel, callNode.isOptional());
            }
        });
    }

    private ParseResult.Expr lowerOptionalDelete(BaseNode baseNode) {
        ParseResult.Expr target = lowerOptionalBase(baseNode.getBase()).value();
        boolean strictMode = environment.isStrictMode();
        if (baseNode instanceof AccessNode accessNode) {
            ParseResult.Expr key = factory.createConstantString(accessNode.getPropertyTS());
            return composeOptionalValue(target, accessNode.isOptional(), base -> factory.createDeleteProperty(base, key, strictMode));
        }
        IndexNode indexNode = (IndexNode) baseNode;
        ParseResult.Expr key = transform(indexNode.getIndex());
        return composeOptionalValue(target, indexNode.isOptional(), base -> factory.createDeleteProperty(base, key, strictMode));
    }

    private static Class<?>[][] createTagsByMask() {
        int tagCount = Integer.bitCount(TAG_EXPRESSION | TAG_STATEMENT | TAG_CALL | TAG_ROOT_BODY | TAG_ROOT);
        Class<?>[][] tagsByMask = new Class<?>[1 << tagCount][];
        for (int mask = 0; mask < tagsByMask.length; mask++) {
            Class<?>[] tags = new Class<?>[Integer.bitCount(mask)];
            int index = 0;
            if ((mask & TAG_EXPRESSION) != 0) {
                tags[index++] = StandardTags.ExpressionTag.class;
            }
            if ((mask & TAG_STATEMENT) != 0) {
                tags[index++] = StandardTags.StatementTag.class;
            }
            if ((mask & TAG_CALL) != 0) {
                tags[index++] = StandardTags.CallTag.class;
            }
            if ((mask & TAG_ROOT_BODY) != 0) {
                tags[index++] = StandardTags.RootBodyTag.class;
            }
            if ((mask & TAG_ROOT) != 0) {
                tags[index] = StandardTags.RootTag.class;
            }
            tagsByMask[mask] = tags;
        }
        return tagsByMask;
    }

    private static int tagMask(Class<?> tag) {
        if (tag == StandardTags.ExpressionTag.class) {
            return TAG_EXPRESSION;
        } else if (tag == StandardTags.StatementTag.class) {
            return TAG_STATEMENT;
        } else if (tag == StandardTags.CallTag.class) {
            return TAG_CALL;
        } else if (tag == StandardTags.RootBodyTag.class) {
            return TAG_ROOT_BODY;
        } else if (tag == StandardTags.RootTag.class) {
            return TAG_ROOT;
        }
        return 0;
    }

    private sealed interface ApplyTag<T extends ParseResult> extends ParseResult {
        int sourceIndex();

        int sourceLength();

        int tagMask();

        T result();

        @Override
        default boolean isBoolean() {
            return result().isBoolean();
        }

        default void begin(JSBytecodeRootNodeGen.Builder b) {
            if (sourceIndex() >= 0) {
                b.beginSourceSection(sourceIndex(), sourceLength());
            } else {
                b.beginSourceSectionUnavailable();
            }
            Class<?>[] tags = TAGS_BY_MASK[tagMask()];
            if (tags.length > 0) {
                b.beginTag(tags);
            }
        }

        default void end(JSBytecodeRootNodeGen.Builder b) {
            Class<?>[] tags = TAGS_BY_MASK[tagMask()];
            if (tags.length > 0) {
                b.endTag(tags);
            }
            if (sourceIndex() >= 0) {
                b.endSourceSection();
            } else {
                b.endSourceSectionUnavailable();
            }
        }

        @Override
        default boolean hasSourceSection() {
            return true;
        }

        @Override
        default boolean hasTag(Class<?> queriedTag) {
            int queriedTagMask = BytecodeTranslator.tagMask(queriedTag);
            return queriedTagMask != 0 && (tagMask() & queriedTagMask) != 0;
        }

        @SuppressWarnings("unchecked")
        static <T extends ParseResult, AT extends ApplyTag<T>> AT of(T result,
                        int tagMask, int sourceIndex, int sourceLength) {
            if (result instanceof ParseResult.Expr expr) {
                return (AT) new ApplyTagExpr(expr, tagMask, sourceIndex, sourceLength);
            } else if (result instanceof ParseResult.Void stmt) {
                return (AT) new ApplyTagVoid(stmt, tagMask, sourceIndex, sourceLength);
            } else {
                throw Errors.shouldNotReachHereUnexpectedValue(result.getClass());
            }
        }

        record ApplyTagExpr(ParseResult.Expr result,
                        int tagMask,
                        int sourceIndex, int sourceLength) implements ParseResult.Expr, ApplyTag<ParseResult.Expr> {

            private boolean hasExpressionTag() {
                return (tagMask & TAG_EXPRESSION) != 0;
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                begin(b);
                result.accept(b);
                end(b);
            }

            @Override
            public Expr asUndefinedExpr() {
                if (hasExpressionTag()) {
                    // Keep the expression tag inside the discard so it reports the original value.
                    // Later tags wrap the discard instead of merging with the expression tag.
                    return ParseResult.Expr.super.asUndefinedExpr();
                }
                return new ApplyTagExpr(result.asUndefinedExpr(), tagMask, sourceIndex, sourceLength);
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                begin(b);
                result.accept(b, shortCircuitLabel);
                end(b);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                begin(b);
                if (hasExpressionTag()) {
                    // Expression listeners observe the result even if the parent discards it.
                    result.accept(b);
                } else {
                    result.acceptVoid(b);
                }
                end(b);
            }

            @Override
            public boolean isRepeatable() {
                return result.isRepeatable();
            }

            @Override
            public boolean isConstant() {
                return result.isConstant();
            }

            @Override
            public Object constantValue() {
                return result.constantValue();
            }

            @Override
            public Expr stripTags() {
                return result.stripTags();
            }
        }

        record ApplyTagVoid(ParseResult.Void result,
                        int tagMask,
                        int sourceIndex, int sourceLength) implements ParseResult.Void, ApplyTag<ParseResult.Void> {
            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                begin(b);
                result.acceptVoid(b);
                end(b);
            }

            @Override
            public Expr asUndefinedExpr() {
                return new ApplyTagExpr(result.asUndefinedExpr(), tagMask, sourceIndex, sourceLength);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private <T extends ParseResult> T assignTag(T resultNode, com.oracle.js.parser.ir.Node parseNode, int tagMask) {
        assert tagMask != 0;
        if (resultNode instanceof ApplyTag<?> inner) {
            return (T) ApplyTag.of((T) inner.result(), inner.tagMask() | tagMask, inner.sourceIndex(), inner.sourceLength());
        } else if (parseNode != null) {
            return wrapSourceSection(resultNode, parseNode, tagMask);
        }
        return ApplyTag.of(resultNode, tagMask, -1, -1);
    }

    private <T extends ParseResult> T tagStatement(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        return assignTag(resultNode, parseNode, TAG_STATEMENT);
    }

    private <T extends ParseResult> T tagExpression(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        return assignTag(resultNode, parseNode, TAG_EXPRESSION);
    }

    private <T extends ParseResult> T tagCallExpression(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        return assignTag(resultNode, parseNode, TAG_EXPRESSION | TAG_CALL);
    }

    private <T extends ParseResult> T tagBody(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        return assignTag(resultNode, parseNode, TAG_ROOT_BODY);
    }

    private FunctionEnvironment currentFunction() {
        return environment.function();
    }

    private ParseResult.Expr createBlock(ParseResult.Expr[] statements, boolean terminal, boolean expressionBlock) {
        if ((JSConfig.ReturnOptimizer && terminal) || expressionBlock || currentFunction().returnsLastStatementResult()) {
            return createExprBlock(statements);
        } else {
            return createVoidBlock(statements).asUndefinedExpr();
        }
    }

    public ParseResult.Void createVoidBlock(ParseResult.Void... statements) {
        return ParseResult.Void.of(statements);
    }

    public ParseResult.Expr createExprBlock(ParseResult.Expr... statements) {
        return ParseResult.Expr.of(statements);
    }

    @Override
    public JavaScriptNode transformFunction(FunctionNode functionNode) {
        ParseResult.Expr functionExpr = transform(functionNode);
        if (DumpBytecode) {
            System.out.print(functionExpr);
        }
        if (functionExpr instanceof ApplyTag.ApplyTagExpr wrapper) {
            functionExpr = wrapper.result();
        }
        if (DumpBytecode) {
            System.out.print(functionExpr);
        }
        FunctionParseResult parse = (FunctionParseResult) functionExpr;
        if (!functionNode.isModule()) {
            parse.init();
        }
        return factory.createFunctionExpression(parse.functionData, (JSBytecodeRootNode) parse.functionData.getRootNode(), null);
    }

    void translateSource(FunctionNode functionNode, JSBytecodeRootNodeGen.Builder builder) {
        assert translationPass != null;
        ParseResult.Expr functionExpr = transform(functionNode).stripTags();
        if (!(functionExpr instanceof FunctionParseResult)) {
            throw Errors.shouldNotReachHere("source root did not translate to a function");
        }
        translationPass.emitRoots(builder);
    }

    private static void initFunctionData(JSFunctionData functionData, ParseResult.Expr parseResult, TruffleString internalFunctionName, ScriptOrModule activeScriptOrModule) {
        JSBytecodeRootNode functionRootNode = createFunctionRootNode(functionData, parseResult, internalFunctionName, activeScriptOrModule);
        functionData.setRootNode(functionRootNode);
    }

    private static JSBytecodeRootNode createFunctionRootNode(JSFunctionData functionData, ParseResult.Expr parseResult, TruffleString internalFunctionName, ScriptOrModule activeScriptOrModule) {
        JSContext context = functionData.getContext();
        BytecodeRootNodes<JSBytecodeRootNode> result = JSBytecodeRootNodeGen.create(context.getLanguage(), context.getLanguageOptions().bytecodeConfig(), b -> {
            parseResult.accept(b);
        });
        // result.update(BytecodeConfig.WITH_SOURCE_CONTENT);
        JSBytecodeRootNode functionRootNode = result.getNode(0);
        functionRootNode.setFunctionData(functionData, internalFunctionName, activeScriptOrModule);
        if (DumpBytecode) {
            System.out.println(functionRootNode.dump());
        }
        return functionRootNode;
    }

    // ---
    private record FunctionParseResult(ParseResult.Expr resultNode,
                    JSFrameSlot blockScopeSlot,
                    FunctionNode parseNode,
                    JSFunctionData functionData,
                    ParseResult.Expr lexicalThis,
                    ScriptOrModule activeScriptOrModule,
                    boolean sourceWide) implements ParseResult.Expr {
        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            init();

            BytecodeLocal blockScopeLocal = blockScopeSlot == null ? null : blockScopeSlot.getBytecodeLocal();
            if (lexicalThis == null) {
                if (functionData.needsParentFrame()) {
                    if (blockScopeLocal == null) {
                        b.emitClosureFunctionExpression(functionData);
                    } else {
                        b.beginBlockClosureFunctionExpression(functionData);
                        b.emitLoadLocal(blockScopeLocal);
                        b.endBlockClosureFunctionExpression();
                    }
                } else {
                    b.emitAutonomousFunctionExpression(functionData);
                }
            } else {
                if (functionData.needsParentFrame()) {
                    if (blockScopeLocal == null) {
                        b.beginLexicalThisClosureFunctionExpression(functionData);
                        lexicalThis.accept(b);
                        b.endLexicalThisClosureFunctionExpression();
                    } else {
                        b.beginLexicalThisBlockClosureFunctionExpression(functionData);
                        lexicalThis.accept(b);
                        b.emitLoadLocal(blockScopeLocal);
                        b.endLexicalThisBlockClosureFunctionExpression();
                    }
                } else {
                    b.beginLexicalThisAutonomousFunctionExpression(functionData);
                    lexicalThis.accept(b);
                    b.endLexicalThisAutonomousFunctionExpression();
                }
            }
        }

        void init() {
            if (!sourceWide && functionData.getRootNode() == null) {
                initFunctionData(functionData, resultNode, parseNode.getInternalNameTS(), activeScriptOrModule);
            }
        }
    }

    @Override
    public ParseResult.Expr enterFunctionNode(FunctionNode functionNode) {
        if (JSConfig.PrintParse) {
            printParse(functionNode);
        }
        int functionId = translationPass == null ? -1 : translationPass.enterFunction();

        boolean isStrict = functionNode.isStrict() || isParentStrict || (environment != null && environment.function() != null && environment.isStrictMode());
        boolean isArrowFunction = functionNode.isArrow();
        boolean isGeneratorFunction = functionNode.isGenerator();
        boolean isAsyncFunction = functionNode.isAsync();
        boolean isDerivedConstructor = functionNode.isDerivedConstructor();

        boolean isMethod = functionNode.isMethod();
        boolean needsNewTarget = functionNode.needsNewTarget();
        boolean isClassConstructor = functionNode.isClassConstructor();
        boolean isConstructor = !isArrowFunction && !isGeneratorFunction && !isAsyncFunction && ((!isMethod || context.getEcmaScriptVersion() == 5) || isClassConstructor);
        assert !isDerivedConstructor || isConstructor;
        boolean strictFunctionProperties = isStrict || isArrowFunction || isMethod || isGeneratorFunction || isAsyncFunction;
        boolean isBuiltin = false;
        boolean hasSyntheticArguments = functionNode.isScript() && this.argumentNames != null;

        boolean isGlobal;
        boolean isEval = false;
        boolean isIndirectEval = false;
        boolean inDirectEval;
        if (environment instanceof EvalEnvironment) {
            isEval = true;
            boolean isDirectEval = ((EvalEnvironment) environment).isDirectEval();
            isIndirectEval = !isDirectEval;
            Environment evalParent = environment.getParent();
            isGlobal = evalParent == null || (isDirectEval && (!isStrict && evalParent.function().isGlobal()));
            inDirectEval = isDirectEval || (evalParent != null && evalParent.function().inDirectEval());
        } else if (environment instanceof DebugEnvironment) {
            isGlobal = environment.getParent() == null;
            isEval = true;
            inDirectEval = true;
        } else {
            isGlobal = environment == null && argumentNames == null;
            inDirectEval = environment != null && currentFunction().inDirectEval();
        }
        boolean functionMode = !isGlobal || (isStrict && isIndirectEval);

        boolean lazyTranslation = context.getLanguageOptions().lazyTranslation() && functionMode && !functionNode.isProgram() && !inDirectEval;

        TruffleString functionName = getFunctionName(functionNode);
        JSFunctionData functionData;
        ParseResult.Expr functionRoot;
        JSFrameSlot blockScopeSlot;
        if (lazyTranslation) {
            throw Errors.notImplemented("LazyTranslation");
        } else {
            Environment prevEnv = environment;
            try (EnvironmentCloseable functionEnv = enterFunctionEnvironment(functionNode, isStrict, isGlobal, hasSyntheticArguments)) {
                FunctionEnvironment currentFunction = currentFunction();
                List<ParseResult.Void> declarations = prepareFunctionEntry(functionNode, functionName, functionMode, isEval);

                TranslatedFunctionBody body = translateFunctionBody(functionNode, declarations);

                boolean needsParentFrame = currentFunction.needsParentFrame();
                blockScopeSlot = needsParentFrame && prevEnv != null ? prevEnv.getCurrentBlockScopeSlot() : null;

                if (translationPass == null) {
                    functionData = factory.createFunctionData(context, functionNode.getLength(), functionName, isConstructor, isDerivedConstructor, isStrict, isBuiltin,
                                    needsParentFrame, isGeneratorFunction, isAsyncFunction, isClassConstructor, strictFunctionProperties, needsNewTarget, functionNode.isModule());
                } else {
                    boolean finalNeedsParentFrame = needsParentFrame;
                    functionData = translationPass.resolveFunctionData(functionId,
                                    () -> factory.createFunctionData(context, functionNode.getLength(), functionName, isConstructor, isDerivedConstructor, isStrict, isBuiltin,
                                                    finalNeedsParentFrame, isGeneratorFunction, isAsyncFunction, isClassConstructor, strictFunctionProperties, needsNewTarget,
                                                    functionNode.isModule()));
                }

                if (functionNode.isModule()) {
                    functionRoot = createModuleRoot(functionId, functionNode, functionData, currentFunction, body);
                } else {
                    functionRoot = createFunctionRoot(functionId, functionNode, functionData, currentFunction, body.body());
                }

                // Freeze after root creation to allow registration of async/generator variables.
                currentFunction.freeze();

            }
        }

        ParseResult.Expr lexicalThis = isArrowFunction && functionNode.needsThis() && !currentFunction().getNonArrowParentFunction().isDerivedConstructor() ? createThisNode() : null;

        ParseResult.Expr result = new FunctionParseResult(functionRoot, blockScopeSlot, functionNode, functionData, lexicalThis, activeScriptOrModule, translationPass != null);
        if (functionNode.isDeclared()) {
            result = assignSourceSection(result, functionNode);
        } else {
            result = tagExpression(result, functionNode);
        }
        return result;
    }

    /**
     * Prepares function-entry metadata and deferred global declarations. This is not a complete
     * layout or closure-analysis pass: body translation may still add slots and mark this function
     * or its ancestors as needing a parent frame. Function data is created only after body
     * translation; freezing follows root preparation.
     */
    private List<ParseResult.Void> prepareFunctionEntry(FunctionNode functionNode, TruffleString functionName, boolean functionMode, boolean isEval) {
        FunctionEnvironment currentFunction = currentFunction();
        currentFunction.setFunctionName(functionName);
        currentFunction.setInternalFunctionName(functionNode.getInternalNameTS());
        currentFunction.setNamedFunctionExpression(functionNode.isNamedFunctionExpression());

        declareParameters(functionNode);
        List<ParseResult.Void> declarations;
        if (functionMode) {
            prepareFunctionBodyMetadata(functionNode);
            declarations = Collections.emptyList();
        } else if (functionNode.isModule()) {
            assert currentFunction.isGlobal();
            declarations = Collections.emptyList();
        } else {
            assert currentFunction.isGlobal();
            declarations = collectGlobalVars(functionNode, isEval);
        }

        return declarations;
    }

    TranslatedFunctionBody translateFunctionBody(FunctionNode functionNode, List<ParseResult.Void> declarations) {
        ParseResult.Expr body = transform(functionNode.getBody());
        ModuleBodyParts moduleParts = null;
        if (body instanceof TranslatedFunctionBody translatedBody) {
            assert functionNode.isModule();
            body = translatedBody.body();
            moduleParts = translatedBody.moduleParts();
        }

        if (functionNode.isAsync() && !functionNode.isGenerator()) {
            body = handleAsyncFunctionBody(body);
        }

        if (!declarations.isEmpty()) {
            body = prepareDeclarations(declarations, body);
        }

        return new TranslatedFunctionBody(body, moduleParts);
    }

    /**
     * Allocates builder locals from the completed logical layout. Body and root preparation must
     * have registered all function slots, including return and async/generator slots, before this.
     */
    private static void createFunctionFrameLocals(JSBytecodeRootNodeGen.Builder b, FunctionEnvironment currentFunction) {
        for (JSFrameSlot slot : currentFunction.getFunctionFrameDescriptor().getSlots()) {
            boolean virtualBlockLocal = JSFrameUtil.isHoistedFromBlock(slot) && JSFrameUtil.hasTemporalDeadZone(slot);
            if (!virtualBlockLocal) {
                slot.setBytecodeLocal(b.createLocal(slot.getIdentifier(), slot.getInfo()));
            }
        }
    }

    private static void beginSourceSection(JSBytecodeRootNodeGen.Builder b, SourceSection sourceSection) {
        if (sourceSection.isAvailable()) {
            b.beginSourceSection(sourceSection.getCharIndex(), sourceSection.getCharLength());
        } else {
            b.beginSourceSectionUnavailable();
        }
    }

    private static void endSourceSection(JSBytecodeRootNodeGen.Builder b, SourceSection sourceSection) {
        if (sourceSection.isAvailable()) {
            b.endSourceSection();
        } else {
            b.endSourceSectionUnavailable();
        }
    }

    private static void emitRootBody(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr body, boolean bodyMayEmitReturn) {
        if (!bodyMayEmitReturn) {
            b.beginReturn();
            body.accept(b);
            b.endReturn();
        } else {
            b.beginBlock();
            body.accept(b);
            b.beginReturn();
            b.emitLoadUndefined();
            b.endReturn();
            b.endBlock();
        }
    }

    @SuppressWarnings("unused")
    private ParseResult.Expr createFunctionRoot(int functionId, FunctionNode functionNode, JSFunctionData functionData, FunctionEnvironment currentFunction, ParseResult.Expr body) {
        ParseResult.Expr rootBody = assignSourceSection(body, functionNode);
        SourceSection functionSourceSection = createSourceSection(functionNode);
        ParseResult.Expr root = (b) -> {
            b.beginSource(source);
            if (functionSourceSection.isAvailable()) {
                b.beginSourceSection(functionSourceSection.getCharIndex(), functionSourceSection.getCharLength());
            } else {
                b.beginSourceSectionUnavailable();
            }
            b.beginRoot();
            createFunctionFrameLocals(b, currentFunction);
            boolean bodyMayEmitReturn = functionNode.isDerivedConstructor() || (currentFunction.hasReturn() && !functionNode.isAsync() && !functionNode.isGenerator());
            emitRootBody(b, rootBody, bodyMayEmitReturn);
            b.endRoot();
            if (functionSourceSection.isAvailable()) {
                b.endSourceSection();
            } else {
                b.endSourceSectionUnavailable();
            }
            b.endSource();
        };
        if (translationPass != null) {
            translationPass.addRoot(functionId, RootRole.FUNCTION, currentFunction.getInternalFunctionName(), root);
            return ParseResult.undefined();
        }
        return root;
    }

    /**
     * Creates one or two module root nodes out of a module body. Every module has exactly one yield
     * statement separating the linking and evaluation parts, so we try to split it up into two root
     * nodes, eliminating the yield and the need to suspend and resume (except for top-level await).
     *
     * @see #findSyntheticModuleYieldIndex
     */
    private ParseResult.Expr createModuleRoot(int functionId, FunctionNode functionNode, JSFunctionData functionData, FunctionEnvironment currentFunction,
                    TranslatedFunctionBody body) {
        ModuleBodyParts moduleParts = body.moduleParts();
        SourceSection moduleSourceSection = createSourceSection(functionNode);
        TruffleString internalFunctionName = currentFunction.getInternalFunctionName();
        ParseResult.Expr linkRoot;
        ParseResult.Expr evalRoot;
        if (JSConfig.SplitModuleRoot && moduleParts != null) {
            JSFrameSlot blockScopeSlot = moduleParts.blockScopeSlot();
            ParseResult.Void linkBlock = tagBody(moduleParts.linkBody(), functionNode);
            ParseResult.Expr evalBlock = handleModuleBody(moduleParts.evalBody());
            JSFrameSlot asyncContextSlot = currentFunction.isAsyncGeneratorFunction() ? currentFunction.getAsyncContextSlot() : null;
            linkRoot = b -> {
                b.beginSource(source);
                beginSourceSection(b, moduleSourceSection);
                b.beginRoot();
                createFunctionFrameLocals(b, currentFunction);
                emitRootBody(b, linkBlock.asUndefinedExpr(), false);
                b.endRoot();
                endSourceSection(b, moduleSourceSection);
                b.endSource();
            };
            evalRoot = b -> {
                b.beginSource(source);
                beginSourceSection(b, moduleSourceSection);
                b.beginRoot();
                createFunctionFrameLocals(b, currentFunction);
                ParseResult.Void evalProlog = factory.createLoadModuleEnvironment(blockScopeSlot);
                if (asyncContextSlot != null) {
                    evalProlog = evalProlog.andThen(factory.createInitializeModuleAsyncContext(asyncContextSlot));
                }
                emitRootBody(b, evalProlog.andThen(evalBlock), false);
                b.endRoot();
                endSourceSection(b, moduleSourceSection);
                b.endSource();
            };
        } else {
            // Fall back to a pair of roots using the generator yield logic.
            currentFunction.addYield();
            ParseResult.Expr generatorBody = factory.createFunctionBody(handleModuleBody(body));
            linkRoot = b -> {
                b.beginSource(source);
                beginSourceSection(b, moduleSourceSection);
                b.beginRoot();
                createFunctionFrameLocals(b, currentFunction);
                emitRootBody(b, generatorBody, false);
                b.endRoot();
                endSourceSection(b, moduleSourceSection);
                b.endSource();
            };
            evalRoot = b -> {
                b.beginSource(source);
                beginSourceSection(b, moduleSourceSection);
                b.beginRoot();
                emitRootBody(b, bodyBuilder -> {
                    bodyBuilder.beginModuleResume();
                    bodyBuilder.emitLoadArgument(JSArguments.RUNTIME_ARGUMENT_COUNT);
                    bodyBuilder.emitLoadArgumentOptional(1);
                    bodyBuilder.endModuleResume();
                }, false);
                b.endRoot();
                endSourceSection(b, moduleSourceSection);
                b.endSource();
            };
        }
        if (translationPass != null) {
            translationPass.addRoot(functionId, RootRole.MODULE_LINK, internalFunctionName, linkRoot);
            translationPass.addRoot(functionId, RootRole.MODULE_EVAL, internalFunctionName, evalRoot);
            return ParseResult.undefined();
        }
        JSBytecodeRootNode linkRootNode = createFunctionRootNode(functionData, linkRoot, internalFunctionName, activeScriptOrModule);
        JSBytecodeRootNode evalRootNode = createFunctionRootNode(functionData, evalRoot, internalFunctionName, activeScriptOrModule);
        initModuleRootNodes(functionData, linkRootNode, evalRootNode);
        return b -> {
            throw Errors.shouldNotReachHere("createModuleRoot");
        };
    }

    private static void initModuleRootNodes(JSFunctionData functionData, JSBytecodeRootNode linkRoot, JSBytecodeRootNode evalRoot) {
        // Note: RootNode is used to get the module environment FrameDescriptor.
        functionData.setRootNode(linkRoot);

        RootCallTarget linkCallTarget = linkRoot.getCallTarget();
        RootCallTarget evalCallTarget = evalRoot.getCallTarget();
        // The [[Construct]] target is used to represent InitializeEnvironment().
        // The [[Call]] target is used to represent ExecuteModule().
        functionData.setCallTarget(evalCallTarget);
        functionData.setConstructTarget(linkCallTarget);
        // functionData.setConstructNewTarget(linkCallTarget); // unused
    }

    private static void printParse(FunctionNode functionNode) {
        System.out.printf(new PrintVisitor(functionNode).toString());
    }

    private ParseResult.Expr finishDerivedConstructorBody(FunctionNode function, ParseResult.Expr body) {
        ParseResult.Expr getThisBinding = (function.hasDirectSuper() || function.hasEval() || function.hasArrowEval()) ? environment.findThisVar().emitRead() : loadUndefined();
        if (currentFunction().hasReturn()) {
            return factory.createDerivedConstructorReturnTarget(body, getThisBinding, currentFunction().getReturnSlot());
        }
        return factory.createDerivedConstructorTailReturn(body, getThisBinding);
    }

    /**
     * Async function parse-time AST modifications.
     *
     * @return instrumented function body
     */
    private ParseResult.Expr handleAsyncFunctionBody(ParseResult.Expr body) {
        assert currentFunction().isAsyncFunction() && !currentFunction().isGeneratorFunction();
        VarRef asyncContextVar = environment.findAsyncContextVar();
        return factory.createAsyncFunctionBody(body, asyncContextVar.getFrameSlot());
    }

    /**
     * Generator function parse-time AST modifications.
     *
     * @return instrumented function body
     */
    private ParseResult.Expr finishGeneratorBody(ParseResult.Expr body) {
        // Note: parameter initialization must precede (i.e. wrap) the (async) generator body
        assert lc.getCurrentBlock().isFunctionBody();
        assert !currentFunction().isModule();
        if (currentFunction().isAsyncGeneratorFunction()) {
            return handleAsyncGeneratorBody(body);
        } else {
            return handleGeneratorBody(body);
        }
    }

    private ParseResult.Expr handleGeneratorBody(ParseResult.Expr body) {
        assert currentFunction().isGeneratorFunction() && !currentFunction().isAsyncGeneratorFunction() && !currentFunction().isModule();
        var generatorObject = environment.findTempVar(currentFunction().getYieldResultSlot()).emitWrite(factory.createGeneratorObject());
        return factory.createGeneratorBody(body, generatorObject);
    }

    private ParseResult.Expr handleAsyncGeneratorBody(ParseResult.Expr body) {
        assert currentFunction().isAsyncGeneratorFunction() && !currentFunction().isModule();
        VarRef asyncContextVar = environment.findAsyncContextVar();
        return factory.createAsyncGeneratorBody(body, asyncContextVar.getFrameSlot());
    }

    private ParseResult.Expr handleModuleBody(ParseResult.Expr body) {
        assert currentFunction().isModule();
        if (currentFunction().isAsyncGeneratorFunction()) {
            VarRef asyncContextVar = environment.findAsyncContextVar();
            return factory.createTopLevelAsyncModuleBody(body, asyncContextVar.getFrameSlot());
        } else {
            return factory.createModuleBody(body);
        }
    }

    private ParseResult.Expr handleFunctionReturn(FunctionNode functionNode, ParseResult.Expr body) {
        FunctionEnvironment currentFunction = currentFunction();
        assert (currentFunction.isGlobal() || currentFunction.isEval() || currentFunction.hasSyntheticArguments()) == (functionNode.isScript() || functionNode.isModule());
        if (currentFunction.hasReturn()) {
            return body;
        } else if (currentFunction.returnsLastStatementResult()) {
            if (currentFunction.hasReturnSlot()) {
                return wrapGetCompletionValue(body);
            } else {
                return discardResult(body);
            }
        }
        return body;
    }

    private EnvironmentCloseable enterFunctionEnvironment(FunctionNode function, boolean isStrict, boolean isGlobal, boolean hasSyntheticArguments) {
        Scope scope = function.getBody().getScope();
        Environment functionEnv;
        if (environment instanceof EvalEnvironment) {
            assert !function.isArrow() && !function.isGenerator() && !function.isDerivedConstructor() && !function.isAsync();
            functionEnv = new FunctionEnvironment(environment.getParent(), nodeFactory, context, scope, isStrict,
                            true, ((EvalEnvironment) environment).isDirectEval(), false, false, false, false, isGlobal, hasSyntheticArguments);
        } else if (environment instanceof DebugEnvironment) {
            assert !function.isArrow() && !function.isGenerator() && !function.isDerivedConstructor() && !function.isAsync();
            functionEnv = new FunctionEnvironment(environment, nodeFactory, context, scope, isStrict, true, true, false, false, false, false, isGlobal, hasSyntheticArguments);
        } else {
            functionEnv = new FunctionEnvironment(environment, nodeFactory, context, scope, isStrict, false, false,
                            function.isArrow(), function.isGenerator(), function.isDerivedConstructor(), function.isAsync(), isGlobal, hasSyntheticArguments);
        }
        return new EnvironmentCloseable(functionEnv);
    }

    private void declareParameters(FunctionNode functionNode) {
        FunctionEnvironment currentFunction = currentFunction();
        currentFunction.setSimpleParameterList(functionNode.hasSimpleParameterList());
        List<IdentNode> parameters = functionNode.getParameters();
        if (parameters.size() > 0 && parameters.get(parameters.size() - 1).isRestParameter()) {
            currentFunction.setRestParameter(true);
        }
        if (functionNode.getNumOfParams() > context.getFunctionArgumentsLimit()) {
            throw Errors.createSyntaxError("function has too many arguments");
        }
    }

    private ParseResult.Expr prepareDeclarations(List<ParseResult.Void> declarations, ParseResult.Expr body) {
        return ParseResult.Void.of(declarations).andThen(body);
    }

    // footprint: avoid creating identical 0-sized arrays
    private static ParseResult.Expr[] javaScriptNodeArray(int size) {
        return size == 0 ? EMPTY_EXPR_ARRAY : new ParseResult.Expr[size];
    }

    private TruffleString getFunctionName(FunctionNode functionNode) {
        if (context.getEcmaScriptVersion() < 6 && (functionNode.isGetter() || functionNode.isSetter())) {
            // strip getter/setter name prefix in ES5 mode
            assert !functionNode.isAnonymous();
            String name = functionNode.getName();
            if (functionNode.isGetter() && name.startsWith(Strings.GET_SPC.toJavaStringUncached()) || (functionNode.isSetter() && name.startsWith(Strings.SET_SPC.toJavaStringUncached()))) {
                return Strings.substring(context, functionNode.getNameTS(), 4);
            }
        }
        return functionNode.getNameTS();
    }

    private void prepareParameters(List<ParseResult.Void> init) {
        FunctionNode function = lc.getCurrentFunction();
        FunctionEnvironment currentFunction = currentFunction();

        if (needsThisSlot(function, currentFunction) && !function.isDerivedConstructor()) {
            // Derived constructor: `this` binding is initialized after super() call.
            assert environment.findThisVar() != null;
            init.add(prepareThis(function));
        }
        if (function.needsSuper()) {
            assert function.isMethod();
            init.add(prepareSuper());
        }
        if (function.needsNewTarget()) {
            init.add(prepareNewTarget());
        }

        if (currentFunction.isDirectArgumentsAccess()) {
            // A bytecode OSR frame may append the parent frame to its arguments. Preserve the
            // invocation array at entry for lazy arguments forwarding/materialization in the body.
            JSFrameSlot slot = currentFunction.declareInternalSlot(APPLY_CALL_ARGUMENTS);
            init.add(factory.emitStoreLocal(slot, b -> b.emitLoadCallArguments()));
        } else if (function.needsArguments() && !currentFunction.isDirectEval()) {
            assert !function.isArrow() && !function.isClassFieldInitializer();
            init.add(prepareArguments(function));
        }

        int parameterCount = function.getParameters().size();
        if (parameterCount == 0) {
            return;
        }
        int i = 0;
        boolean hasRestParameter = currentFunction.hasRestParameter();
        boolean hasMappedArguments = function.needsArguments() && !function.isStrict() && function.hasSimpleParameterList();
        for (int argIndex = currentFunction.getLeadingArgumentCount(); i < parameterCount; i++, argIndex++) {
            final ParseResult.Expr valueNode;
            if (hasRestParameter && i == parameterCount - 1) {
                valueNode = loadArgument(argIndex, true);
            } else {
                valueNode = loadArgument(argIndex, false);
            }
            IdentNode param = function.getParameters().get(i);
            if (param.isIgnoredParameter()) {
                // Duplicate parameter names are allowed in non-strict mode but have no binding.
                assert !currentFunction.isStrictMode();
                continue;
            }
            TruffleString paramName = param.getNameTS();
            VarRef paramRef = environment.findLocalVar(paramName);
            init.add(paramRef.emitWrite(valueNode));
            if (hasMappedArguments) {
                currentFunction.addMappedParameter(paramRef.getFrameSlot(), i);
            }
        }
    }

    private void prepareFunctionBodyMetadata(FunctionNode functionNode) {
        FunctionEnvironment currentFunction = currentFunction();
        assert !currentFunction.isGlobal() || currentFunction.isIndirectEval();

        if (JSConfig.ReturnOptimizer) {
            markTerminalReturnNodes(functionNode.getBody());
        }

        if (JSConfig.OptimizeApplyArguments && functionNode.needsArguments() && functionNode.hasApplyArgumentsCall() &&
                        !functionNode.isArrow() && !functionNode.hasEval() && !functionNode.hasArrowEval() && !functionNode.needsDynamicScope() && !currentFunction.isDirectEval() &&
                        functionNode.getNumOfParams() == 0 &&
                        checkDirectArgumentsAccess(functionNode)) {
            currentFunction.setDirectArgumentsAccess(true);
        }

        if (functionNode.needsDynamicScope() && !currentFunction.isDirectEval()) {
            currentFunction.setIsDynamicallyScoped(true);
        }
        if (functionNode.needsNewTarget()) {
            currentFunction.setNeedsNewTarget(true);
        }
    }

    private static boolean checkDirectArgumentsAccess(FunctionNode functionNode) {
        assert functionNode.needsArguments() && functionNode.hasApplyArgumentsCall() && !functionNode.isArrow() && !functionNode.hasEval() && !functionNode.hasArrowEval();
        assert functionNode.getNumOfParams() == 0 || functionNode.isStrict() || !functionNode.hasSimpleParameterList() : "must not have mapped parameters";
        class DirectArgumentsAccessVisitor extends com.oracle.js.parser.ir.visitor.NodeVisitor<LexicalContext> {
            boolean directArgumentsAccess = true;

            DirectArgumentsAccessVisitor(LexicalContext lc) {
                super(lc);
            }

            @Override
            public boolean enterIdentNode(IdentNode identNode) {
                if (!identNode.isPropertyName() && !identNode.isApplyArguments() && identNode.getName().equals(ARGUMENTS)) {
                    // `arguments` is used outside of `function.apply(_, arguments)`; bail out.
                    directArgumentsAccess = false;
                }
                return false;
            }

            @Override
            public boolean enterCallNode(CallNode callNode) {
                if (callNode.isApplyArguments()) {
                    if (callNode.isOptional() || callNode.isOptionalChain()) {
                        directArgumentsAccess = false;
                    }
                    for (Expression argument : callNode.getArgs()) {
                        if (argument.isTokenType(TokenType.SPREAD_ARGUMENT)) {
                            directArgumentsAccess = false;
                            break;
                        }
                    }
                }
                return directArgumentsAccess;
            }

            @Override
            public boolean enterWithNode(WithNode withNode) {
                directArgumentsAccess = false;
                return false;
            }

            @Override
            public boolean enterFunctionNode(FunctionNode nestedFunctionNode) {
                if (nestedFunctionNode == functionNode) {
                    return true;
                }
                if (nestedFunctionNode.isArrow()) {
                    // 1. arrow functions have lexical `arguments` binding;
                    // direct arguments access to outer frames currently not supported
                    directArgumentsAccess = false;
                }
                // 2. if not in strict mode, nested functions might access mapped parameters;
                // not a problem: we already ensured that this function does not have any.

                // We do not look inside nested functions.
                return false;
            }
        }

        DirectArgumentsAccessVisitor visitor = new DirectArgumentsAccessVisitor(new LexicalContext());
        functionNode.accept(visitor);
        return visitor.directArgumentsAccess;
    }

    private static void markTerminalReturnNodes(com.oracle.js.parser.ir.Node node) {
        if (node instanceof Block && ((Block) node).isTerminal()) {
            Statement lastStatement = ((Block) node).getLastStatement();
            if (lastStatement != null) {
                markTerminalReturnNodes(lastStatement);
            }
        } else if (node instanceof BlockStatement && ((BlockStatement) node).isTerminal()) {
            markTerminalReturnNodes(((BlockStatement) node).getBlock());
        } else if (node instanceof IfNode && ((IfNode) node).isTerminal()) {
            markTerminalReturnNodes(((IfNode) node).getPass());
            markTerminalReturnNodes(((IfNode) node).getFail());
        } else if (node instanceof com.oracle.js.parser.ir.ReturnNode) {
            ((com.oracle.js.parser.ir.ReturnNode) node).setInTerminalPosition(true);
        }
    }

    private List<ParseResult.Void> collectGlobalVars(FunctionNode functionNode, boolean configurable) {
        int symbolCount = functionNode.getBody().getSymbolCount();
        if (symbolCount == 0) {
            return Collections.emptyList();
        }
        final List<DeclareGlobalNode> declarations = new ArrayList<>(symbolCount);
        for (Symbol symbol : functionNode.getBody().getSymbols()) {
            if (symbol.isGlobal() && symbol.isVar()) {
                if (symbol.isHoistableDeclaration()) {
                    declarations.add(factory.createDeclareGlobalFunction(symbol.getNameTS(), configurable));
                } else {
                    declarations.add(factory.createDeclareGlobalVariable(symbol.getNameTS(), configurable));
                }
            } else if (!configurable) {
                assert symbol.isBlockScoped();
                declarations.add(factory.createDeclareGlobalLexicalVariable(symbol.getNameTS(), symbol.isConst()));
            }
        }
        final List<ParseResult.Void> nodes = new ArrayList<>(1);
        nodes.add(factory.createGlobalDeclarationInstantiation(declarations));
        return nodes;
    }

    private ParseResult.Expr prepareArguments(FunctionNode function) {
        VarRef argumentsVar = environment.findLocalVar(Strings.ARGUMENTS);
        boolean unmappedArgumentsObject = currentFunction().isStrictMode() || !currentFunction().hasSimpleParameterList();
        ParseResult.Expr argumentsObject = factory.createArgumentsObjectNode(unmappedArgumentsObject, currentFunction().getLeadingArgumentCount(), function.getNumOfParams());
        if (!unmappedArgumentsObject) {
            argumentsObject = environment.findArgumentsVar().emitWrite(argumentsObject);
        }
        return argumentsVar.emitWrite(argumentsObject);
    }

    private ParseResult.Expr prepareThis(FunctionNode functionNode) {
        // In a derived class constructor, we cannot get the this value from the arguments.
        assert !currentFunction().getNonArrowParentFunction().isDerivedConstructor();
        VarRef thisVar = environment.findThisVar();
        boolean isLexicalThis = functionNode.isArrow();
        ParseResult.Expr getThisNode;
        if (isLexicalThis) {
            getThisNode = factory.createAccessLexicalThis();
        } else if (environment.isStrictMode()) {
            getThisNode = factory.createAccessThis();
        } else {
            getThisNode = factory.createAccessAndPrepareThis();
        }
        if (functionNode.isClassConstructor()) {
            getThisNode = initializeInstanceElements(getThisNode);
        }
        return thisVar.emitWrite(getThisNode);
    }

    private ParseResult.Expr prepareSuper() {
        ParseResult.Expr getHomeObject = factory.createAccessHomeObject();
        return environment.findSuperVar().emitWrite(getHomeObject);
    }

    private ParseResult.Expr prepareNewTarget() {
        ParseResult.Expr getNewTarget = factory.createAccessNewTarget();
        return environment.findNewTargetVar().emitWrite(getNewTarget);
    }

    @Override
    public ParseResult.Expr enterReturnNode(com.oracle.js.parser.ir.ReturnNode returnNode) {
        ParseResult.Expr expression;
        if (returnNode.getExpression() != null) {
            expression = transform(returnNode.getExpression());
            if (currentFunction().isAsyncGeneratorFunction()) {
                expression = createAwaitNode(expression);
            }
        } else {
            expression = loadUndefined();
        }

        ParseResult.Void returnStatement;
        if (currentFunction().isAsyncFunction() && !currentFunction().isGeneratorFunction()) {
            currentFunction().addReturn();
            returnStatement = factory.createAsyncReturn(expression, currentFunction().getAsyncContextSlot());
        } else if (currentFunction().isAsyncGeneratorFunction()) {
            currentFunction().addReturn();
            returnStatement = factory.createAsyncGeneratorReturn(expression, environment.findTempVar(currentFunction().getAsyncContextSlot()).emitRead());
        } else if (currentFunction().isGeneratorFunction()) {
            currentFunction().addReturn();
            returnStatement = factory.createGeneratorReturn(expression, environment.findTempVar(currentFunction().getYieldResultSlot()).emitRead());
        } else if (currentFunction().isDerivedConstructor()) {
            returnStatement = createDerivedConstructorReturnNode(expression);
        } else if (returnNode.isInTerminalPosition()) {
            returnStatement = factory.createTerminalPositionReturn(expression);
        } else {
            returnStatement = createReturnNode(expression);
        }
        return tagStatement(returnStatement, returnNode).asUndefinedExpr();
    }

    private ParseResult.Void createReturnNode(ParseResult.Expr expression) {
        FunctionEnvironment currentFunction = currentFunction();
        currentFunction.addReturn();
        return factory.createReturn(expression);
    }

    private ParseResult.Void createDerivedConstructorReturnNode(ParseResult.Expr expression) {
        FunctionEnvironment currentFunction = currentFunction();
        currentFunction.addReturn();
        return factory.createDerivedConstructorReturn(expression, currentFunction.getReturnSlot());
    }

    @Override
    public ParseResult.Expr enterBlock(Block block) {
        FunctionEnvironment currentFunction = currentFunction();
        ParseResult.Expr result;
        ModuleBodyParts moduleBodyParts = null;
        boolean hasBytecodeBlockScope;
        try (EnvironmentCloseable blockEnv = enterBlockEnvironment(block)) {
            List<Statement> blockStatements = block.getStatements();
            List<ParseResult.Void> scopeInit = createBlockProlog(block);

            ParseResult.Expr blockNode;
            boolean usingScopeWrapped = false;
            UsingScopeInfo usingScopeInfo = null;
            UsingScopeInfo parentUsingScope = currentUsingScope;
            if (block.hasDirectUsingDeclarations()) {
                usingScopeInfo = new UsingScopeInfo(environment.createTempVar(), environment.createTempVar(), block.hasDirectAwaitUsingDeclarations());
                currentUsingScope = usingScopeInfo;
            }
            try {
                if (block.isFunctionBody()) {
                    // Note: Parameters should already be initialized when entering the function
                    // body.
                    // Therefore, we need to create and tag the body block without the prolog.
                    ParseResult.Void moduleLinkBody = null;
                    if (block.isModuleBody()) {
                        ParseResult.Expr[] statements = transformStatementsToArray(blockStatements);
                        int yieldIndex = findSyntheticModuleYieldIndex(blockStatements);
                        if (yieldIndex < 0) {
                            throw Errors.shouldNotReachHere("missing synthetic module yield");
                        }
                        List<ParseResult.Void> linkStatements = new ArrayList<>(scopeInit.size() + yieldIndex);
                        linkStatements.addAll(scopeInit);
                        for (int i = 0; i < yieldIndex; i++) {
                            ParseResult.Void statement = statements[i];
                            linkStatements.add(statement);
                            scopeInit.add(statement);
                        }
                        moduleLinkBody = ParseResult.Void.of(linkStatements);
                        scopeInit.add(statements[yieldIndex]);
                        blockNode = createExprBlock(Arrays.copyOfRange(statements, yieldIndex + 1, statements.length));
                    } else {
                        blockNode = transformStatements(blockStatements, block.isTerminal(), block.isExpressionBlock() || block.isParameterBlock());
                    }

                    boolean moduleAsyncUsingScope = block.isModuleBody() && usingScopeInfo != null && usingScopeInfo.async;
                    FunctionNode function = lc.getCurrentFunction();
                    blockNode = handleFunctionReturn(function, blockNode);
                    if (currentFunction.isDerivedConstructor()) {
                        blockNode = finishDerivedConstructorBody(function, blockNode);
                    }
                    blockNode = tagBody(blockNode, block);

                    if (moduleAsyncUsingScope) {
                        blockNode = wrapUsingScope(blockNode, true, usingScopeInfo.capabilityVar, usingScopeInfo.errorVar);
                        usingScopeWrapped = true;
                    }

                    if (moduleLinkBody != null) {
                        moduleBodyParts = new ModuleBodyParts(moduleLinkBody, blockNode, environment.getCurrentBlockScopeSlot());
                    }
                    if (!scopeInit.isEmpty()) {
                        blockNode = ParseResult.Void.of(scopeInit).andThen(blockNode);
                    }
                } else {
                    // Move hoistable declaration to the front of the block
                    List<Statement> newBlockStatements = null;
                    for (Statement statement : blockStatements) {
                        if (statement instanceof VarNode) {
                            VarNode varNode = (VarNode) statement;
                            if (varNode.isHoistableDeclaration()) {
                                if (newBlockStatements == null) {
                                    newBlockStatements = new ArrayList<>();
                                }
                                newBlockStatements.add(statement);
                            }
                        }
                    }
                    if (newBlockStatements == null) {
                        // no hoistable declarations
                        newBlockStatements = blockStatements;
                    } else {
                        // append other statements
                        for (Statement statement : blockStatements) {
                            if (statement instanceof VarNode) {
                                VarNode varNode = (VarNode) statement;
                                if (varNode.isHoistableDeclaration()) {
                                    if (annexBBlockToFunctionTransfer(varNode)) {
                                        newBlockStatements.add(varNode.setFlag(VarNode.IS_ANNEXB_BLOCK_TO_FUNCTION_TRANSFER));
                                    } // else among declarations already
                                    continue;
                                }
                            }
                            newBlockStatements.add(statement);
                        }
                    }
                    blockNode = transformStatements(newBlockStatements, block.isTerminal(), block.isExpressionBlock() || block.isParameterBlock(), scopeInit);
                }
            } finally {
                currentUsingScope = parentUsingScope;
            }

            if (usingScopeInfo != null && !usingScopeWrapped) {
                blockNode = wrapUsingScope(blockNode, usingScopeInfo.async, usingScopeInfo.capabilityVar, usingScopeInfo.errorVar);
                if (moduleBodyParts != null) {
                    ParseResult.Expr evalBody = wrapUsingScope(moduleBodyParts.evalBody(), usingScopeInfo.async, usingScopeInfo.capabilityVar, usingScopeInfo.errorVar);
                    moduleBodyParts = new ModuleBodyParts(moduleBodyParts.linkBody(), evalBody, moduleBodyParts.blockScopeSlot());
                }
            }

            if (moduleBodyParts != null && JSConfig.SplitModuleRoot) {
                ParseResult.Void initializeEnvironment = factory.createModuleInitializeEnvironment(moduleBodyParts.linkBody(), moduleBodyParts.blockScopeSlot());
                ParseResult.Void wrappedLinkBody = blockEnv.wrapBlockScope(initializeEnvironment);
                moduleBodyParts = new ModuleBodyParts(wrappedLinkBody, moduleBodyParts.evalBody(), moduleBodyParts.blockScopeSlot());
                result = blockNode;
            } else {
                result = blockEnv.wrapBlockScope(blockNode);
            }
            hasBytecodeBlockScope = blockEnv.hasBytecodeBlockScope();
        }
        // Parameter initialization must precede (i.e. wrap) the (async) generator function body
        if (block.isFunctionBody()) {
            if (currentFunction.isGeneratorFunction() && !currentFunction.isModule()) {
                result = finishGeneratorBody(result);
            }
        }
        result = hasBytecodeBlockScope ? wrapSourceSection(result, block) : ensureHasSourceSection(result, block);
        if (moduleBodyParts != null) {
            return new TranslatedFunctionBody(result, moduleBodyParts);
        }
        return result;
    }

    private boolean annexBBlockToFunctionTransfer(VarNode varNode) {
        return context.isOptionAnnexB() && !environment.isStrictMode() && varNode.isFunctionDeclaration();
    }

    private boolean allowScopeOptimization() {
        return context.getLanguageOptions().scopeOptimization();
    }

    @SuppressWarnings("static-method")
    private boolean allowTDZOptimization() {
        return false;
    }

    /**
     * Initialize block-scoped symbols with a <i>dead</i> marker value.
     */
    private void createTemporalDeadZoneInit(Scope blockScope, List<ParseResult.Void> blockWithInit) {
        assert blockScope.hasBlockScopedOrRedeclaredSymbols() && !(environment instanceof GlobalEnvironment);

        List<FrameSlotVarRef> slotsWithTDZ = new ArrayList<>();
        for (Symbol symbol : blockScope.getSymbols()) {
            if (symbol.isImportBinding()) {
                continue;
            }
            if (symbol.isBlockScoped() && !symbol.hasBeenDeclared()) {
                // Exported variables always need a temporal dead zone. We do not track which
                // bindings are exported, so we assume all bindings in the module scope may be.
                // Also, variables declared in a switch block always need a temporal dead zone since
                // generally, there is no dominance relationship between declaration and use.
                // In other cases, we can statically determine if a local use is in the TDZ,
                // so we can skip the initialization if there is no non-local use (or eval).
                // However, we currently need to initialize the variable for instrumentation.
                if (symbol.isClosedOver() || symbol.isDeclaredInSwitchBlock() || blockScope.isModuleScope() || blockScope.hasNestedEval() || !allowScopeOptimization() || !allowTDZOptimization()) {
                    FrameSlotVarRef slotRef = (FrameSlotVarRef) findScopeVar(symbol.getNameTS(), true);
                    assert JSFrameUtil.hasTemporalDeadZone(slotRef.getFrameSlot()) : slotRef.getFrameSlot();
                    slotsWithTDZ.add(slotRef);
                }
            }
            if (symbol.isVarRedeclaredHere()) {
                // redeclaration of parameter binding; initial value is copied from outer scope.
                assert blockScope.isFunctionBodyScope();
                VarRef outerVarRef = environment.findBlockScopedVar(symbol.getNameTS());
                VarRef innerVarRef = findScopeVar(symbol.getNameTS(), true);
                ParseResult.Expr outerVar = outerVarRef.emitRead();
                blockWithInit.add(innerVarRef.emitWrite(outerVar));
            }
        }

        if (!slotsWithTDZ.isEmpty()) {
            slotsWithTDZ.sort(Comparator.comparingInt(FrameSlotVarRef::getScopeLevel));
            if (slotsWithTDZ.size() == 1 || slotsWithTDZ.get(0).getScopeLevel() == slotsWithTDZ.get(slotsWithTDZ.size() - 1).getScopeLevel()) {
                // all slots are in the same frame
                var scope = slotsWithTDZ.get(0).emitLoadScopeFrame();
                if (scope == BytecodeFactory.LoadScopeFrame.current()) {
                    JSFrameSlot[] slots = new JSFrameSlot[slotsWithTDZ.size()];
                    for (int i = 0; i < slots.length; i++) {
                        slots[i] = slotsWithTDZ.get(i).getFrameSlot();
                    }
                    blockWithInit.add(factory.createClearFrameSlots(scope, slots, 0, slots.length));
                } else {
                    int[] slots = new int[slotsWithTDZ.size()];
                    for (int i = 0; i < slots.length; i++) {
                        slots[i] = slotsWithTDZ.get(i).getFrameSlot().getIndex();
                    }
                    blockWithInit.add(factory.createClearScopeFrameSlots(scope, slots, 0, slots.length));
                }
            } else {
                // we have slots in separate frames
                int[] slots = new int[slotsWithTDZ.size()];
                JSFrameSlot[] fslots = new JSFrameSlot[slotsWithTDZ.size()];
                for (int from = 0; from < slots.length;) {
                    FrameSlotVarRef first = slotsWithTDZ.get(from);
                    var scope = first.emitLoadScopeFrame();
                    slots[from] = slotsWithTDZ.get(from).getFrameSlot().getIndex();
                    fslots[from] = slotsWithTDZ.get(from).getFrameSlot();
                    int to = from + 1;
                    while (to < slots.length) {
                        FrameSlotVarRef next = slotsWithTDZ.get(to);
                        if (next.getScopeLevel() != first.getScopeLevel()) {
                            break;
                        }
                        slots[to] = next.getFrameSlot().getIndex();
                        fslots[to] = next.getFrameSlot();
                        to++;
                    }
                    if (scope == BytecodeFactory.LoadScopeFrame.current()) {
                        blockWithInit.add(factory.createClearFrameSlots(scope, fslots, from, to));
                    } else {
                        blockWithInit.add(factory.createClearScopeFrameSlots(scope, slots, from, to));
                    }
                    from = to;
                }
            }
        }
    }

    private ParseResult.Void wrapTemporalDeadZoneInit(Scope scope, ParseResult.Void blockBody) {
        if (!scope.hasBlockScopedOrRedeclaredSymbols()) {
            return blockBody;
        }
        List<ParseResult.Void> init = new ArrayList<>(4);
        createTemporalDeadZoneInit(scope, init);
        if (init.isEmpty()) {
            return blockBody;
        } else {
            return init.stream().reduce(ParseResult.empty(), ParseResult.Void::andThen).andThen(blockBody);
        }
    }

    private void createResolveImports(FunctionNode functionNode, List<ParseResult.Void> declarations) {
        assert functionNode.isModule();

        // Assert: all named exports from module are resolvable.
        for (ImportEntry importEntry : functionNode.getModule().getImportEntries()) {
            ModuleRequest moduleRequest = importEntry.getModuleRequest();
            TruffleString localName = importEntry.getLocalName();
            String localNameJS = localName.toJavaStringUncached();
            ParseResult.Expr thisModule = getActiveModule();
            if (importEntry.getImportName().equals(Module.STAR_NAME)) { // namespace-object
                assert functionNode.getBody().getScope().hasSymbol(localNameJS) && functionNode.getBody().getScope().getExistingSymbol(localNameJS).hasBeenDeclared();
                declarations.add(environment.findLocalVar(localName).emitWrite(factory.createResolveStarImport(thisModule, moduleRequest)));
            } else if (importEntry.getImportName().equals(Module.SOURCE_IMPORT_NAME)) { // source
                assert functionNode.getBody().getScope().hasSymbol(localNameJS) && functionNode.getBody().getScope().getExistingSymbol(localNameJS).hasBeenDeclared();
                declarations.add(environment.findLocalVar(localName).emitWrite(factory.createResolveSourceImport(thisModule, moduleRequest)));
            } else {
                assert functionNode.getBody().getScope().hasSymbol(localNameJS) && functionNode.getBody().getScope().getExistingSymbol(localNameJS).isImportBinding();
                declarations.add(environment.findLocalVar(localName).emitWrite(factory.createResolveNamedImport(thisModule, moduleRequest, importEntry.getImportName())));
            }
        }
    }

    private static int findSyntheticModuleYieldIndex(List<Statement> statements) {
        int yieldIndex = -1;
        for (int i = 0; i < statements.size(); i++) {
            if (isSyntheticModuleYieldStatement(statements.get(i))) {
                assert yieldIndex == -1 : "multiple synthetic module yields";
                yieldIndex = i;
            }
        }
        return yieldIndex;
    }

    private static boolean isSyntheticModuleYieldStatement(Statement statement) {
        return statement instanceof ExpressionStatement expressionStatement &&
                        expressionStatement.getExpression() instanceof UnaryNode unaryNode &&
                        unaryNode.isTokenType(TokenType.YIELD) && Token.descLength(unaryNode.getToken()) == 0;
    }

    /**
     * Create var-declared dynamic scope bindings in the variable environment of the caller.
     */
    private void prependDynamicScopeBindingInit(Block block, List<ParseResult.Void> blockWithInit) {
        assert currentFunction().isCallerContextEval();
        for (Symbol symbol : block.getSymbols()) {
            if (symbol.isVar() && !environment.getVariableEnvironment().hasLocalVar(symbol.getName())) {
                blockWithInit.add(createDynamicScopeBinding(symbol.getNameTS(), true));
            }
        }
    }

    private ParseResult.Void createDynamicScopeBinding(TruffleString varName, boolean deleteable) {
        assert deleteable;
        VarRef dynamicScopeVar = environment.findDynamicScopeVar();
        assert dynamicScopeVar.isFrameVar();
        VarRef dynamicScopeTempVar = environment.createTempVar();
        ParseResult.Expr initDynamicScope = dynamicScopeVar.emitWrite(factory.createObjectWithPrototype(factory.createConstantNull()));
        return b -> {
            b.beginBlock();
            dynamicScopeTempVar.emitWrite(dynamicScopeVar.emitRead()).acceptVoid(b);
            b.beginIfThen();
            b.beginIsUndefined();
            dynamicScopeTempVar.emitRead().accept(b);
            b.endIsUndefined();
            dynamicScopeTempVar.emitWrite(initDynamicScope).acceptVoid(b);
            b.endIfThen();
            b.beginIfThen();
            b.beginNot();
            b.beginHasProperty(varName);
            dynamicScopeTempVar.emitRead().accept(b);
            b.endHasProperty();
            b.endNot();
            b.beginSetProperty(varName, false);
            dynamicScopeTempVar.emitRead().accept(b);
            factory.createConstantUndefined().accept(b);
            b.endSetProperty();
            b.endIfThen();
            b.endBlock();
        };
    }

    private ParseResult.Expr transformStatements(List<Statement> blockStatements, boolean terminal, boolean expressionBlock) {
        return createBlock(transformStatementsToArray(blockStatements), terminal, expressionBlock);
    }

    private ParseResult.Expr[] transformStatementsToArray(List<Statement> blockStatements) {
        ParseResult.Expr[] statements = javaScriptNodeArray(blockStatements.size());
        transformStatements(blockStatements, statements, 0);
        return statements;
    }

    private ParseResult.Expr transformStatements(List<Statement> blockStatements, boolean terminal, boolean expressionBlock, List<ParseResult.Void> prolog) {
        final int size = prolog.size() + blockStatements.size();
        ParseResult.Expr[] statements = javaScriptNodeArray(size);
        int pos = 0;
        if (!prolog.isEmpty()) {
            for (; pos < prolog.size(); pos++) {
                statements[pos] = prolog.get(pos).asUndefinedExpr();
            }
        }
        transformStatements(blockStatements, statements, pos);
        return createBlock(statements, terminal, expressionBlock);
    }

    private void transformStatements(List<Statement> blockStatements, ParseResult.Expr[] statements, int destPos) {
        int pos = destPos;
        int lastNonEmptyIndex = -1;
        boolean returnsLastStatementResult = currentFunction().returnsLastStatementResult();
        for (int i = 0; i < blockStatements.size(); i++) {
            Statement statement = blockStatements.get(i);
            ParseResult.Expr statementNode = transformStatementInBlock(statement);
            if (returnsLastStatementResult) {
                if (statement.isCompletionValueNeverEmpty()) {
                    lastNonEmptyIndex = pos;
                } else {
                    if (lastNonEmptyIndex >= 0) {
                        statements[lastNonEmptyIndex] = wrapSetCompletionValue(statements[lastNonEmptyIndex]);
                        lastNonEmptyIndex = -1;
                    }
                }
            }
            statements[pos++] = statementNode;
        }
        if (returnsLastStatementResult && lastNonEmptyIndex >= 0) {
            statements[lastNonEmptyIndex] = wrapSetCompletionValue(statements[lastNonEmptyIndex]);
        }

        assert pos == statements.length;
    }

    /**
     * Creates deferred scope initialization in the entered environment, before body translation.
     * Parameter setup may mark declarations and mapped arguments; dynamic-scope setup may reserve
     * slots. Invoke once, in translation order, rather than as a repeatable analysis pass.
     */
    private List<ParseResult.Void> createBlockProlog(Block block) {
        FunctionEnvironment currentFunction = currentFunction();
        List<ParseResult.Void> scopeInit = new ArrayList<>(block.getSymbolCount());
        if (block.getScope().hasBlockScopedOrRedeclaredSymbols() && !(environment instanceof GlobalEnvironment)) {
            createTemporalDeadZoneInit(block.getScope(), scopeInit);
        }
        if (block.isModuleBody()) {
            createResolveImports(lc.getCurrentFunction(), scopeInit);
        }
        if (block.getScope().isFunctionTopScope() || block.getScope().isEvalScope()) {
            prepareParameters(scopeInit);
        }
        if (block.isParameterBlock() || block.isFunctionBody()) {
            // If there is a parameter scope, we declare a dynamic eval scope in both.
            // This is intentional: eval in parameter expressions share a common var scope that
            // is separate from the function body.
            // Tracking eval separately for parameter and body blocks would allow us to be more
            // precise w.r.t. dynamic eval scope bindings but probably not worth it since eval
            // in parameter expressions is rare and there's little cost in an unused frame slot.
            if (!currentFunction.isGlobal() && currentFunction.isDynamicallyScoped()) {
                environment.reserveDynamicScopeSlot();
            }
            if (block.isFunctionBody()) {
                if (currentFunction.isCallerContextEval()) {
                    prependDynamicScopeBindingInit(block, scopeInit);
                }
            }
        }
        return scopeInit;
    }

    private EnvironmentCloseable enterBlockEnvironment(Block block) {
        return new EnvironmentCloseable(prepareBlockEnvironment(block));
    }

    private Environment prepareBlockEnvironment(Block block) {
        // Global lexical environment is shared by scripts (but not eval).
        // Note: indirect eval creates a new environment for lexically-scoped declarations.
        // Note 2: When argument names are present in Source, use standard (local) block environment
        // for function-like semantics, not the global scope.
        if (block.isFunctionBody() && lc.getCurrentFunction().isScript() && this.argumentNames == null) {
            FunctionEnvironment currentFunction = currentFunction();
            if (!currentFunction.isEval()) {
                GlobalEnvironment globalEnv = new GlobalEnvironment(environment, nodeFactory, context);
                setupGlobalEnvironment(globalEnv, block);
                return globalEnv;
            } else if (currentFunction.isIndirectEval()) {
                GlobalEnvironment globalEnv = new GlobalEnvironment(environment, nodeFactory, context);
                BlockEnvironment blockEnv = new BlockEnvironment(globalEnv, nodeFactory, context, block.getScope());
                blockEnv.addFrameSlotsFromSymbols(block.getScope().getSymbols());
                return blockEnv;
            } else {
                assert currentFunction.isDirectEval();
                // We already have a global environment.
            }
        }

        return prepareBlockEnvironment(block.getScope());
    }

    /**
     * Registers bindings from parser symbols before translating the scope's statements. Slot
     * registration remains open for lowering temporaries. This does not advance TDZ declaration
     * state or create builder locals; initialization is handled by {@link #createBlockProlog}.
     */
    private Environment prepareBlockEnvironment(Scope scope) {
        if (scope != null) {
            /*
             * The function environment is filled with top-level vars from the function body, unless
             * the function has parameter expressions, then the function body gets a separate scope
             * and we populate the env with parameter vars (cf. FunctionDeclarationInstantiation).
             */
            if (scope.isFunctionTopScope() || scope.isEvalScope()) {
                assert environment instanceof FunctionEnvironment;
                Environment functionEnv = environment;

                FunctionNode function = lc.getCurrentFunction();
                assert function.hasClosures() || !hasClosures(function.getBody()) : function;
                if (function.isModule() || (allowScopeOptimization()
                                ? BlockEnvironment.isScopeCaptured(scope)
                                : (function.hasClosures() || function.hasEval()))) {
                    functionEnv = new BlockEnvironment(environment, nodeFactory, context, scope);
                }

                // Debugger-evaluated var and function declarations must outlive the temporary
                // inline-script frame, so resolve them through the global environment.
                boolean debugEval = currentFunction().getParent() instanceof DebugEnvironment;
                boolean onlyBlockScoped = currentFunction().isCallerContextEval() || debugEval;

                addFunctionFrameSlots(functionEnv, function);

                functionEnv.addFrameSlotsFromSymbols(scope.getSymbols(), onlyBlockScoped, null);

                return functionEnv;
            } else if (scope.hasDeclarations() || JSConfig.ManyBlockScopes) {
                BlockEnvironment blockEnv = new BlockEnvironment(environment, nodeFactory, context, scope);
                blockEnv.addFrameSlotsFromSymbols(scope.getSymbols());
                return blockEnv;
            }
        }
        return environment;
    }

    private Environment newPerIterationEnvironment(Scope scope) {
        BlockEnvironment blockEnv = new BlockEnvironment(environment, nodeFactory, context, scope);
        blockEnv.addFrameSlotsFromSymbols(scope.getSymbols(), true, (!scope.hasNestedEval() && allowScopeOptimization()) ? Symbol::isClosedOver : null);
        return blockEnv;
    }

    private void addFunctionFrameSlots(Environment env, FunctionNode function) {
        if (function.needsArguments()) {
            assert function.getBody().getScope().hasSymbol(ARGUMENTS) : function;
            env.reserveArgumentsSlot();
        }

        FunctionEnvironment currentFunction = env.function();
        if (needsThisSlot(function, currentFunction)) {
            env.reserveThisSlot();
        }
        if (function.needsSuper()) {
            // arrow functions need to access [[HomeObject]] from outer non-arrow scope
            // note: an arrow function using <super> also needs <this> access
            assert function.isMethod();
            env.reserveSuperSlot();
        }
        if (function.needsNewTarget()) {
            env.reserveNewTargetSlot();
        }
    }

    private boolean needsThisSlot(FunctionNode function, FunctionEnvironment currentFunction) {
        if (currentFunction.isGlobal()) {
            return false;
        }
        // Reserve this slot if function uses this or has super(). Arrow functions and direct eval
        // in a derived class constructor must use the constructor's this slot. Otherwise,
        // non-strict direct eval uses the caller's `this` but gets it via the this argument.
        if (function.needsThis() && !((function.isArrow() || currentFunction.isDirectEval()) && currentFunction.getNonArrowParentFunction().isDerivedConstructor())) {
            return true;
        }
        if (function.needsSuper()) {
            assert function.isMethod();
            // A method using `super` also needs `this`.
            return true;
        }
        if (function.isClassConstructor() && (lc.getCurrentClass().needsInitializeInstanceElements())) {
            // Allocate the this slot to ensure InitializeInstanceElements is performed
            // regardless of whether the class constructor itself uses `this`.
            // Note: the this slot could be elided in this case.
            return true;
        }
        return false;
    }

    /**
     * Set up slots for lexical declarations in the global environment.
     *
     * @see #collectGlobalVars(FunctionNode, boolean)
     */
    private static void setupGlobalEnvironment(GlobalEnvironment globalEnv, Block block) {
        for (com.oracle.js.parser.ir.Symbol symbol : block.getSymbols()) {
            if (symbol.isImportBinding()) {
                continue; // no frame slot required
            }
            if (symbol.isBlockScoped()) {
                globalEnv.addLexicalDeclaration(symbol.getNameTS(), symbol.isConst());
            } else if (symbol.isGlobal() && symbol.isVar()) {
                globalEnv.addVarDeclaration(symbol.getNameTS());
            }
        }
    }

    private ParseResult.Expr transformStatementInBlock(Statement statement) {
        return transform(statement);
    }

    @Override
    public ParseResult.Expr enterBlockStatement(BlockStatement blockStatement) {
        return transform(blockStatement.getBlock());
    }

    @Override
    public ParseResult.Expr enterLiteralNode(LiteralNode<?> literalNode) {
        if (literalNode instanceof LiteralNode.ArrayLiteralNode) {
            return tagExpression(createArrayLiteral(((LiteralNode.ArrayLiteralNode) literalNode).getElementExpressions()), literalNode);
        } else {
            return tagExpression(enterLiteralDefaultNode(literalNode), literalNode);
        }
    }

    private ParseResult.Expr enterLiteralDefaultNode(LiteralNode<?> literalNode) {
        Object value = literalNode.getValue();
        if (value == null) {
            return factory.createConstantNull();
        } else if (value instanceof Long) { // we don't support long type
            long longValue = (long) value;
            if (JSRuntime.isSafeInteger(longValue)) {
                return factory.createConstantSafeInteger(longValue);
            }
            return factory.createConstantDouble(longValue);
        } else if (value instanceof Lexer.RegexToken) {
            return factory.createRegExpLiteral(((Lexer.RegexToken) value).getExpressionTS(), ((Lexer.RegexToken) value).getOptionsTS());
        } else if (value instanceof BigInteger) {
            value = BigInt.fromBigInteger((BigInteger) value);
        }
        return factory.createConstant(value);
    }

    private ParseResult.Expr createArrayLiteral(List<? extends Expression> elementExpressions) {
        ParseResult.Expr[] elements = javaScriptNodeArray(elementExpressions.size());
        boolean hasSpread = false;
        boolean hasElement = false;
        boolean hasHoles = false;
        for (int i = 0; i < elementExpressions.size(); i++) {
            Expression elementExpression = elementExpressions.get(i);
            hasSpread = hasSpread || elementExpression != null && elementExpression.isTokenType(TokenType.SPREAD_ARRAY);
            hasElement = hasElement || elementExpression != null;
            hasHoles = hasHoles || elementExpression == null;
            elements[i] = elementExpression != null ? transform(elementExpression) : factory.createArrayHole();
        }
        if (!hasSpread && !hasElement) {
            return factory.createEmptyArrayLiteral(elements.length);
        }
        if (!hasSpread && hasHoles) {
            return factory.createHolesArrayLiteral(elements);
        }
        return hasSpread ? factory.createArrayLiteralWithSpread(elements) : factory.createArrayLiteral(elements);
    }

    @Override
    public ParseResult.Expr enterIdentNode(IdentNode identNode) {
        assert !identNode.isPropertyName();
        final ParseResult.Expr result;
        if (identNode.isThis()) {
            result = createThisNode();
        } else if (identNode.isSuper()) {
            result = enterIdentNodeSuper(identNode);
        } else if (identNode.isNewTarget()) {
            result = enterNewTarget();
        } else if (identNode.isImportMeta()) {
            result = enterImportMeta();
        } else if (identNode.isPrivateInCheck()) {
            TruffleString privateVarName = identNode.getNameTS();
            VarRef privateVarRef = environment.findLocalVar(privateVarName);
            ParseResult.Expr readNode = privateVarRef.emitRead();
            JSFrameSlot frameSlot = privateVarRef.getFrameSlot();
            if (JSFrameUtil.needsPrivateBrandCheck(frameSlot)) {
                // Create a brand node so that a brand check can be performed in the InNode.
                result = getPrivateBrandNode(frameSlot, privateVarRef);
            } else {
                result = readNode;
            }
        } else {
            TruffleString varName = identNode.getNameTS();
            VarRef varRef = findScopeVarCheckTDZ(varName, false);
            result = varRef.emitRead();
        }
        return tagExpression(result, identNode);
    }

    private ParseResult.Expr enterNewTarget() {
        return environment.findNewTargetVar().emitRead();
    }

    private ParseResult.Expr enterIdentNodeSuper(IdentNode identNode) {
        throw Errors.shouldNotReachHere("super reference must be lowered by its enclosing access or call: " + identNode);
    }

    private ParseResult.Expr createThisNode() {
        if (currentFunction().isGlobal()) {
            return factory.createAccessThis();
        } else {
            return checkThisBindingInitialized(environment.findThisVar().emitRead());
        }
    }

    private ParseResult.Expr createThisNodeUnchecked() {
        if (currentFunction().isGlobal()) {
            return factory.createAccessThis();
        } else {
            return environment.findThisVar().emitRead();
        }
    }

    private ParseResult.Expr checkThisBindingInitialized(ParseResult.Expr accessThisNode) {
        // TODO in most cases we should be able to prove that `this` is already initialized
        if (currentFunction().getNonArrowParentFunction().isDerivedConstructor()) {
            return factory.createDerivedConstructorThis(accessThisNode);
        }
        return accessThisNode;
    }

    private ParseResult.Expr enterImportMeta() {
        return factory.createImportMeta(getActiveModule());
    }

    private ParseResult.Expr getActiveModule() {
        assert lc.inModule();
        return environment.findActiveModule().emitRead();
    }

    private VarRef findScopeVar(TruffleString name, boolean skipWith) {
        return environment.findVar(name, skipWith);
    }

    private VarRef findScopeVarCheckTDZ(TruffleString name, boolean initializationAssignment) {
        VarRef varRef = findScopeVar(name, false);
        if (varRef.isFunctionLocal()) {
            if (varRef.hasBeenDeclared()) {
                return varRef;
            }
            Symbol symbol = lc.getCurrentScope().findBlockScopedSymbolInFunction(varRef.getName().toJavaStringUncached());
            if (symbol == null) {
                // variable is not block-scoped
                return varRef;
            } else if (symbol.hasBeenDeclared()) {
                // variable has been unconditionally declared already
                return varRef;
            } else if (symbol.isDeclaredInSwitchBlock()) {
                // we cannot statically determine whether a block-scoped variable is in TDZ
                // in an unprotected switch case context, so we always need a dynamic check
                return varRef.withTDZCheck();
            } else if (initializationAssignment) {
                varRef.setHasBeenDeclared(true);
                return varRef;
            } else {
                // variable reference is unconditionally in the temporal dead zone, i.e.,
                // var ref is in declaring function and in scope but before the actual declaration
                // Note: may not throw a ReferenceError if shadowed by a with statement.
                return varRef.withTDZCheck();
            }
        }
        return varRef.withTDZCheck();
    }

    @Override
    public ParseResult.Expr enterVarNode(VarNode varNode) {
        TruffleString varName = varNode.getName().getNameTS();
        assert currentFunction().isGlobal() && (!varNode.isBlockScoped() || lc.getCurrentBlock().isFunctionBody()) || !findScopeVar(varName, true).isGlobal() ||
                        currentFunction().isCallerContextEval() : varNode;

        Symbol symbol = null;
        VarRef varRef = null;
        if (varNode.isBlockScoped()) {
            // below, `symbol!=null` implies `isBlockScoped`
            symbol = lc.getCurrentScope().getExistingSymbol(varNode.getName().getName());
            varRef = findScopeVar(varName, true);
            assert symbol != null && varRef != null : varName;
        }

        ParseResult.Expr assignment;
        if (varNode.isAssignment()) {
            assignment = createVarAssignNode(varNode, varName);
        } else if (symbol != null && (!varNode.isDestructuring() || symbol.isDeclaredInSwitchBlock()) && !symbol.hasBeenDeclared()) {
            assert varNode.isBlockScoped();
            assignment = varRef.emitWrite(factory.createConstantUndefined());
        } else {
            assignment = factory.createEmpty();
        }
        // mark block-scoped symbols as declared, except:
        // (a) symbols declared in a switch case always need the dynamic TDZ check
        // (b) destructuring: the symbol does not come alive until the destructuring assignment
        if (symbol != null && (!symbol.isDeclaredInSwitchBlock() && !varNode.isDestructuring())) {
            assert varNode.isBlockScoped();
            varRef.setHasBeenDeclared(true);
        }
        return assignment;
    }

    private ParseResult.Expr createVarAssignNode(VarNode varNode, TruffleString varName) {
        ParseResult.Expr assignment = null;
        if (varNode.isBlockScoped() && varNode.isFunctionDeclaration() && context.isOptionAnnexB()) {
            // B.3.3 Block-Level Function Declarations Web Legacy Compatibility Semantics
            FunctionNode fn = lc.getCurrentFunction();
            if (!fn.isStrict()) {
                Symbol symbol = lc.getCurrentScope().getExistingSymbol(varName.toJavaStringUncached());
                if (symbol.isHoistedBlockFunctionDeclaration()) {
                    if (varNode.getFlag(VarNode.IS_ANNEXB_BLOCK_TO_FUNCTION_TRANSFER)) {
                        assert hasVarSymbol(fn.getVarDeclarationBlock().getScope(), varName) : varName;
                        ParseResult.Expr blockScopeValue = findScopeVar(varName, false).emitRead();
                        assignment = environment.findVar(varName, true, false, true, false, false).withRequired(false).emitWrite(blockScopeValue);
                        assignment = tagExpression(assignment, varNode);
                    }
                }
            }
        }
        if (assignment == null) {
            ParseResult.Expr rhs = transform(varNode.getAssignmentSource());
            assignment = findScopeVar(varName, false).emitWrite(rhs);
        }

        if (varNode.isUsing()) {
            UsingScopeInfo usingScopeInfo = currentUsingScope;
            assert usingScopeInfo != null : varNode;
            ParseResult.Expr register = factory.createRegisterDisposableResource(usingScopeInfo.capabilityVar.emitRead(), findScopeVar(varName, false).emitRead(), varNode.isAwaitUsing());
            assignment = createExprBlock(assignment, register);
        }

        // class declarations are not statements nor expressions
        if (varNode.isClassDeclaration()) {
            return discardResult(assignment);
        }
        // do not halt on function declarations
        if (!varNode.isHoistableDeclaration()) {
            assignment = tagStatement(assignment, varNode);
        }
        assignment = ensureHasSourceSection(assignment, varNode);
        return discardResult(assignment);
    }

    private static boolean hasVarSymbol(Scope scope, TruffleString varName) {
        Symbol varSymbol = scope.getExistingSymbol(varName.toJavaStringUncached());
        return varSymbol != null && (varSymbol.isVar() && !varSymbol.isParam());
    }

    @Override
    public ParseResult.Expr enterWhileNode(com.oracle.js.parser.ir.WhileNode whileNode) {
        ParseResult.Expr test = transform(whileNode.getTest());
        test = tagStatement(test, whileNode.getTest());
        try (JumpTargetCloseable<ContinueTarget> target = currentFunction().pushContinueTarget(null)) {
            ParseResult.Expr body = transform(whileNode.getBody());
            ParseResult.Void wrappedBody = wrapClearCompletionValue(target.wrapContinueTargetNode(body));
            ParseResult.Void result;
            if (whileNode.isDoWhile()) {
                result = createDoWhile(test, wrappedBody);
            } else {
                result = createWhileDo(test, wrappedBody);
            }
            return wrapClearAndGetCompletionValue(target.wrapBreakTargetNode(ensureHasSourceSection(result, whileNode)));
        }
    }

    private static boolean isConstantFalse(ParseResult.Expr condition) {
        return condition.isConstant() && !JSRuntime.toBoolean(condition.constantValue());
    }

    private ParseResult.Void createDoWhile(ParseResult.Expr condition, ParseResult.Void body) {
        if (isConstantFalse(condition)) {
            return body;
        }
        var repeatingNode = factory.createDoWhileRepeatingNode(condition, body);
        return factory.createDoWhile(factory.createLoopNode(repeatingNode));
    }

    private ParseResult.Void createWhileDo(ParseResult.Expr condition, ParseResult.Void body) {
        if (isConstantFalse(condition)) {
            return ParseResult.empty();
        }
        var repeatingNode = factory.createWhileDoRepeatingNode(condition, body);
        return factory.createWhileDo(factory.createLoopNode(repeatingNode));
    }

    private ParseResult.Expr wrapGetCompletionValue(ParseResult.Expr target) {
        if (currentFunction().returnsLastStatementResult()) {
            VarRef returnVar = environment.findTempVar(currentFunction().getReturnSlot());
            return createExprBlock(target, returnVar.emitRead());
        }
        return target;
    }

    /**
     * Sets the completion value to the return value of the statement, which must never be empty.
     */
    private ParseResult.Expr wrapSetCompletionValue(ParseResult.Expr statement) {
        if (currentFunction().returnsLastStatementResult()) {
            VarRef returnVar = environment.findTempVar(currentFunction().getReturnSlot());
            return returnVar.emitWrite(statement);
        }
        return statement;
    }

    private ParseResult.Void wrapClearCompletionValue(ParseResult.Void statement) {
        if (currentFunction().returnsLastStatementResult()) {
            VarRef returnVar = environment.findTempVar(currentFunction().getReturnSlot());
            return returnVar.emitWrite(factory.createConstantUndefined()).andThen(statement);
        }
        return statement;
    }

    /**
     * Wraps a statement, completion value of which is never the value empty. Sets the completion
     * value to undefined, executes the statement, and reads and returns the completion value.
     */
    private ParseResult.Expr wrapClearAndGetCompletionValue(ParseResult.Void statement) {
        if (currentFunction().returnsLastStatementResult()) {
            VarRef returnVar = environment.findTempVar(currentFunction().getReturnSlot());
            return returnVar.emitWrite(factory.createConstantUndefined()).andThen(statement).andThen(returnVar.emitRead());
        }
        return statement.asUndefinedExpr();
    }

    private ParseResult.Void wrapSaveAndRestoreCompletionValue(ParseResult.Void statement) {
        if (currentFunction().returnsLastStatementResult()) {
            VarRef returnVar = environment.findTempVar(currentFunction().getReturnSlot());
            VarRef tempVar = environment.createTempVar();
            return createVoidBlock(tempVar.emitWrite(returnVar.emitRead()), statement, returnVar.emitWrite(tempVar.emitRead()));
        }
        return statement;
    }

    private ParseResult.Expr wrapUsingScope(ParseResult.Expr blockBody, boolean async, VarRef capabilityVar, VarRef errorVar) {
        ParseResult.Void catchBlock = factory.createThrow(errorVar.emitRead());
        ParseResult.Void tryCatch = factory.createTryCatch(blockBody, catchBlock, errorVar.emitWrite(factory.emitLoadExceptionAsErrorObject()), UnaryOperator.identity(), null, null);
        ParseResult.Void finallyBlock;
        if (async) {
            currentFunction().addAwait();
            ParseResult.Expr asyncContextNode = environment.findTempVar(currentFunction().getAsyncContextSlot()).emitRead();
            finallyBlock = factory.createAsyncDisposeResources(capabilityVar.emitRead(), errorVar.emitRead(), asyncContextNode);
        } else {
            finallyBlock = factory.createDisposeResources(capabilityVar.emitRead(), errorVar.emitRead());
        }
        return createVoidBlock(
                        capabilityVar.emitWrite(factory.createDisposeCapability()),
                        errorVar.emitWrite(factory.loadJavaNull()),
                        factory.createTryFinally(tryCatch, wrapSaveAndRestoreCompletionValue(wrapClearCompletionValue(finallyBlock)))).asUndefinedExpr();
    }

    @Override
    public ParseResult.Expr enterForNode(ForNode forNode) {
        // if init is destructuring, wait with transformation
        ParseResult.Expr init = forNode.getInit() != null && !forNode.isForInOrOf() ? tagStatement(transform(forNode.getInit()), forNode.getInit()) : factory.createEmpty();
        ParseResult.Expr test = forNode.getTest() != null && forNode.getTest().getExpression() != null ? tagStatement(transform(forNode.getTest()), forNode.getTest())
                        : factory.createConstantBoolean(true);
        ParseResult.Expr modify = forNode.getModify() != null ? tagStatement(transform(forNode.getModify()), forNode.getModify()) : factory.createEmpty();
        try (JumpTargetCloseable<ContinueTarget> target = currentFunction().pushContinueTarget(null)) {
            ParseResult.Void result;
            if (forNode.isForOf()) {
                result = desugarForOf(forNode, modify, target);
            } else if (forNode.isForIn()) {
                result = desugarForIn(forNode, modify, target);
            } else if (forNode.isForAwaitOf()) {
                result = desugarForAwaitOf(forNode, modify, target);
            } else {
                ParseResult.Void body = transform(forNode.getBody());
                ParseResult.Void wrappedBody = wrapClearCompletionValue(target.wrapContinueTargetNode(body));
                result = target.wrapBreakTargetNode(desugarFor(forNode, init, test, modify, wrappedBody));
            }

            return wrapClearAndGetCompletionValue(result);
        }
    }

    private ParseResult.Void desugarFor(ForNode forNode, ParseResult.Expr init, ParseResult.Expr test, ParseResult.Expr modify, ParseResult.Void wrappedBody) {
        if (needsPerIterationScope(forNode)) {
            VarRef firstTempVar = environment.createTempVar();
            JSFrameDescriptor iterationBlockFrameDescriptor = environment.getBlockFrameDescriptor();
            FrameDescriptor iterationFrameDescriptor = translationPass == null ? iterationBlockFrameDescriptor.toFrameDescriptor()
                            : translationPass.canonicalizeFrame(iterationBlockFrameDescriptor);
            ParseResult.Void repeatingNode = factory.createForRepeatingNode(test, wrappedBody, modify, iterationFrameDescriptor, firstTempVar.emitRead(),
                            firstTempVar.emitWrite(factory.createConstantBoolean(false)), environment.getCurrentBlockScopeSlot());
            ParseResult.Void newFor = factory.createFor(factory.createLoopNode(repeatingNode));
            newFor = ensureHasSourceSection(newFor, forNode);
            return createVoidBlock(init, firstTempVar.emitWrite(factory.createConstantBoolean(true))).andThen(newFor);
        }
        ParseResult.Expr loopTest = forNode.getTest() == null ? tagStatement(test, forNode) : test;
        ParseResult.Void repeatingNode = factory.createWhileDoRepeatingNode(loopTest, createVoidBlock(wrappedBody, modify));
        ParseResult.Void whileDo = factory.createDesugaredFor(factory.createLoopNode(repeatingNode));
        if (forNode.getTest() != null) {
            whileDo = ensureHasSourceSection(whileDo, forNode);
        }
        return init.andThen(whileDo);
    }

    private ParseResult.Void desugarForIn(ForNode forNode, ParseResult.Expr modify, JumpTargetCloseable<ContinueTarget> jumpTarget) {
        ParseResult.Expr createIteratorNode;
        if (forNode.isForEach()) {
            createIteratorNode = factory.createEnumerate(modify, true);
        } else {
            assert forNode.isForIn() && !forNode.isForEach() && !forNode.isForOf();
            createIteratorNode = factory.createEnumerate(modify, false);
        }
        return desugarForInOrOfBody(forNode, factory.createGetIterator(createIteratorNode), jumpTarget);
    }

    private ParseResult.Void desugarForOf(ForNode forNode, ParseResult.Expr modify, JumpTargetCloseable<ContinueTarget> jumpTarget) {
        assert forNode.isForOf();
        ParseResult.Expr getIterator = factory.createGetIterator(modify);
        return desugarForInOrOfBody(forNode, getIterator, jumpTarget);
    }

    /**
     * Desugars a for-in/of/await-of loop body.
     *
     * <code>
     * <pre>
     * var iterator = ForIn/OfHeadEvaluation();
     * break: while (ForOfNext(IteratorNext(iterator) / Await(IteratorNext(iterator)), nextValue)) {
     *     continue: {{ // per-iteration scope
     *         let [[binding]];
     *         try {
     *             [[binding]] := nextValue;
     *             [[for:body]];
     *         } finally {
     *             nextValue = undefined;
     *         }
     *     }}
     * }
     * </pre>
     * </code>
     */
    private ParseResult.Void desugarForInOrOfBody(ForNode forNode, ParseResult.Expr iterator, JumpTargetCloseable<ContinueTarget> jumpTarget) {
        assert forNode.isForInOrOf() || forNode.isForAwaitOf();
        VarRef iteratorVar = environment.createTempVar();
        ParseResult.Void iteratorInit = iteratorVar.emitWrite(iterator);

        ParseResult.Expr iteratorNext;
        if (forNode.isForAwaitOf()) {
            iteratorNext = awaitAsyncIteratorNext(iteratorVar.emitRead());
        } else {
            iteratorNext = factory.createIteratorNext(iteratorVar.emitRead());
        }

        VarRef nextValueVar = environment.createTempVar();
        ParseResult.Expr next = factory.createForOfNext(iteratorVar.emitRead(), iteratorNext, nextValueVar.getFrameSlot());

        ParseResult.Void wrappedBody;
        try (EnvironmentCloseable blockEnv = new EnvironmentCloseable(needsPerIterationScope(forNode) ? newPerIterationEnvironment(lc.getCurrentBlock().getScope()) : environment)) {
            VarRef nextValueVarInner = environment.findTempVar(nextValueVar.getFrameSlot());
            ParseResult.Expr nextValue = nextValueVarInner.emitRead();
            ParseResult.Expr writeNext = tagStatement(desugarForHeadAssignment(forNode, nextValue), forNode);
            ParseResult.Expr body = transform(forNode.getBody());
            ParseResult.Void clearTempSlot = factory.createClearFrameSlot(nextValueVarInner.getFrameSlot());
            ParseResult.Void iterationBody;
            if (forNode.isUsingDeclaration() || forNode.isAwaitUsingDeclaration()) {
                boolean async = forNode.isAwaitUsingDeclaration();
                VarRef capabilityVar = environment.createTempVar();
                VarRef errorVar = environment.createTempVar();
                ParseResult.Expr register = factory.createRegisterDisposableResource(capabilityVar.emitRead(), nextValueVarInner.emitRead(), async);
                iterationBody = wrapUsingScope(createVoidBlock(writeNext, register, body).asUndefinedExpr(), async, capabilityVar, errorVar);
            } else {
                iterationBody = createVoidBlock(writeNext, body);
            }
            wrappedBody = blockEnv.wrapBlockScope(factory.createTryFinally(iterationBody, clearTempSlot));
        }
        wrappedBody = jumpTarget.wrapContinueTargetNode(wrappedBody);
        if (forNode.isForAwaitOf()) {
            wrappedBody = wrapAsyncIteratorClose(wrappedBody, iteratorVar.emitRead());
        } else {
            wrappedBody = factory.createIteratorCloseWrapper(wrappedBody, iteratorVar.emitRead(), false);
        }

        ParseResult.Void repeatingNode = factory.createForOfRepeatingNode(next, wrappedBody);
        ParseResult.Void loopNode = factory.createLoopNode(repeatingNode);
        ParseResult.Void whileNode = forNode.isForOf()
                        ? (forNode.isForAwaitOf() ? factory.createDesugaredForAwaitOf(loopNode) : factory.createDesugaredForOf(loopNode))
                        : factory.createDesugaredForIn(loopNode);
        whileNode = ensureHasSourceSection(whileNode, forNode);

        ParseResult.Void wrappedWhile = jumpTarget.wrapBreakTargetNode(whileNode);
        ParseResult.Void resetIterator = factory.createClearFrameSlot(iteratorVar.getFrameSlot());
        wrappedWhile = factory.createTryFinally(wrappedWhile, resetIterator);
        return iteratorInit.andThen(wrappedWhile);
    }

    private ParseResult.Expr awaitAsyncIteratorNext(ParseResult.Expr iterator) {
        currentFunction().addAwait();
        ParseResult.Expr asyncContextNode = environment.findTempVar(currentFunction().getAsyncContextSlot()).emitRead();
        return factory.createAsyncIteratorNext(iterator, asyncContextNode);
    }

    private ParseResult.Void wrapAsyncIteratorClose(ParseResult.Void loop, ParseResult.Expr iterator) {
        currentFunction().addAwait();
        ParseResult.Expr asyncContextNode = environment.findTempVar(currentFunction().getAsyncContextSlot()).emitRead();
        return factory.createAsyncIteratorCloseWrapper(context, loop, iterator, asyncContextNode);
    }

    private ParseResult.Expr desugarForHeadAssignment(ForNode forNode, ParseResult.Expr next) {
        boolean lexicalBindingInit = forNode.hasPerIterationScope();
        if (forNode.getInit() instanceof IdentNode && lexicalBindingInit) {
            return tagExpression(findScopeVarCheckTDZ(((IdentNode) forNode.getInit()).getNameTS(), lexicalBindingInit).emitWrite(next), forNode);
        } else {
            // transform destructuring assignment
            return tagExpression(transformAssignment(forNode.getInit(), forNode.getInit(), next, lexicalBindingInit), forNode);
        }
    }

    private ParseResult.Void desugarForAwaitOf(ForNode forNode, ParseResult.Expr modify, JumpTargetCloseable<ContinueTarget> jumpTarget) {
        assert forNode.isForAwaitOf();
        return desugarForInOrOfBody(forNode, factory.createGetAsyncIterator(modify), jumpTarget);
    }

    private boolean needsPerIterationScope(ForNode forNode) {
        // for loop init block may contain closures, too; that's why we check the surrounding block.
        if (forNode.hasPerIterationScope()) {
            if (allowScopeOptimization()) {
                Scope forScope = lc.getCurrentScope();
                // assert forScope.hasDeclarations(); // implied by per-iteration scope flag.
                if (!forScope.hasDeclarations()) {
                    return false;
                }
                if (forScope.hasClosures() || forScope.hasNestedEval()) {
                    return true;
                }
            } else {
                FunctionNode function = lc.getCurrentFunction();
                if (function.hasClosures() && hasClosures(lc.getCurrentBlock())) {
                    return true;
                } else if (function.hasEval()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasClosures(com.oracle.js.parser.ir.Node node) {
        class HasClosuresVisitor extends NodeVisitor<LexicalContext> {
            boolean hasClosures;

            HasClosuresVisitor(LexicalContext lc) {
                super(lc);
            }

            @Override
            public boolean enterFunctionNode(FunctionNode functionNode) {
                hasClosures = true;
                return false; // do not descend into functions
            }
        }
        HasClosuresVisitor visitor = new HasClosuresVisitor(new LexicalContext());
        node.accept(visitor);
        return visitor.hasClosures;
    }

    @Override
    public ParseResult.Expr enterLabelNode(com.oracle.js.parser.ir.LabelNode labelNode) {
        try (JumpTargetCloseable<BreakTarget> breakTarget = currentFunction().pushBreakTarget(labelNode.getLabelName())) {
            ParseResult.Expr body = transform(labelNode.getBody());
            return breakTarget.wrapLabelBreakTargetNode(body);
        }
    }

    @Override
    public ParseResult.Expr enterBreakNode(com.oracle.js.parser.ir.BreakNode breakNode) {
        return tagStatement(factory.createBreak(currentFunction().findBreakTargetCloseable(breakNode.getLabelName())), breakNode).asUndefinedExpr();
    }

    @Override
    public ParseResult.Expr enterContinueNode(com.oracle.js.parser.ir.ContinueNode continueNode) {
        return tagStatement(factory.createContinue(currentFunction().findContinueTargetCloseable(continueNode.getLabelName())), continueNode).asUndefinedExpr();
    }

    @Override
    public ParseResult.Expr enterIfNode(com.oracle.js.parser.ir.IfNode ifNode) {
        ParseResult.Expr test = transform(ifNode.getTest());
        ParseResult.Expr pass = transform(ifNode.getPass());
        ParseResult.Expr fail = transform(ifNode.getFail());
        ParseResult.Expr expr = factory.createIf(test, pass, fail);
        if (ifNode.isTerminal() || (ifNode.getFail() == null && ifNode.getPass().isTerminal())) {
            // Always use IfThen[Else] instead of Conditional if all branches are terminal
            expr = expr.asUndefinedExpr();
        }
        return tagStatement(expr, ifNode);
    }

    @Override
    public ParseResult.Expr enterTernaryNode(TernaryNode ternaryNode) {
        ParseResult.Expr test = transform(ternaryNode.getTest());
        ParseResult.Expr pass = transform(ternaryNode.getTrueExpression());
        ParseResult.Expr fail = transform(ternaryNode.getFalseExpression());
        return tagExpression(factory.createIf(test, pass, fail), ternaryNode);
    }

    @Override
    public ParseResult.Expr enterUnaryNode(UnaryNode unaryNode) {
        switch (unaryNode.tokenType()) {
            case ADD:
            case BIT_NOT:
            case NOT:
            case SUB:
            case VOID:
                return enterUnaryDefaultNode(unaryNode);
            case TYPEOF:
                return enterTypeofNode(unaryNode);
            case INCPREFIX:
            case INCPOSTFIX:
            case DECPREFIX:
            case DECPOSTFIX:
                return enterUnaryIncDecNode(unaryNode);
            case NEW:
                return enterNewNode(unaryNode);
            case DELETE:
                return enterDelete(unaryNode);
            case SPREAD_ARGUMENT:
            case SPREAD_ARRAY: {
                ParseResult.Expr argument = transform(unaryNode.getExpression());
                ParseResult.Expr getIterator = factory.createGetIterator(argument);
                return tagExpression(factory.createSpread(getIterator), unaryNode);
            }
            case YIELD:
            case YIELD_STAR:
                return tagExpression(createYieldNode(unaryNode), unaryNode);
            case AWAIT:
                return tagExpression(translateAwaitNode(unaryNode), unaryNode);
            case NAMEDEVALUATION:
                return enterNamedEvaluation(unaryNode);
            default:
                throw new UnsupportedOperationException(unaryNode.tokenType().toString());
        }
    }

    private ParseResult.Expr translateAwaitNode(UnaryNode unaryNode) {
        ParseResult.Expr expression = transform(unaryNode.getExpression());
        return createAwaitNode(expression);
    }

    private ParseResult.Expr createAwaitNode(ParseResult.Expr expression) {
        FunctionEnvironment currentFunction = currentFunction();
        currentFunction.addAwait();
        var asyncContextNode = environment.findTempVar(currentFunction.getAsyncContextSlot()).emitRead();
        return factory.createAwait(expression, asyncContextNode);
    }

    private ParseResult.Expr createYieldNode(UnaryNode unaryNode) {
        FunctionEnvironment currentFunction = currentFunction();
        assert currentFunction.isGeneratorFunction();
        if (lc.getCurrentFunction().isModule()) {
            return factory.createModuleYield(environment.getCurrentBlockScopeSlot(), currentFunction.getAsyncContextSlot());
        }

        boolean asyncGeneratorYield = currentFunction.isAsyncFunction();
        boolean yieldStar = unaryNode.tokenType() == TokenType.YIELD_STAR;

        ParseResult.Expr expression = transform(unaryNode.getExpression());
        // The resume path can complete with a return even without an explicit return statement.
        currentFunction.addReturn();
        if (asyncGeneratorYield) {
            currentFunction.addAwait();
            var asyncContextNode = environment.findTempVar(currentFunction.getAsyncContextSlot()).emitRead();
            if (yieldStar) {
                return factory.createAsyncGeneratorYieldStar(context, expression, asyncContextNode);
            } else {
                return factory.createAsyncGeneratorYield(expression, asyncContextNode);
            }
        } else {
            currentFunction.addYield();
            var generatorObject = environment.findTempVar(currentFunction.getYieldResultSlot()).emitRead();
            return yieldStar
                            ? factory.createYieldStar(expression, generatorObject)
                            : factory.createYield(expression, generatorObject);
        }
    }

    private ParseResult.Expr enterUnaryDefaultNode(UnaryNode unaryNode) {
        assert unaryNode.tokenType() != TokenType.TYPEOF;
        ParseResult.Expr operand = isTruncating(unaryNode) ? transformTruncatable(unaryNode.getExpression()) : transform(unaryNode.getExpression());
        return tagExpression(factory.createUnary(tokenTypeToUnaryOperation(unaryNode.tokenType()), operand), unaryNode);
    }

    private static boolean isTruncating(UnaryNode unaryNode) {
        return unaryNode.isTokenType(TokenType.BIT_NOT);
    }

    private ParseResult.Expr enterTypeofNode(UnaryNode unaryNode) {
        assert unaryNode.tokenType() == TokenType.TYPEOF;
        return tagExpression(factory.createUnary(tokenTypeToUnaryOperation(unaryNode.tokenType()), createTypeofOperand(unaryNode)), unaryNode);
    }

    private ParseResult.Expr createTypeofOperand(UnaryNode unaryNode) {
        assert unaryNode.tokenType() == TokenType.TYPEOF;
        ParseResult.Expr operand = null;
        if (unaryNode.getExpression() instanceof IdentNode) {
            IdentNode identNode = (IdentNode) unaryNode.getExpression();
            String identNodeName = identNode.getName();
            TruffleString identNodeNameTS = identNode.getNameTS();
            if (context.isOptionNashornCompatibilityMode() && (identNodeName.equals(LINE__) || identNodeName.equals(FILE__) || identNodeName.equals(DIR__))) {
                operand = factory.createReadGlobalProperty(context, identNodeNameTS, true);
            } else if (!identNode.isThis() && !identNode.isMetaProperty()) {
                // typeof globalVar must not throw ReferenceError if globalVar does not exist
                operand = findScopeVarCheckTDZ(identNodeNameTS, false).withRequired(false).emitRead();
            }
        }
        if (operand == null) {
            operand = transform(unaryNode.getExpression());
        } else {
            operand = tagExpression(operand, unaryNode.getExpression());
        }
        return operand;
    }

    private ParseResult.Expr enterUnaryIncDecNode(UnaryNode unaryNode) {
        if (JSConfig.LocalVarIncDecNode && unaryNode.getExpression() instanceof IdentNode) {
            IdentNode identNode = (IdentNode) unaryNode.getExpression();
            assert !identNode.isPropertyName() && !identNode.isThis() && !identNode.isMetaProperty() && !identNode.isSuper();
            VarRef varRef = findScopeVarCheckTDZ(identNode.getNameTS(), false);
            if (varRef instanceof FrameSlotVarRef) {
                FrameSlotVarRef frameVarRef = (FrameSlotVarRef) varRef;
                JSFrameSlot frameSlot = frameVarRef.getFrameSlot();
                if (JSFrameUtil.isConst(frameSlot)) {
                    // we know this is going to throw. do the read and numeric conversion before
                    // throwing TypeError.
                    return tagExpression(checkMutableBinding(factory.createToNumericOperand(frameVarRef.emitRead()), frameSlot.getIdentifier()), unaryNode);
                }
                return tagExpression(factory.createLocalVarInc(tokenTypeToUnaryOperation(unaryNode.tokenType()), frameSlot, frameVarRef.hasTDZCheck(),
                                frameVarRef.emitLoadScopeFrame()), unaryNode);
            }
        }

        BinaryOperation operation = unaryNode.tokenType() == TokenType.INCPREFIX || unaryNode.tokenType() == TokenType.INCPOSTFIX ? BinaryOperation.INCREMENT : BinaryOperation.DECREMENT;
        boolean isPostfix = unaryNode.tokenType() == TokenType.INCPOSTFIX || unaryNode.tokenType() == TokenType.DECPOSTFIX;
        return tagExpression(transformCompoundAssignment(unaryNode, unaryNode.getExpression(), null, operation, isPostfix, true), unaryNode);
    }

    private static UnaryOperation tokenTypeToUnaryOperation(TokenType tokenType) {
        switch (tokenType) {
            case ADD:
                return UnaryOperation.PLUS;
            case BIT_NOT:
                return UnaryOperation.BITWISE_COMPLEMENT;
            case NOT:
                return UnaryOperation.NOT;
            case SUB:
                return UnaryOperation.MINUS;
            case TYPEOF:
                return UnaryOperation.TYPE_OF;
            case VOID:
                return UnaryOperation.VOID;
            case DECPREFIX:
                return UnaryOperation.PREFIX_LOCAL_DECREMENT;
            case DECPOSTFIX:
                return UnaryOperation.POSTFIX_LOCAL_DECREMENT;
            case INCPREFIX:
                return UnaryOperation.PREFIX_LOCAL_INCREMENT;
            case INCPOSTFIX:
                return UnaryOperation.POSTFIX_LOCAL_INCREMENT;
            case NEW:
            case DELETE:
            default:
                throw new UnsupportedOperationException(tokenType.toString());
        }
    }

    private ParseResult.Expr enterNamedEvaluation(UnaryNode unaryNode) {
        Expression expression = unaryNode.getExpression();
        ParseResult.Expr name = factory.createAccessArgument(1);
        if (expression instanceof ClassNode classNode) {
            return transformClassWithInferredName(classNode, name);
        }
        return factory.createNamedEvaluation(transform(expression), name);
    }

    private ParseResult.Expr enterDelete(UnaryNode unaryNode) {
        Expression rhs = unaryNode.getExpression();
        if (rhs instanceof AccessNode || rhs instanceof IndexNode) {
            return enterDeleteProperty(unaryNode);
        } else {
            return enterDeleteIdent(unaryNode);
        }
    }

    private ParseResult.Expr enterDeleteIdent(UnaryNode unaryNode) {
        Expression rhs = unaryNode.getExpression();
        ParseResult.Expr result;
        if (rhs instanceof IdentNode) {
            // attempt to delete a binding
            TruffleString varName = ((IdentNode) rhs).getNameTS();
            VarRef varRef = findScopeVar(varName, varName.equals(Strings.THIS));
            result = varRef.emitDelete();
        } else {
            // deleting a non-reference, always returns true
            if (rhs instanceof LiteralNode.PrimitiveLiteralNode<?>) {
                result = factory.createConstantBoolean(true);
            } else {
                result = factory.createDual(transform(rhs), factory.createConstantBoolean(true));
            }
        }
        return tagExpression(result, unaryNode);
    }

    private ParseResult.Expr enterDeleteProperty(UnaryNode deleteNode) {
        BaseNode baseNode = (BaseNode) deleteNode.getExpression();

        ParseResult.Expr key;
        if (baseNode instanceof AccessNode) {
            AccessNode accessNode = (AccessNode) baseNode;
            assert !accessNode.isPrivate();
            key = factory.createConstantString(accessNode.getPropertyTS());
        } else {
            assert baseNode instanceof IndexNode;
            IndexNode indexNode = (IndexNode) baseNode;
            key = transform(indexNode.getIndex());
        }

        if (baseNode.isSuper()) {
            // Evaluate GetThisBinding before the computed property expression. If both complete,
            // throw a ReferenceError for the super reference without applying ToPropertyKey.
            ParseResult.Expr receiver = checkThisBindingInitialized(environment.findThisVar().emitRead());
            ParseResult.Expr throwReferenceError = factory.createThrowError(JSErrorType.ReferenceError, UNSUPPORTED_REFERENCE_TO_SUPER);
            ParseResult.Expr deleteSuper = baseNode instanceof IndexNode
                            ? receiver.andThen(key).andThen(throwReferenceError)
                            : receiver.andThen(throwReferenceError);
            return tagExpression(deleteSuper, deleteNode);
        }
        if (isOptionalChainSpine(baseNode)) {
            return tagExpression(emitOptionalChainRoot(lowerOptionalDelete(baseNode), Boolean.TRUE), deleteNode);
        }

        ParseResult.Expr target = transform(baseNode.getBase());
        return tagExpression(factory.createDeleteProperty(target, key, environment.isStrictMode()), deleteNode);
    }

    private ParseResult.Expr[] transformArgs(List<Expression> argList) {
        int len = argList.size();
        if (len > context.getFunctionArgumentsLimit()) {
            throw Errors.createSyntaxError("function has too many parameters");
        }
        ParseResult.Expr[] args = javaScriptNodeArray(len);
        for (int i = 0; i < len; i++) {
            args[i] = transform(argList.get(i));
        }
        return args;
    }

    private ParseResult.Expr enterNewNode(UnaryNode unaryNode) {
        CallNode callNode = (CallNode) unaryNode.getExpression();
        ParseResult.Expr function = transform(callNode.getFunction());
        ParseResult.Expr[] args = transformArgs(callNode.getArgs());
        SourceSection functionSource = createSourceSection(callNode.getFunction());
        int functionSourceIndex = functionSource.isAvailable() ? functionSource.getCharIndex() : -1;
        int functionSourceLength = functionSource.isAvailable() ? functionSource.getCharLength() : 0;
        ParseResult.Expr call;
        if (context.isOptionNashornCompatibilityMode()) {
            call = factory.createNewNashorn(function, args, functionSourceIndex, functionSourceLength);
        } else {
            call = factory.createNew(function, args, functionSourceIndex, functionSourceLength);
        }
        return tagCallExpression(call, unaryNode);
    }

    @Override
    public ParseResult.Expr enterCallNode(CallNode callNode) {
        if (isOptionalChainSpine(callNode)) {
            return tagCallExpression(emitOptionalChainRoot(lowerOptionalCall(callNode), Undefined.instance), callNode);
        }
        AccessNode methodAccess = callNode.getFunction() instanceof AccessNode accessNode && !accessNode.isPrivate() && !accessNode.isSuper() && !accessNode.isOptionalChain() ? accessNode : null;
        boolean directSuper = callNode.getFunction() instanceof IdentNode identNode && identNode.isDirectSuper();
        boolean specialValueCall = callNode.isEval() || directSuper || callNode.isImport();
        ParseResult.Reference directSuperReference = directSuper ? createDirectSuperReference() : null;
        ParseResult.Reference reference;
        if (methodAccess != null) {
            ParseResult.Expr receiver = transform(methodAccess.getBase());
            reference = createPropertyReference(methodAccess, receiver);
        } else {
            reference = (!specialValueCall || callNode.isEval()) ? lowerReference(callNode.getFunction()) : null;
        }
        ParseResult.Expr function = methodAccess == null && reference == null && !directSuper && !callNode.isImport() ? transformCallTarget(callNode.getFunction()) : null;
        ParseResult.Expr[] args = transformArgs(callNode.getArgs());
        SourceSection functionSource = createSourceSection(callNode.getFunction());
        int functionSourceIndex = functionSource.isAvailable() ? functionSource.getCharIndex() : -1;
        int functionSourceLength = functionSource.isAvailable() ? functionSource.getCharLength() : 0;
        ParseResult.Expr call;
        if (callNode.isEval() && args.length >= 1) {
            call = createCallEvalNode(function, reference, args);
        } else if (callNode.isApplyArguments() && currentFunction().isDirectArgumentsAccess()) {
            assert reference != null && args.length == 2;
            call = createCallApplyArgumentsNode(reference, args[0], args[1], functionSourceIndex, functionSourceLength);
        } else if (directSuper) {
            call = createCallDirectSuper(directSuperReference, args, callNode.isDefaultDerivedConstructorSuperCall());
        } else if (callNode.isImport()) {
            call = createImportCallNode(args, getImportPhase(callNode));
        } else if (reference != null) {
            call = emitReferenceCall(reference, args, functionSourceIndex, functionSourceLength);
        } else {
            call = factory.createFunctionCall(function, args, functionSourceIndex, functionSourceLength);
        }
        call = tagCallExpression(call, callNode);
        return call;
    }

    private ParseResult.Expr transformCallTarget(Expression expression) {
        if (isIdentifierReference(expression)) {
            IdentNode identNode = (IdentNode) expression;
            VarRef varRef = findScopeVarCheckTDZ(identNode.getNameTS(), false);
            return tagExpression(varRef.emitReadForCall(), identNode);
        }
        return transform(expression);
    }

    private static boolean isIdentifierReference(Expression expression) {
        return expression instanceof IdentNode identNode && !identNode.isThis() && !identNode.isSuper() && !identNode.isMetaProperty() &&
                        !identNode.isPrivateInCheck();
    }

    private ParseResult.Reference lowerReference(Expression expression) {
        if (isOptionalChainSpine(expression)) {
            OptionalChainResult chain = lowerOptionalChain(expression);
            return chain.reference() == null ? null : chain.reference().asRootedOptional(Undefined.instance);
        }
        if (expression instanceof AccessNode accessNode) {
            if (accessNode.isSuper()) {
                ParseResult.Expr receiver = checkThisBindingInitialized(environment.findThisVar().emitRead());
                ParseResult.Expr superBase = factory.createGetPrototype(environment.findSuperVar().emitRead());
                return new ParseResult.Reference(receiver,
                                newReceiver -> tagExpression(factory.createReadPropertyWithReceiver(superBase, accessNode.getPropertyTS(), false, newReceiver), accessNode));
            }
            ParseResult.Expr receiver = transform(accessNode.getBase());
            if (accessNode.isPrivate()) {
                VarRef privateNameVar = environment.findLocalVar(accessNode.getPrivateNameTS());
                ParseResult.Expr privateName = privateNameVar.emitRead();
                JSFrameSlot frameSlot = privateNameVar.getFrameSlot();
                ParseResult.Expr privateBrand = JSFrameUtil.needsPrivateBrandCheck(frameSlot) ? getPrivateBrandNode(frameSlot, privateNameVar) : null;
                return new ParseResult.Reference(receiver,
                                newReceiver -> tagExpression(createPrivateFieldGet(newReceiver, privateName, privateBrand, accessNode.getPrivateNameTS()), accessNode));
            }
            return createPropertyReference(accessNode, receiver);
        } else if (expression instanceof IndexNode indexNode) {
            ParseResult.Expr index = transform(indexNode.getIndex());
            if (indexNode.isSuper()) {
                // For super[key], evaluate and save the computed key before GetSuperBase.
                ParseResult.Expr receiver = checkThisBindingInitialized(environment.findThisVar().emitRead());
                VarRef indexTemp = environment.createTempVar();
                ParseResult.Expr superBase = indexTemp.emitWrite(index).andThen(factory.createGetPrototype(environment.findSuperVar().emitRead()));
                return new ParseResult.Reference(receiver,
                                newReceiver -> tagExpression(factory.createReadElementWithReceiver(superBase, indexTemp.emitRead(), newReceiver), indexNode));
            }
            ParseResult.Expr receiver = transform(indexNode.getBase()).stripTags();
            return new ParseResult.Reference(receiver, newReceiver -> tagExpression(factory.createReadElementNode(context, newReceiver, index), indexNode));
        } else if (expression instanceof IdentNode identNode) {
            return findScopeVarCheckTDZ(identNode.getNameTS(), false).emitReference();
        }
        return null;
    }

    private ParseResult.Reference createPropertyReference(AccessNode accessNode, ParseResult.Expr receiver) {
        return new ParseResult.Reference(receiver,
                        newReceiver -> tagExpression(createReadProperty(accessNode, newReceiver), accessNode),
                        newReceiver -> tagExpression(factory.createReadPropertyForCall(newReceiver, accessNode.getPropertyTS()), accessNode),
                        accessNode.getPropertyTS());
    }

    private ParseResult.Expr emitReferenceCall(ParseResult.Reference reference, ParseResult.Expr[] arguments, int functionSourceIndex,
                    int functionSourceLength) {
        if (!reference.rootedOptional()) {
            if (ScopedValue.USE_SCOPED_STACK_VALUES) {
                ScopedReference stackReference = createScopedCallReference(reference, "(receiver)");
                return (b) -> {
                    b.beginBlock();
                    emitReceiverFirstInvoke(stackReference, arguments, functionSourceIndex, functionSourceLength, b);
                    b.endBlock();
                };
            }
            ScopedReference scopedReference = createScopedCallReference(reference, "(receiver)");
            return (b) -> emitReferenceCall(scopedReference, arguments, functionSourceIndex, functionSourceLength, b, null, false);
        }
        return (b) -> {
            b.beginBlock();
            ScopedValue receiver = ScopedValue.create("(receiver)");
            ScopedValue function = ScopedValue.create("(function value)");
            receiver.bind(b, factory.createConstantUndefined());
            function.bind(b, b1 -> b1.emitLoadConstant(reference.shortCircuitResult()));
            BytecodeLabel callLabel = b.createLabel();
            receiver.emitStore(reference.receiver(), callLabel).acceptVoid(b);
            function.emitStore(reference.readForCallWithReceiver(receiver)).acceptVoid(b);
            b.emitLabel(callLabel);
            factory.createFunctionInvoke(function, receiver, arguments, reference.callPropertyKey(), functionSourceIndex, functionSourceLength).accept(b);
            b.endBlock();
        };
    }

    private void emitReferenceCall(ScopedReference reference, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength,
                    JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel, boolean optionalCall) {
        b.beginBlock();
        if (shortCircuitLabel == null) {
            reference.bind(b);
        } else {
            reference.bind(b, shortCircuitLabel);
        }
        if (optionalCall) {
            ScopedValue functionValue = ScopedValue.create("(function value)");
            functionValue.bind(b, reference.read());
            emitShortCircuitIfNullish(functionValue, b, shortCircuitLabel);
            factory.createFunctionInvoke(functionValue, reference.receiver(), arguments, functionSourceIndex, functionSourceLength).accept(b);
        } else {
            factory.createFunctionInvoke(reference.read(), reference.receiver(), arguments, reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength).accept(b);
        }
        b.endBlock();
    }

    /*
     * A stack receiver can be the first operand of the invoke operation. This lets the property
     * read duplicate the receiver while the invoke consumes the original directly, avoiding a
     * LoadStackValue/StoreStackValue pair.
     */
    private void emitReceiverFirstInvoke(ScopedReference reference, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength,
                    JSBytecodeRootNodeGen.Builder b) {
        boolean hasSpreadArgument = BytecodeFactory.hasSpreadArgument(arguments);
        if (hasSpreadArgument) {
            b.beginInvokeVarargsMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
        } else {
            switch (arguments.length) {
                case 0 -> b.beginInvokeNullaryMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
                case 1 -> b.beginInvokeUnaryMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
                case 2 -> b.beginInvokeBinaryMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
                case 3 -> b.beginInvokeTernaryMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
                case 4 -> b.beginInvokeQuaternaryMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
                default -> b.beginInvokeVariadicMethodReceiverFirst(reference.reference().callPropertyKey(), functionSourceIndex, functionSourceLength);
            }
        }
        reference.bind(b);
        reference.read().accept(b);
        factory.createFunctionArguments(arguments).accept(b);
        if (hasSpreadArgument) {
            b.endInvokeVarargsMethodReceiverFirst();
        } else {
            switch (arguments.length) {
                case 0 -> b.endInvokeNullaryMethodReceiverFirst();
                case 1 -> b.endInvokeUnaryMethodReceiverFirst();
                case 2 -> b.endInvokeBinaryMethodReceiverFirst();
                case 3 -> b.endInvokeTernaryMethodReceiverFirst();
                case 4 -> b.endInvokeQuaternaryMethodReceiverFirst();
                default -> b.endInvokeVariadicMethodReceiverFirst();
            }
        }
    }

    private void emitValueCall(ParseResult.Expr function, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength,
                    JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel, boolean optionalCall) {
        b.beginBlock();
        ScopedValue functionValue = ScopedValue.create("(function value)");
        functionValue.bind(b, function, shortCircuitLabel);
        if (optionalCall) {
            emitShortCircuitIfNullish(functionValue, b, shortCircuitLabel);
        }
        factory.createFunctionCall(functionValue, arguments, functionSourceIndex, functionSourceLength).accept(b);
        b.endBlock();
    }

    private ParseResult.Expr emitReferenceRead(ParseResult.Reference reference, boolean cacheReceiver) {
        if (!cacheReceiver) {
            return reference.read();
        }
        ScopedReference scopedReference = createScopedReference(reference, "(receiver)");
        return (b) -> {
            b.beginBlock();
            scopedReference.bind(b);
            scopedReference.read().accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Reference createDirectSuperReference() {
        ParseResult.Expr activeFunction = factory.createAccessCallee(currentFunction().getThisFunctionLevel());
        ParseResult.Expr superConstructor = factory.createGetPrototype(activeFunction);
        ParseResult.Expr target = environment.findThisVar().emitRead();
        return new ParseResult.Reference(target, ignored -> superConstructor);
    }

    private ParseResult.Expr[] insertNewTargetArg(ParseResult.Expr[] args) {
        ParseResult.Expr[] result = new ParseResult.Expr[args.length + 1];
        result[0] = environment.findNewTargetVar().emitRead();
        System.arraycopy(args, 0, result, 1, args.length);
        return result;
    }

    /**
     * Initialize derived constructor this value.
     */
    private ParseResult.Expr initializeThis(ParseResult.Expr thisValueNode) {
        VarRef thisVar = environment.findThisVar();
        // (GR-2061) we don't have to do this check if super() can be called only once, provably
        // (incl. possible super calls in nested arrow functions)
        // => return factory.emitWrite (thisVarNode, thisValueNode, context);
        VarRef tempVar = environment.createTempVar();
        ParseResult.Expr uninitialized = factory.createBinary(BinaryOperation.IDENTICAL, thisVar.emitRead(), factory.createConstantUndefined());
        return factory.createIf(factory.createDual(tempVar.emitWrite(thisValueNode), uninitialized),
                        initializeInstanceElements(thisVar.emitWrite(tempVar.emitRead())),
                        factory.createThrowError(JSErrorType.ReferenceError, SUPER_CALLED_TWICE));
    }

    private ParseResult.Expr initializeInstanceElements(ParseResult.Expr thisValueNode) {
        ClassNode classNode = lc.getCurrentClass();
        if (!classNode.needsInitializeInstanceElements()) {
            return thisValueNode;
        }

        ParseResult.Expr constructor = factory.createAccessCallee(currentFunction().getThisFunctionLevel());
        return factory.createInitializeInstanceElements(thisValueNode, constructor);
    }

    private ParseResult.Expr createCallEvalNode(ParseResult.Expr function, ParseResult.Expr[] args) {
        return createCallEvalNode(function, null, args);
    }

    private ParseResult.Expr createCallEvalNode(ParseResult.Expr function, ParseResult.Reference reference, ParseResult.Expr[] args) {
        assert (currentFunction().isGlobal() || currentFunction().isStrictMode() || currentFunction().isDirectEval()) || currentFunction().isDynamicallyScoped();
        currentFunction().prepareForDirectEval();
        Object currEnv = new DirectEvalContext(lc.getCurrentScope(), environment, lc.getCurrentClass(), activeScriptOrModule);
        JSFrameSlot blockScopeSlot = environment.getCurrentBlockScopeSlot();
        ParseResult.Expr thisNode = createThisNodeUnchecked();
        if (reference == null) {
            return factory.createDirectEvalCall(currEnv, blockScopeSlot, function, factory.createConstantUndefined(), thisNode, args);
        }
        ScopedReference scopedReference = createScopedReference(reference, "(receiver)");
        return b -> {
            b.beginBlock();
            scopedReference.bind(b);
            factory.createDirectEvalCall(currEnv, blockScopeSlot, scopedReference.read(), scopedReference.receiver(), thisNode, args).accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Expr createCallApplyArgumentsNode(ParseResult.Reference reference, ParseResult.Expr thisArgument, ParseResult.Expr argumentsExpression,
                    int functionSourceIndex, int functionSourceLength) {
        VarRef argumentsVar = environment.findLocalVar(Strings.ARGUMENTS);
        JSFrameSlot argumentsSlot = argumentsVar.getFrameSlot();
        boolean unmappedArguments = currentFunction().isStrictMode() || !currentFunction().hasSimpleParameterList();
        int leadingArgumentCount = currentFunction().getLeadingArgumentCount();
        int parameterCount = lc.getCurrentFunction().getNumOfParams();
        JSFrameSlot callArgumentsSlot = currentFunction().declareInternalSlot(APPLY_CALL_ARGUMENTS);
        ScopedReference scopedReference = createScopedReference(reference, "(apply target)");
        return b -> {
            b.beginBlock();
            scopedReference.bind(b);
            factory.createCallApplyArguments(scopedReference.read(), scopedReference.receiver(), thisArgument, argumentsExpression, argumentsSlot, callArgumentsSlot, unmappedArguments,
                            leadingArgumentCount, parameterCount, functionSourceIndex, functionSourceLength).accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Expr createCallDirectSuper(ParseResult.Reference reference, ParseResult.Expr[] args, boolean inDefaultDerivedConstructor) {
        ParseResult.Expr target = reference.receiver();
        ParseResult.Expr function = reference.read();
        if (inDefaultDerivedConstructor) {
            VarRef thisVar = environment.findThisVar();
            return initializeInstanceElements(thisVar.emitWrite(factory.createDefaultDerivedConstructorSuperCall(function, target)));
        } else {
            return initializeThis(factory.createFunctionCallWithNewTarget(function, target, insertNewTargetArg(args)));
        }
    }

    private static ImportPhase getImportPhase(CallNode callNode) {
        return callNode.isImportSource() ? ImportPhase.Source : callNode.isImportDefer() ? ImportPhase.Defer : ImportPhase.Evaluation;
    }

    private ParseResult.Expr createImportCallNode(ParseResult.Expr[] args, ImportPhase phase) {
        if (args.length == 2 && context.getLanguageOptions().importAttributes()) {
            return factory.createImportCall(phase, args[0], args[1], activeScriptOrModule);
        }
        assert args.length == 1 : args.length;
        return factory.createImportCall(phase, args[0], null, activeScriptOrModule);
    }

    @Override
    public ParseResult.Expr enterBinaryNode(BinaryNode binaryNode) {
        switch (binaryNode.tokenType()) {
            case ASSIGN:
            case ASSIGN_INIT:
                return enterBinaryAssignNode(binaryNode);
            case ASSIGN_ADD:
            case ASSIGN_BIT_AND:
            case ASSIGN_BIT_OR:
            case ASSIGN_BIT_XOR:
            case ASSIGN_DIV:
            case ASSIGN_MOD:
            case ASSIGN_MUL:
            case ASSIGN_EXP:
            case ASSIGN_SAR:
            case ASSIGN_SHL:
            case ASSIGN_SHR:
            case ASSIGN_SUB:
            case ASSIGN_AND:
            case ASSIGN_OR:
            case ASSIGN_NULLCOAL:
                return enterBinaryTransformNode(binaryNode);
            case ADD:
            case SUB:
            case MUL:
            case EXP:
            case DIV:
            case MOD:
            case EQ:
            case EQ_STRICT:
            case GE:
            case GT:
            case LE:
            case LT:
            case NE:
            case NE_STRICT:
            case BIT_AND:
            case BIT_OR:
            case BIT_XOR:
            case SAR:
            case SHL:
            case SHR:
            case AND:
            case OR:
            case NULLISHCOALESC:
            case INSTANCEOF:
            case IN:
            case COMMARIGHT:
                return enterBinaryExpressionNode(binaryNode);
            case COMMALEFT:
            case ARROW:
            default:
                throw new UnsupportedOperationException(binaryNode.tokenType().toString());
        }
    }

    private ParseResult.Expr enterBinaryExpressionNode(BinaryNode binaryNode) {
        Expression lhsExpr = binaryNode.getLhs();
        Expression rhsExpr = binaryNode.getRhs();
        ParseResult.Expr result;
        boolean isEqual = binaryNode.isTokenType(TokenType.EQ) || binaryNode.isTokenType(TokenType.EQ_STRICT);
        if (isEqual && (lhsExpr instanceof UnaryNode lhsUnary && lhsExpr.isTokenType(TokenType.TYPEOF) && rhsExpr instanceof LiteralNode<?> rhsLit && rhsLit.isString())) {
            result = factory.createTypeofEquals(createTypeofOperand(lhsUnary), (TruffleString) rhsLit.getValue());
        } else if (isEqual && (rhsExpr instanceof UnaryNode rhsUnary && rhsUnary.isTokenType(TokenType.TYPEOF) && lhsExpr instanceof LiteralNode<?> lhsLit && lhsLit.isString())) {
            result = factory.createTypeofEquals(createTypeofOperand(rhsUnary), (TruffleString) lhsLit.getValue());
        } else {
            boolean truncateOperands = isTruncating(binaryNode);
            ParseResult.Expr lhs = truncateOperands ? transformTruncatable(lhsExpr) : transform(lhsExpr);
            ParseResult.Expr rhs = truncateOperands ? transformTruncatable(rhsExpr) : transform(rhsExpr);
            if (lhsExpr instanceof IdentNode && ((IdentNode) lhsExpr).isPrivateInCheck()) {
                result = factory.createPrivateFieldIn(lhs, rhs);
            } else {
                result = factory.createBinary(tokenTypeToBinaryOperation(binaryNode.tokenType()), lhs, rhs);
            }
        }
        return tagExpression(result, binaryNode);
    }

    private static boolean isTruncating(BinaryNode binaryNode) {
        return switch (binaryNode.tokenType()) {
            case BIT_AND, BIT_OR, BIT_XOR, SHL, SAR, SHR -> true;
            default -> false;
        };
    }

    private ParseResult.Expr transformTruncatable(Expression expression) {
        if (expression instanceof BinaryNode binaryNode && (binaryNode.isTokenType(TokenType.ADD) || binaryNode.isTokenType(TokenType.SUB))) {
            BinaryOperation operation = tokenTypeToBinaryOperation(binaryNode.tokenType());
            ParseResult.Expr left = transform(binaryNode.getLhs());
            ParseResult.Expr right = transform(binaryNode.getRhs());
            return tagExpression(factory.createTruncatedBinary(operation, left, right), binaryNode);
        }
        return transform(expression);
    }

    private ParseResult.Expr enterBinaryTransformNode(BinaryNode binaryNode) {
        ParseResult.Expr assignedValue = transform(binaryNode.getAssignmentSource());
        return tagExpression(transformCompoundAssignment(binaryNode, binaryNode.getAssignmentDest(), assignedValue, tokenTypeToBinaryOperation(binaryNode.tokenType()), false, false), binaryNode);
    }

    private ParseResult.Expr enterBinaryAssignNode(BinaryNode binaryNode) {
        Expression assignmentDest = binaryNode.getAssignmentDest();
        ParseResult.Expr assignedValue = transform(binaryNode.getAssignmentSource());
        ParseResult.Expr assignment = transformAssignment(binaryNode, assignmentDest, assignedValue, binaryNode.isTokenType(TokenType.ASSIGN_INIT));
        assert assignedValue != null && (assignedValue.hasTag(StandardTags.ExpressionTag.class) || !assignedValue.isInstrumentable()) : "ExpressionTag expected but not found for: " + assignedValue;
        return tagExpression(assignment, binaryNode);
    }

    private static BinaryOperation tokenTypeToBinaryOperation(TokenType tokenType) {
        switch (tokenType) {
            case ASSIGN_ADD:
            case ADD:
                return BinaryOperation.ADD;
            case ASSIGN_SUB:
            case SUB:
                return BinaryOperation.SUBTRACT;
            case ASSIGN_MUL:
            case MUL:
                return BinaryOperation.MULTIPLY;
            case ASSIGN_EXP:
            case EXP:
                return BinaryOperation.EXPONENTIATE;
            case ASSIGN_DIV:
            case DIV:
                return BinaryOperation.DIVIDE;
            case ASSIGN_MOD:
            case MOD:
                return BinaryOperation.MODULO;
            case ASSIGN_BIT_AND:
            case BIT_AND:
                return BinaryOperation.BITWISE_AND;
            case ASSIGN_BIT_OR:
            case BIT_OR:
                return BinaryOperation.BITWISE_OR;
            case ASSIGN_BIT_XOR:
            case BIT_XOR:
                return BinaryOperation.BITWISE_XOR;
            case ASSIGN_SHL:
            case SHL:
                return BinaryOperation.BITWISE_LEFT_SHIFT;
            case ASSIGN_SAR:
            case SAR:
                return BinaryOperation.BITWISE_RIGHT_SHIFT;
            case ASSIGN_SHR:
            case SHR:
                return BinaryOperation.BITWISE_UNSIGNED_RIGHT_SHIFT;
            case EQ:
                return BinaryOperation.EQUAL;
            case EQ_STRICT:
                return BinaryOperation.IDENTICAL;
            case GE:
                return BinaryOperation.GREATER_OR_EQUAL;
            case GT:
                return BinaryOperation.GREATER;
            case LE:
                return BinaryOperation.LESS_OR_EQUAL;
            case LT:
                return BinaryOperation.LESS;
            case NE:
                return BinaryOperation.NOT_EQUAL;
            case NE_STRICT:
                return BinaryOperation.NOT_IDENTICAL;
            case ASSIGN_AND:
            case AND:
                return BinaryOperation.LOGICAL_AND;
            case ASSIGN_OR:
            case OR:
                return BinaryOperation.LOGICAL_OR;
            case ASSIGN_NULLCOAL:
            case NULLISHCOALESC:
                return BinaryOperation.NULLISH_COALESCING;
            case INSTANCEOF:
                return BinaryOperation.INSTANCEOF;
            case IN:
                return BinaryOperation.IN;
            case COMMARIGHT:
                return BinaryOperation.DUAL;
            default:
                throw new UnsupportedOperationException(tokenType.toString());
        }
    }

    private ParseResult.Expr transformAssignment(Expression assignmentExpression, Expression lhsExpression, ParseResult.Expr assignedValue, boolean initializationAssignment) {
        return transformAssignmentImpl(assignmentExpression, lhsExpression, assignedValue, initializationAssignment, null, false, false);
    }

    private ParseResult.Expr transformCompoundAssignment(Expression assignmentExpression, Expression lhsExpression, ParseResult.Expr assignedValue,
                    BinaryOperation binaryOp, boolean returnOldValue, boolean convertLHSToNumeric) {
        return transformAssignmentImpl(assignmentExpression, lhsExpression, assignedValue, false, binaryOp, returnOldValue, convertLHSToNumeric);
    }

    private ParseResult.Expr transformAssignmentImpl(Expression assignmentExpression, Expression lhsExpression, ParseResult.Expr assignedValue, boolean initializationAssignment,
                    BinaryOperation binaryOp, boolean returnOldValue, boolean convertLHSToNumeric) {
        ParseResult.Expr assignedNode;
        if (lhsExpression instanceof IdentNode identNode) {
            assignedNode = transformAssignmentIdent(identNode, assignedValue, binaryOp, returnOldValue, convertLHSToNumeric, initializationAssignment);
        } else if (lhsExpression instanceof IndexNode indexNode) {
            assignedNode = transformIndexAssignment(indexNode, assignedValue, binaryOp, returnOldValue, convertLHSToNumeric);
        } else if (lhsExpression instanceof AccessNode accessNode) {
            assignedNode = transformPropertyAssignment(accessNode, assignedValue, binaryOp, returnOldValue, convertLHSToNumeric);
        } else if (lhsExpression instanceof LiteralNode.ArrayLiteralNode) {
            assert binaryOp == null;
            assignedNode = transformDestructuringArrayAssignment(lhsExpression, assignedValue, initializationAssignment);
        } else if (lhsExpression instanceof ObjectNode) {
            assert binaryOp == null;
            assignedNode = transformDestructuringObjectAssignment(lhsExpression, assignedValue, initializationAssignment);
        } else if (lhsExpression instanceof CallNode callNode) {
            assert callNode.isWebCompatAssignmentTargetType();
            assignedNode = factory.createDual(transform(lhsExpression), factory.createThrowError(JSErrorType.ReferenceError, INVALID_LHS));
        } else {
            throw Errors.unsupported("unsupported assignment to token type: " + lhsExpression.tokenType().toString() + " " + lhsExpression.toString());
        }
        return tagExpression(assignedNode, assignmentExpression);
    }

    private static boolean isLogicalOp(BinaryOperation op) {
        return op == BinaryOperation.LOGICAL_AND || op == BinaryOperation.LOGICAL_OR || op == BinaryOperation.NULLISH_COALESCING;
    }

    private ParseResult.Expr transformAssignmentIdent(IdentNode identNode, ParseResult.Expr assignedValue, BinaryOperation binaryOp, boolean returnOldValue, boolean convertLHSToNumeric,
                    boolean initializationAssignment) {
        ParseResult.Expr rhs = assignedValue;
        TruffleString ident = identNode.getNameTS();
        VarRef scopeVar = findScopeVarCheckTDZ(ident, initializationAssignment);

        // if scopeVar is const, the assignment will never succeed and is only there to perform
        // the temporal dead zone check and throw a ReferenceError instead of a TypeError
        boolean constAssignment = !initializationAssignment && scopeVar.isConst();

        if (binaryOp == null) {
            assert assignedValue != null;
            if (constAssignment) {
                ParseResult.Expr tdzCheck = scopeVar.emitTDZCheck();
                ParseResult.Expr rhsWithTDZCheck = tdzCheck != null ? rhs.andThen(tdzCheck) : rhs;
                rhs = checkMutableBinding(rhsWithTDZCheck, scopeVar.getName());
            }
            return scopeVar.emitWrite(rhs);
        } else {
            if (isLogicalOp(binaryOp)) {
                assert !convertLHSToNumeric && !returnOldValue && assignedValue != null;
                if (constAssignment) {
                    rhs = checkMutableBinding(rhs, scopeVar.getName());
                }
                ParseResult.Expr readNode = tagExpression(scopeVar.emitRead(), identNode);
                ParseResult.Expr writeNode = scopeVar.emitWrite(rhs);
                return factory.createBinary(binaryOp, readNode, writeNode);
            } else {
                // e.g.: lhs *= rhs => lhs = lhs * rhs
                // If lhs is a side-effecting getter that deletes lhs, we must not throw a
                // ReferenceError at the lhs assignment since the lhs reference is already resolved.
                // We also need to ensure that HasBinding is idempotent or evaluated at most once.
                var pair = scopeVar.emitCompoundAssign();
                ParseResult.Expr readNode = tagExpression(pair.getFirst().get(), identNode);
                if (convertLHSToNumeric) {
                    readNode = factory.createToNumericOperand(readNode);
                }
                VarRef prevValueTemp = null;
                if (returnOldValue) {
                    prevValueTemp = environment.createTempVar();
                    readNode = prevValueTemp.emitWrite(readNode);
                }
                ParseResult.Expr binOpNode = tagExpression(factory.createBinary(binaryOp, readNode, rhs), identNode);
                if (constAssignment) {
                    binOpNode = checkMutableBinding(binOpNode, scopeVar.getName());
                }
                ParseResult.Expr writeNode = pair.getSecond().apply(binOpNode);
                if (returnOldValue) {
                    return factory.createDual(writeNode, prevValueTemp.emitRead());
                } else {
                    return writeNode;
                }
            }
        }
    }

    /**
     * If this is an attempt to change the value of an immutable binding, throw a runtime TypeError.
     */
    private ParseResult.Expr checkMutableBinding(ParseResult.Expr rhsNode, Object identifier) {
        // evaluate rhs and throw TypeError
        return factory.createWriteConstantVariable(rhsNode, true, identifier);
    }

    private ParseResult.Expr transformPropertyAssignment(AccessNode accessNode, ParseResult.Expr assignedValue, BinaryOperation binaryOp, boolean returnOldValue, boolean convertToNumeric) {
        ParseResult.Expr assignedNode;
        boolean superProperty = accessNode.isSuper();
        ParseResult.Expr target = superProperty
                        ? factory.createGetPrototype(environment.findSuperVar().emitRead())
                        : transform(accessNode.getBase());
        ParseResult.Expr superReceiver = superProperty
                        ? checkThisBindingInitialized(environment.findThisVar().emitRead())
                        : null;

        if (binaryOp == null) {
            assert assignedValue != null;
            if (superProperty) {
                VarRef targetTemp = environment.createTempVar();
                VarRef receiverTemp = environment.createTempVar();
                ParseResult.Void init = createVoidBlock(receiverTemp.emitWrite(superReceiver), targetTemp.emitWrite(target));
                assignedNode = init.andThen(factory.createSuperWritePropertyWithReceiver(targetTemp.emitRead(), accessNode.getPropertyTS(), assignedValue,
                                receiverTemp.emitRead(), environment.isStrictMode()));
            } else {
                assignedNode = createWriteProperty(accessNode, target, assignedValue);
            }
        } else if (superProperty) {
            VarRef targetTemp = environment.createTempVar();
            VarRef receiverTemp = environment.createTempVar();
            ParseResult.Expr receiverWrite = receiverTemp.emitWrite(superReceiver);
            ParseResult.Expr targetWrite = targetTemp.emitWrite(target);
            ParseResult.Expr readTarget = targetTemp.emitRead();
            ParseResult.Expr readReceiver = receiverTemp.emitRead();
            if (isLogicalOp(binaryOp)) {
                assert !convertToNumeric && !returnOldValue && assignedValue != null;
                ParseResult.Expr readNode = tagExpression(factory.createReadPropertyWithReceiver(readTarget, accessNode.getPropertyTS(), accessNode.isFunction(), readReceiver), accessNode);
                ParseResult.Expr writeNode = factory.createSuperWritePropertyWithReceiver(readTarget, accessNode.getPropertyTS(), assignedValue, readReceiver, environment.isStrictMode());
                assignedNode = receiverWrite.andThen(targetWrite).andThen(factory.createBinary(binaryOp, readNode, writeNode));
            } else {
                VarRef prevValueTemp = null;
                ParseResult.Expr readNode = tagExpression(factory.createReadPropertyWithReceiver(readTarget, accessNode.getPropertyTS(), accessNode.isFunction(), readReceiver), accessNode);
                if (convertToNumeric) {
                    readNode = factory.createToNumericOperand(readNode);
                }
                if (returnOldValue) {
                    prevValueTemp = environment.createTempVar();
                    readNode = prevValueTemp.emitWrite(readNode);
                }
                ParseResult.Expr binOpNode = tagExpression(factory.createBinary(binaryOp, readNode, assignedValue), accessNode);
                ParseResult.Expr writeNode = factory.createSuperWritePropertyWithReceiver(readTarget, accessNode.getPropertyTS(), binOpNode, readReceiver, environment.isStrictMode());
                ParseResult.Expr resultNode = returnOldValue ? factory.createDual(writeNode, prevValueTemp.emitRead()) : writeNode;
                assignedNode = receiverWrite.andThen(targetWrite).andThen(resultNode);
            }
        } else {
            ParseResult.Expr target1;
            ParseResult.Expr target2;
            if (!isLogicalOp(binaryOp) && target.isRepeatable()) {
                target1 = target;
                target2 = target;
            } else {
                VarRef targetTemp = environment.createTempVar();
                target1 = targetTemp.emitWrite(target);
                target2 = targetTemp.emitRead();
            }
            if (isLogicalOp(binaryOp)) {
                assert !convertToNumeric && !returnOldValue && assignedValue != null;
                ParseResult.Expr readNode = tagExpression(createReadProperty(accessNode, target1), accessNode);
                ParseResult.Expr writeNode = createWriteProperty(accessNode, target2, assignedValue);
                assignedNode = factory.createBinary(binaryOp, readNode, writeNode);
            } else {
                VarRef prevValueTemp = null;
                ParseResult.Expr readNode = tagExpression(createReadProperty(accessNode, target2), accessNode);
                if (convertToNumeric) {
                    readNode = factory.createToNumericOperand(readNode);
                }
                if (returnOldValue) {
                    prevValueTemp = environment.createTempVar();
                    readNode = prevValueTemp.emitWrite(readNode);
                }
                ParseResult.Expr binOpNode = tagExpression(factory.createBinary(binaryOp, readNode, assignedValue), accessNode);
                ParseResult.Expr writeNode = createWriteProperty(accessNode, target1, binOpNode);
                if (returnOldValue) {
                    assignedNode = factory.createDual(writeNode, prevValueTemp.emitRead());
                } else {
                    assignedNode = writeNode;
                }
            }
        }
        return assignedNode;
    }

    private ParseResult.Expr transformIndexAssignment(IndexNode indexNode, ParseResult.Expr assignedValue, BinaryOperation binaryOp, boolean returnOldValue, boolean convertToNumeric) {
        ParseResult.Expr assignedNode;
        boolean superProperty = indexNode.isSuper();
        ParseResult.Expr target = superProperty
                        ? factory.createGetPrototype(environment.findSuperVar().emitRead())
                        : transform(indexNode.getBase());
        ParseResult.Expr superReceiver = superProperty
                        ? checkThisBindingInitialized(environment.findThisVar().emitRead())
                        : null;
        ParseResult.Expr elem = transform(indexNode.getIndex());

        if (binaryOp == null) {
            assert assignedValue != null;
            if (superProperty) {
                VarRef receiverTemp = environment.createTempVar();
                VarRef targetTemp = environment.createTempVar();
                VarRef keyTemp = environment.createTempVar();
                ParseResult.Void init = createVoidBlock(receiverTemp.emitWrite(superReceiver), keyTemp.emitWrite(elem), targetTemp.emitWrite(target));
                assignedNode = init.andThen(factory.createWriteElementWithReceiver(targetTemp.emitRead(), keyTemp.emitRead(), assignedValue,
                                receiverTemp.emitRead(), environment.isStrictMode(), true));
            } else {
                assignedNode = factory.createWriteElementNode(target, elem, assignedValue, environment.isStrictMode());
            }
        } else {
            // Evaluation order:
            // 1. target = GetValue(baseReference)
            // 2. key = GetValue(propertyNameReference)
            // 3. RequireObjectCoercible(target)
            // 4. key = ToPropertyKey(key); only once
            // 5. lhs = target[key]
            // 6. result = lhs op rhs
            // 7. target[key] = result
            VarRef targetTemp = environment.createTempVar();
            VarRef keyTemp = environment.createTempVar();
            VarRef receiverTemp = superProperty ? environment.createTempVar() : null;
            ParseResult.Expr readTarget = targetTemp.emitRead();
            ParseResult.Expr readIndex = keyTemp.emitRead();
            ParseResult.Expr readReceiver = receiverTemp == null ? null : receiverTemp.emitRead();
            ParseResult.Void initReceiver = receiverTemp == null ? ParseResult.empty() : receiverTemp.emitWrite(superReceiver);
            ParseResult.Void initTarget = targetTemp.emitWrite(target);
            ParseResult.Void initKey = keyTemp.emitWrite(elem);
            ParseResult.Void prepareKey = createVoidBlock(factory.createRequireObjectCoercible(readTarget),
                            keyTemp.emitWrite(factory.createToArrayIndexNoString(readIndex)));
            ParseResult.Void init = superProperty
                            ? initReceiver.andThen(initKey).andThen(initTarget).andThen(prepareKey)
                            : initTarget.andThen(initKey).andThen(prepareKey);

            if (isLogicalOp(binaryOp)) {
                assert !convertToNumeric && !returnOldValue && assignedValue != null;
                ParseResult.Expr readNode = tagExpression(readReceiver == null
                                ? factory.createReadElementNode(context, readTarget, readIndex)
                                : factory.createReadElementWithReceiver(readTarget, readIndex, readReceiver), indexNode);
                ParseResult.Expr writeNode = readReceiver == null
                                ? factory.createWriteElementNode(readTarget, readIndex, assignedValue, environment.isStrictMode())
                                : factory.createWriteElementWithReceiver(readTarget, readIndex, assignedValue, readReceiver, environment.isStrictMode(), true);
                assignedNode = init.andThen(factory.createBinary(binaryOp, readNode, writeNode));
            } else {
                ParseResult.Expr readNode = tagExpression(readReceiver == null
                                ? factory.createReadElementNode(context, readTarget, readIndex)
                                : factory.createReadElementWithReceiver(readTarget, readIndex, readReceiver), indexNode);
                if (convertToNumeric) {
                    readNode = factory.createToNumericOperand(readNode);
                }
                VarRef prevValueTemp = null;
                if (returnOldValue) {
                    prevValueTemp = environment.createTempVar();
                    readNode = prevValueTemp.emitWrite(readNode);
                }
                ParseResult.Expr binOpNode = tagExpression(factory.createBinary(binaryOp, readNode, assignedValue), indexNode);
                ParseResult.Expr writeNode = readReceiver == null
                                ? factory.createWriteElementNode(readTarget, readIndex, binOpNode, environment.isStrictMode())
                                : factory.createWriteElementWithReceiver(readTarget, readIndex, binOpNode, readReceiver, environment.isStrictMode(), true);
                ParseResult.Expr resultNode = returnOldValue ? factory.createDual(writeNode, prevValueTemp.emitRead()) : writeNode;
                assignedNode = init.andThen(resultNode);
            }
        }
        return assignedNode;
    }

    private ParseResult.Expr transformDestructuringArrayAssignment(Expression lhsExpression, ParseResult.Expr assignedValue, boolean initializationAssignment) {
        LiteralNode.ArrayLiteralNode arrayLiteralNode = (LiteralNode.ArrayLiteralNode) lhsExpression;
        List<Expression> elementExpressions = arrayLiteralNode.getElementExpressions();
        ParseResult.Expr[] initElements = javaScriptNodeArray(elementExpressions.size());
        var iteratorTemp = ScopedValue.create("(array destructuring iterator)");
        var valueTemp = ScopedValue.create("(destructuring value)");
        // By default, we use the hint to track the type of iterator.
        ParseResult.Expr getIterator = factory.createGetIterator(valueTemp);

        for (int i = 0; i < elementExpressions.size(); i++) {
            Expression element = elementExpressions.get(i);
            Expression lhsExpr;
            Expression init = null;
            if (element instanceof IdentNode) {
                lhsExpr = element;
            } else if (element instanceof BinaryNode) {
                assert element.isTokenType(TokenType.ASSIGN) || element.isTokenType(TokenType.ASSIGN_INIT);
                lhsExpr = ((BinaryNode) element).getLhs();
                init = ((BinaryNode) element).getRhs();
            } else {
                lhsExpr = element;
            }
            ParseResult.Expr iteratorGetNextValueNode = factory.createIteratorGetNextValue(iteratorTemp, factory.createConstantUndefined(), element != null);
            ParseResult.Expr iteratorIsDoneNode = factory.createIteratorIsDone(iteratorTemp);
            ParseResult.Expr rhsNode = factory.createIf(iteratorIsDoneNode, factory.createConstantUndefined(), iteratorGetNextValueNode);
            if (init != null) {
                rhsNode = factory.createNotUndefinedOr(rhsNode, transform(init));
            }
            if (lhsExpr != null && lhsExpr.isTokenType(TokenType.SPREAD_ARRAY)) {
                rhsNode = factory.createIteratorToArray(iteratorTemp);
                lhsExpr = ((UnaryNode) lhsExpr).getExpression();
            }
            if (lhsExpr != null) {
                initElements[i] = transformAssignment(lhsExpr, lhsExpr, rhsNode, initializationAssignment);
            } else {
                initElements[i] = rhsNode;
            }
        }
        ParseResult.Void closeIfNotDone = factory.createIteratorCloseWrapper(createVoidBlock(initElements), iteratorTemp, true);
        return (b) -> {
            b.beginBlock();
            valueTemp.bind(b, assignedValue);
            iteratorTemp.bind(b, getIterator);
            closeIfNotDone.acceptVoid(b);
            valueTemp.accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Expr transformDestructuringObjectAssignment(Expression lhsExpression, ParseResult.Expr assignedValue, boolean initializationAssignment) {
        ObjectNode objectLiteralNode = (ObjectNode) lhsExpression;
        List<PropertyNode> propertyExpressions = objectLiteralNode.getElements();
        if (propertyExpressions.isEmpty()) {
            return factory.createRequireObjectCoercible(assignedValue);
        }

        int numberOfProperties = propertyExpressions.size();
        boolean hasRest = propertyExpressions.get(numberOfProperties - 1).isRest();
        boolean requireObjectCoercible = hasRest && numberOfProperties == 1;
        ParseResult.Expr[] initElements = javaScriptNodeArray(numberOfProperties);
        ParseResult.Expr[] excludedKeys = hasRest ? javaScriptNodeArray(numberOfProperties - 1) : null;

        var valueTemp = ScopedValue.create("(destructuring value)");
        ParseResult.Expr value = requireObjectCoercible ? factory.createRequireObjectCoercible(assignedValue) : assignedValue;
        var keyTemps = new ArrayList<ScopedValue>();

        for (int i = 0; i < numberOfProperties; i++) {
            PropertyNode property = propertyExpressions.get(i);
            Expression lhsExpr;
            Expression init = null;
            if (property.getValue() instanceof BinaryNode) {
                assert property.getValue().isTokenType(TokenType.ASSIGN) || property.getValue().isTokenType(TokenType.ASSIGN_INIT);
                lhsExpr = ((BinaryNode) property.getValue()).getLhs();
                init = ((BinaryNode) property.getValue()).getRhs();
            } else if (property.isRest()) {
                assert hasRest;
                lhsExpr = ((UnaryNode) property.getKey()).getExpression();
            } else {
                lhsExpr = property.getValue();
            }
            ParseResult.Expr rhsNode;
            ParseResult.Expr toPropertyKey = null;
            if (property.isRest()) {
                ParseResult.Expr excludedItemsArray = excludedKeys.length == 0 ? null : factory.createArrayLiteral(excludedKeys);
                rhsNode = factory.createRestObject(valueTemp, excludedItemsArray);
            } else if (property.getKey() instanceof IdentNode && !property.isComputed()) {
                TruffleString keyName = property.getKeyNameTS();
                if (hasRest) {
                    excludedKeys[i] = factory.createConstantString(keyName);
                }
                rhsNode = factory.createReadProperty(context, valueTemp, keyName);
            } else {
                ParseResult.Expr key = transform(property.getKey());
                var keyTemp = ScopedValue.create("(object destructuring key)");
                keyTemps.add(keyTemp);
                if (hasRest) {
                    excludedKeys[i] = keyTemp;
                }
                toPropertyKey = keyTemp.emitWrite(toPropertyKey(key));
                rhsNode = factory.createReadElementNode(context, valueTemp, keyTemp);
            }
            if (init != null) {
                rhsNode = factory.createNotUndefinedOr(rhsNode, transform(init));
            }
            ParseResult.Expr initElement = transformAssignment(lhsExpr, lhsExpr, rhsNode, initializationAssignment);
            initElements[i] = (toPropertyKey == null) ? initElement : factory.createDual(toPropertyKey, initElement);
        }
        ParseResult.Void initializeElements = createVoidBlock(initElements);
        return (b) -> {
            b.beginBlock();
            valueTemp.bind(b, value);
            for (ScopedValue keyTemp : keyTemps) {
                keyTemp.bind(b, factory.createConstantUndefined());
            }
            initializeElements.acceptVoid(b);
            valueTemp.accept(b);
            b.endBlock();
        };
    }

    @Override
    public ParseResult.Expr enterAccessNode(AccessNode accessNode) {
        if (isOptionalChainSpine(accessNode)) {
            return tagExpression(emitOptionalChainRoot(lowerOptionalAccess(accessNode), Undefined.instance), accessNode);
        }
        ParseResult.Reference reference = lowerReference(accessNode);
        return emitReferenceRead(reference, accessNode.isSuper());
    }

    private ParseResult.Expr createReadProperty(AccessNode accessNode, ParseResult.Expr base) {
        if (accessNode.isPrivate()) {
            return createPrivateFieldGet(accessNode, base);
        } else {
            return factory.createReadProperty(context, base, accessNode.getPropertyTS());
        }
    }

    private ParseResult.Expr createWriteProperty(AccessNode accessNode, ParseResult.Expr base, ParseResult.Expr rhs) {
        if (accessNode.isPrivate()) {
            return createPrivateFieldSet(accessNode, base, rhs);
        } else {
            return factory.createWriteProperty(base, accessNode.getPropertyTS(), rhs, environment.isStrictMode());
        }
    }

    private ParseResult.Expr createPrivateFieldGet(ParseResult.Expr base, ParseResult.Expr privateName, ParseResult.Expr privateBrand, TruffleString keyName) {
        return factory.createPrivateFieldGet(insertPrivateBrandCheck(base, privateBrand), privateName, keyName);
    }

    private ParseResult.Expr createPrivateFieldGet(ParseResult.Expr base, VarRef privateNameVar, TruffleString keyName) {
        ParseResult.Expr privateName = privateNameVar.emitRead();
        return factory.createPrivateFieldGet(insertPrivateBrandCheck(base, privateNameVar), privateName, keyName);
    }

    private ParseResult.Expr createPrivateFieldGet(AccessNode accessNode, ParseResult.Expr base) {
        VarRef privateNameVar = environment.findLocalVar(accessNode.getPrivateNameTS());
        return createPrivateFieldGet(base, privateNameVar, accessNode.getPrivateNameTS());
    }

    private ParseResult.Expr createPrivateFieldSet(AccessNode accessNode, ParseResult.Expr base, ParseResult.Expr rhs) {
        VarRef privateNameVar = environment.findLocalVar(accessNode.getPrivateNameTS());
        ParseResult.Expr privateName = privateNameVar.emitRead();
        ParseResult.Expr brand = getPrivateBrandNode(privateNameVar);
        return factory.createPrivateFieldSet(base, privateName, rhs, brand, accessNode.getPrivateNameTS());
    }

    private ParseResult.Expr insertPrivateBrandCheck(ParseResult.Expr base, ParseResult.Expr privateBrand) {
        if (privateBrand != null) {
            return factory.createPrivateBrandCheck(base, privateBrand);
        } else {
            return base;
        }
    }

    private ParseResult.Expr insertPrivateBrandCheck(ParseResult.Expr base, VarRef privateNameVar) {
        return insertPrivateBrandCheck(base, getPrivateBrandNode(privateNameVar));
    }

    private ParseResult.Expr getPrivateBrandNode(VarRef privateNameVar) {
        JSFrameSlot frameSlot = privateNameVar.getFrameSlot();
        return JSFrameUtil.needsPrivateBrandCheck(frameSlot) ? getPrivateBrandNode(frameSlot, privateNameVar) : null;
    }

    private ParseResult.Expr getPrivateBrandNode(JSFrameSlot frameSlot, VarRef privateNameVar) {
        int frameLevel = ((AbstractFrameVarRef) privateNameVar).getFrameLevel();
        int scopeLevel = ((AbstractFrameVarRef) privateNameVar).getScopeLevel();
        Environment memberEnv = environment.getParentAt(frameLevel, scopeLevel);
        JSFrameSlot constructorSlot = memberEnv.findBlockFrameSlot(ClassNode.PRIVATE_CONSTRUCTOR_BINDING_NAME);
        ParseResult.Expr constructor = environment.emitLoadLocal(constructorSlot, frameLevel, scopeLevel);
        if (JSFrameUtil.isPrivateNameStatic(frameSlot)) {
            return constructor;
        } else {
            return factory.createGetPrivateBrand(constructor);
        }
    }

    @Override
    public ParseResult.Expr enterIndexNode(IndexNode indexNode) {
        if (isOptionalChainSpine(indexNode)) {
            return tagExpression(emitOptionalChainRoot(lowerOptionalIndex(indexNode), Undefined.instance), indexNode);
        }
        ParseResult.Reference reference = lowerReference(indexNode);
        return emitReferenceRead(reference, indexNode.isSuper());
    }

    @Override
    public ParseResult.Expr enterObjectNode(ObjectNode objectNode) {
        List<PropertyNode> elements = objectNode.getElements();
        boolean leadingProto = !elements.isEmpty() && elements.get(0).isProto();
        // Keep cached property writes for literals that may be constructed repeatedly.
        boolean dictionary = !leadingProto && JSConfig.DictionaryObject && elements.size() > JSConfig.DictionaryObjectThreshold &&
                        isTopLevelOutsideLoop() && onlyPlainDataProperties(elements);
        ParseResult.Expr object = leadingProto
                        ? factory.createObjectWithPrototype(transform(elements.get(0).getValue()))
                        : dictionary ? factory.createDictionaryObject() : factory.createObject();
        List<PropertyNode> remainingElements = leadingProto ? elements.subList(1, elements.size()) : elements;
        if (!remainingElements.isEmpty()) {
            object = transformPropertyDefinitionList(remainingElements, object, dictionary);
        }
        return tagExpression(object, objectNode);
    }

    private boolean isTopLevelOutsideLoop() {
        for (var nodes = lc.getAllNodes(); nodes.hasNext();) {
            var node = nodes.next();
            if (node instanceof LoopNode) {
                return false;
            }
            if (node instanceof FunctionNode function) {
                return function.isProgram();
            }
        }
        return false;
    }

    private static boolean onlyPlainDataProperties(List<PropertyNode> elements) {
        for (PropertyNode property : elements) {
            if (property.getValue() == null || property.isComputed() || property.isProto() || property.isRest()) {
                return false;
            }
        }
        return true;
    }

    private ParseResult.Expr transformClassElementDefinitionList(ClassNode classNode, List<? extends ClassElement> properties, ParseResult.Expr proto, ParseResult.Expr constructor,
                    Symbol classNameSymbol, ParseResult.Expr instanceFields, ParseResult.Expr staticElements, ParseResult.Expr staticExtraInitializers, ParseResult.Expr instanceExtraInitializers) {
        if (properties.isEmpty()) {
            return constructor;
        }

        ScopedValue readObject = ScopedValue.create("(class constructor)");

        int instanceElementCount = 0;
        int staticElementCount = 0;

        List<ParseResult.Void> members = new ArrayList<>();
        List<ParseResult.Void> staticDefinitions = new ArrayList<>();
        List<ParseResult.Void> instanceDefinitions = new ArrayList<>();
        List<ParseResult.Void> staticFieldDecorators = new ArrayList<>();
        List<ParseResult.Void> instanceFieldDecorators = new ArrayList<>();
        for (int i = 0; i < properties.size(); i++) {
            ClassElement property = properties.get(i);
            assert !property.isCoverInitializedName();
            assert !property.isProto();

            final int currentElementIndex = property.isStatic() ? staticElementCount++ : instanceElementCount++;
            // Decorator expressions are evaluated before this element's key and value. Private
            // contexts additionally retain the lexical scope and private-member metadata needed
            // by context.access closures.
            final boolean hasDecorators = property.getDecorators() != null;
            final ParseResult.Expr decorators = hasDecorators
                            ? factory.createDecoratorListEvaluation(transformClassDecorators(property.getDecorators()))
                            : factory.createConstantNull();
            VarRef privateVar = property.isPrivate() ? environment.findLocalVar(property.getPrivateNameTS()) : null;
            ParseResult.Void applyElementDecorators = createApplyElementDecorators(property, currentElementIndex, instanceFields, staticElements, proto, constructor,
                            instanceExtraInitializers, staticExtraInitializers);

            if (property.getValue() != null || property.isClassFieldOrAutoAccessor()) {
                ParseResult.Void result;
                ParseResult.Expr value = transformPropertyValue(property.getValue(), classNameSymbol, null);

                if (property.isPrivate()) {
                    if (property.isClassField()) {
                        ScopedValue privateKey = ScopedValue.create("(private key)");
                        result = b -> {
                            b.beginBlock();
                            privateKey.bind(b, factory.createNewPrivateName(property.getPrivateNameTS()));
                            privateVar.emitWrite(privateKey).acceptVoid(b);
                            b.beginClassPrivateField(currentElementIndex);
                            if (property.isStatic()) {
                                staticElements.accept(b);
                            } else {
                                instanceFields.accept(b);
                            }
                            privateKey.accept(b);
                            decorators.accept(b);
                            if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                                b.beginMakeMethod();
                                value.accept(b);
                                if (property.isStatic()) {
                                    constructor.accept(b);
                                } else {
                                    proto.accept(b);
                                }
                                b.endMakeMethod();
                            } else {
                                value.accept(b);
                            }
                            b.endClassPrivateField();
                            b.endBlock();
                        };
                    } else if (property.isAutoAccessor()) {
                        ParseResult.Expr fieldStorageKey = factory.createNewPrivateName(property.getPrivateNameTS());
                        ParseResult.Expr initializer = value;
                        if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                            initializer = makeMethod(initializer, property.isStatic() ? constructor : proto);
                        }
                        ParseResult.Expr finalInitializer = initializer;
                        result = b -> {
                            b.beginBlock();
                            privateVar.emitWrite(b2 -> {
                                b2.beginClassPrivateAutoAccessor(currentElementIndex);
                                if (property.isStatic()) {
                                    staticElements.accept(b2);
                                } else {
                                    instanceFields.accept(b2);
                                }
                                b2.emitLoadConstant(property.getPrivateNameTS());
                                fieldStorageKey.accept(b2);
                                decorators.accept(b2);
                                finalInitializer.accept(b2);
                                b2.endClassPrivateAutoAccessor();
                            }).acceptVoid(b);
                            b.endBlock();
                        };
                    } else {
                        ParseResult.Expr privateMethod = value;
                        if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                            privateMethod = makeMethod(privateMethod, property.isStatic() ? constructor : proto);
                        }
                        ParseResult.Expr methodValue = privateMethod;
                        result = b -> {
                            b.beginClassPrivateMethod(currentElementIndex);
                            if (property.isStatic()) {
                                staticElements.accept(b);
                            } else {
                                instanceFields.accept(b);
                            }
                            b.emitLoadConstant(property.getPrivateNameTS());
                            decorators.accept(b);
                            methodValue.accept(b);
                            b.endClassPrivateMethod();
                        };
                    }
                } else if (property.isAutoAccessor()) {
                    ParseResult.Expr computedKey = property.isComputed() ? factory.createToPropertyKey(transform(property.getKey())) : null;
                    ParseResult.Expr initializer = value;
                    if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                        initializer = makeMethod(initializer, property.isStatic() ? constructor : proto);
                    }
                    ParseResult.Expr finalInitializer = initializer;
                    result = b -> {
                        b.beginClassAutoAccessor(currentElementIndex);
                        if (property.isStatic()) {
                            staticElements.accept(b);
                        } else {
                            instanceFields.accept(b);
                        }
                        decorators.accept(b);
                        if (property.isComputed()) {
                            computedKey.accept(b);
                        } else {
                            b.emitLoadConstant(property.getKeyNameTS());
                        }
                        finalInitializer.accept(b);
                        b.endClassAutoAccessor();
                    };
                } else if (property.isClassStaticBlock()) {
                    // return factory.createStaticBlockMember(value);
                    ParseResult.Expr staticInitializer = value;
                    if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                        staticInitializer = makeMethod(staticInitializer, constructor);
                    }
                    ParseResult.Expr finalStaticInitializer = staticInitializer;
                    result = (b) -> {
                        b.beginClassStaticBlock(currentElementIndex);
                        staticElements.accept(b);
                        finalStaticInitializer.accept(b);
                        b.endClassStaticBlock();
                    };
                } else {
                    assert property.getKey() != null;
                    ParseResult.Expr computedKey = property.isComputed() ? factory.createToPropertyKey(transform(property.getKey())) : null;
                    boolean setMethodFunctionName = property.isComputed() && property.getValue() instanceof FunctionNode functionNode && functionNode.isAnonymous();
                    result = (b) -> {
                        if (property.isClassField()) {
                            b.beginClassField(currentElementIndex, property.isAnonymousFunctionDefinition());
                        } else {
                            b.beginClassMethod(currentElementIndex, setMethodFunctionName);
                        }
                        if (property.isStatic()) {
                            staticElements.accept(b);
                            // constructor.accept(b);
                        } else {
                            instanceFields.accept(b);
                            // proto.accept(b);
                        }
                        decorators.accept(b);
                        if (property.isComputed()) {
                            computedKey.accept(b);
                        } else {
                            b.emitLoadConstant(property.getKeyNameTS());
                        }
                        if (property.getValue() instanceof FunctionNode functionNode && functionNode.needsSuper()) {
                            b.beginMakeMethod();
                            value.accept(b);
                            if (property.isStatic()) {
                                constructor.accept(b);
                            } else {
                                proto.accept(b);
                            }
                            b.endMakeMethod();
                        } else {
                            value.accept(b);
                        }
                        if (property.isClassField()) {
                            b.endClassField();
                        } else {
                            b.endClassMethod();
                        }
                    };
                    // return factory.createDataMember(property.getKeyNameTS(), property.isStatic(),
                    // enumerable, value, property.isClassField());
                }
                members.add(result);
                if (!property.isClassField() && !property.isClassStaticBlock()) {
                    List<ParseResult.Void> definitions = property.isStatic() ? staticDefinitions : instanceDefinitions;
                    definitions.add(b -> {
                        applyElementDecorators.acceptVoid(b);
                        if (property.isPrivate()) {
                            definePrivateClassElement(privateVar, property, currentElementIndex, property.isStatic() ? staticElements : instanceFields).acceptVoid(b);
                        } else {
                            b.beginDefineClassElement(currentElementIndex);
                            if (property.isStatic()) {
                                staticElements.accept(b);
                                constructor.accept(b);
                            } else {
                                instanceFields.accept(b);
                                proto.accept(b);
                            }
                            b.endDefineClassElement();
                        }
                    });
                }
                if (property.isClassField()) {
                    List<ParseResult.Void> fieldDecorators = property.isStatic() ? staticFieldDecorators : instanceFieldDecorators;
                    fieldDecorators.add(applyElementDecorators);
                }
            } else {
                assert !property.isRest() : property;
                assert property.isAccessor() : property;
                ParseResult.Void result;
                assert property.getGetter() != null || property.getSetter() != null;
                ParseResult.Expr getter = transform(property.getGetter());
                ParseResult.Expr setter = transform(property.getSetter());
                if (property.isPrivate()) {
                    ParseResult.Expr getterValue = getAccessor(property.getGetter(), property.isStatic() ? constructor : proto);
                    ParseResult.Expr setterValue = getAccessor(property.getSetter(), property.isStatic() ? constructor : proto);
                    result = (b) -> privateVar.emitWrite(b2 -> {
                        b2.beginClassPrivateAccessor(currentElementIndex);
                        if (property.isStatic()) {
                            staticElements.accept(b2);
                        } else {
                            instanceFields.accept(b2);
                        }
                        privateVar.emitRead().accept(b2);
                        b2.emitLoadConstant(property.getPrivateNameTS());
                        decorators.accept(b2);
                        if (getterValue != null) {
                            getterValue.accept(b2);
                        } else {
                            factory.createConstantUndefined().accept(b2);
                        }
                        if (setterValue != null) {
                            setterValue.accept(b2);
                        } else {
                            factory.createConstantUndefined().accept(b2);
                        }
                        b2.endClassPrivateAccessor();
                    }).acceptVoid(b);
                } else {
                    // result = factory.createComputedAccessorMember(keyWrapper,
                    // property.isStatic(), enumerable, getter, setter);
                    ParseResult.Expr computedKey = property.isComputed() ? factory.createToPropertyKey(transform(property.getKey())) : null;
                    boolean setGetterFunctionName = property.isComputed() && property.getGetter() != null && property.getGetter().isAnonymous();
                    boolean setSetterFunctionName = property.isComputed() && property.getSetter() != null && property.getSetter().isAnonymous();
                    result = (b) -> {
                        b.beginClassAccessor(currentElementIndex, setGetterFunctionName, setSetterFunctionName);
                        if (property.isStatic()) {
                            staticElements.accept(b);
                        } else {
                            instanceFields.accept(b);
                        }
                        decorators.accept(b);
                        if (property.isComputed()) {
                            computedKey.accept(b);
                        } else {
                            b.emitLoadConstant(property.getKeyNameTS());
                        }
                        if (property.getGetter() != null) {
                            if (property.getGetter().needsSuper()) {
                                b.beginMakeMethod();
                            }
                            getter.accept(b);
                            if (property.getGetter().needsSuper()) {
                                if (property.isStatic()) {
                                    constructor.accept(b);
                                } else {
                                    proto.accept(b);
                                }
                                b.endMakeMethod();
                            }
                        } else {
                            factory.createConstantUndefined().accept(b);
                        }
                        if (property.getSetter() != null) {
                            if (property.getSetter().needsSuper()) {
                                b.beginMakeMethod();
                            }
                            setter.accept(b);
                            if (property.getSetter().needsSuper()) {
                                if (property.isStatic()) {
                                    constructor.accept(b);
                                } else {
                                    proto.accept(b);
                                }
                                b.endMakeMethod();
                            }
                        } else {
                            factory.createConstantUndefined().accept(b);
                        }
                        b.endClassAccessor();
                    };
                }
                members.add(result);
                List<ParseResult.Void> definitions = property.isStatic() ? staticDefinitions : instanceDefinitions;
                definitions.add(b -> {
                    applyElementDecorators.acceptVoid(b);
                    if (property.isPrivate()) {
                        definePrivateClassElement(privateVar, property, currentElementIndex, property.isStatic() ? staticElements : instanceFields).acceptVoid(b);
                    } else {
                        b.beginDefineClassElement(currentElementIndex);
                        if (property.isStatic()) {
                            staticElements.accept(b);
                            constructor.accept(b);
                        } else {
                            instanceFields.accept(b);
                            proto.accept(b);
                        }
                        b.endDefineClassElement();
                    }
                });
            }
        }

        assert staticElementCount == classNode.getStaticElementCount();
        assert instanceElementCount == classNode.getInstanceElementCount();

        return (b) -> {
            b.beginBlock();
            readObject.bind(b, constructor);

            for (ParseResult.Void member : members) {
                member.acceptVoid(b);
            }
            for (ParseResult.Void defineStatic : staticDefinitions) {
                defineStatic.acceptVoid(b);
            }
            for (ParseResult.Void defineInstance : instanceDefinitions) {
                defineInstance.acceptVoid(b);
            }
            for (ParseResult.Void decorateStaticField : staticFieldDecorators) {
                decorateStaticField.acceptVoid(b);
            }
            for (ParseResult.Void decorateInstanceField : instanceFieldDecorators) {
                decorateInstanceField.acceptVoid(b);
            }

            readObject.accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Void createApplyElementDecorators(ClassElement property, int index, ParseResult.Expr instanceElements, ParseResult.Expr staticElements,
                    ParseResult.Expr proto, ParseResult.Expr constructor, ParseResult.Expr instanceExtraInitializers, ParseResult.Expr staticExtraInitializers) {
        if (property.getDecorators() == null) {
            return ParseResult.empty();
        }
        ParseResult.Expr elements = property.isStatic() ? staticElements : instanceElements;
        ParseResult.Expr homeObject = property.isStatic() ? constructor : proto;
        ParseResult.Expr extraInitializers = property.isStatic() ? staticExtraInitializers : instanceExtraInitializers;
        if (!property.isPrivate()) {
            return factory.createApplyElementDecorators(index, property.isStatic(), elements, homeObject, extraInitializers);
        }
        ParseResult.Expr privateBrand = property.isStatic() ? constructor : factory.createGetPrivateBrand(constructor);
        return factory.createApplyPrivateElementDecorators(index, property.isStatic(), elements, homeObject, privateBrand, extraInitializers);
    }

    private ParseResult.Void definePrivateClassElement(VarRef privateVar, ClassElement property, int index, ParseResult.Expr elements) {
        ParseResult.Expr value = property.isAccessor() || property.isAutoAccessor()
                        ? factory.createClassElementAccessor(index, privateVar.emitRead(), elements)
                        : factory.createClassElementValue(index, elements);
        return privateVar.emitWrite(value);
    }

    private ParseResult.Expr transformPropertyDefinitionList(List<? extends PropertyNode> properties, ParseResult.Expr object, boolean dictionary) {
        if (properties.isEmpty()) {
            return object;
        }

        var readObject = ScopedValue.create("(property definition object)");

        List<ParseResult.Void> members = new ArrayList<>();
        for (int i = 0; i < properties.size(); i++) {
            PropertyNode property = properties.get(i);
            assert !property.isCoverInitializedName();

            if (property.getValue() != null) {
                members.add(enterObjectPropertyNode(property, readObject, dictionary));
            } else if (property.isRest()) {
                ParseResult.Expr from = transform(((UnaryNode) property.getKey()).getExpression());
                members.add(factory.createCopyDataProperties(readObject, from));
            } else {
                members.add(enterObjectAccessorNode(property, readObject));
            }
        }

        return (b) -> {
            b.beginBlock();
            readObject.bind(b, object);
            for (ParseResult.Void member : members) {
                member.acceptVoid(b);
            }
            readObject.accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Void enterObjectAccessorNode(PropertyNode property, ParseResult.Expr object) {
        assert property.getGetter() != null || property.getSetter() != null;
        assert !property.isPrivate();
        ParseResult.Expr getter = getAccessor(property.getGetter(), object);
        ParseResult.Expr setter = getAccessor(property.getSetter(), object);
        int attributes = JSAttributes.fromConfigurableEnumerable(true, true);
        boolean setGetterFunctionName = property.getGetter() != null && property.getGetter().isAnonymous();
        boolean setSetterFunctionName = property.getSetter() != null && property.getSetter().isAnonymous();
        if (property.isComputed()) {
            ParseResult.Expr key = factory.createToPropertyKey(transform(property.getKey()));
            return (b) -> {
                b.beginCreateAccessorPropertyComputedKey(attributes, setGetterFunctionName, setSetterFunctionName);
                object.accept(b);
                key.accept(b);
                if (getter != null) {
                    getter.accept(b);
                } else {
                    factory.createConstantUndefined().accept(b);
                }
                if (setter != null) {
                    setter.accept(b);
                } else {
                    factory.createConstantUndefined().accept(b);
                }
                b.endCreateAccessorPropertyComputedKey();
            };
        } else {
            return (b) -> {
                b.beginCreateAccessorProperty(property.getKeyNameTS(), attributes, setGetterFunctionName, setSetterFunctionName);
                object.accept(b);
                if (getter != null) {
                    getter.accept(b);
                } else {
                    factory.createConstantUndefined().accept(b);
                }
                if (setter != null) {
                    setter.accept(b);
                } else {
                    factory.createConstantUndefined().accept(b);
                }
                b.endCreateAccessorProperty();
            };
        }
    }

    private ParseResult.Expr getAccessor(FunctionNode accessorFunction, ParseResult.Expr homeObject) {
        if (accessorFunction == null) {
            return null;
        }
        ParseResult.Expr function = transform(accessorFunction);
        if (accessorFunction.needsSuper()) {
            assert accessorFunction.isMethod();
            function = makeMethod(function, homeObject);
        }
        return function;
    }

    private ParseResult.Expr transformPropertyValue(Expression propertyValue, Symbol classNameSymbol, ParseResult.Expr homeObject) {
        return transformPropertyValue(propertyValue, classNameSymbol, homeObject, null);
    }

    private ParseResult.Expr transformPropertyValue(Expression propertyValue, Symbol classNameSymbol, ParseResult.Expr homeObject, ParseResult.Expr inferredClassName) {
        if (propertyValue == null) {
            // class field without an initializer
            return loadUndefined();
        }

        // TDZ: class name symbol cannot be used as a key but may be used as a value.
        VarRef classNameVarRef = null;
        if (classNameSymbol != null) {
            classNameVarRef = findScopeVar(classNameSymbol.getNameTS(), true);
            assert classNameVarRef.isFrameVar() : classNameSymbol;
            assert !classNameVarRef.hasBeenDeclared() : classNameSymbol;
            classNameVarRef.setHasBeenDeclared(true);
        }
        ParseResult.Expr value = propertyValue instanceof ClassNode classNode && inferredClassName != null ? transformClassWithInferredName(classNode, inferredClassName) : transform(propertyValue);
        if (classNameSymbol != null) {
            classNameVarRef.setHasBeenDeclared(false);
        }

        if (homeObject != null && propertyValue instanceof FunctionNode functionNode && functionNode.needsSuper()) {
            assert functionNode.isMethod();
            value = makeMethod(value, homeObject);
        }
        return value;
    }

    private static ParseResult.Expr makeMethod(ParseResult.Expr function, ParseResult.Expr homeObject) {
        return b -> {
            b.beginMakeMethod();
            function.accept(b);
            homeObject.accept(b);
            b.endMakeMethod();
        };
    }

    private ParseResult.Expr toPropertyKey(ParseResult.Expr function) {
        return factory.createToPropertyKey(function);
    }

    private ParseResult.Expr loadUndefined() {
        return factory.createConstantUndefined();
    }

    private ParseResult.Void enterObjectPropertyNode(PropertyNode property, ParseResult.Expr object, boolean dictionary) {
        boolean needsInferredClassName = property.isComputed() && property.isAnonymousFunctionDefinition() && property.getValue() instanceof ClassNode;
        ParseResult.Expr value = needsInferredClassName ? null : transformPropertyValue(property.getValue(), null, object);

        if (property.isComputed()) {
            ParseResult.Expr computedKey = factory.createToPropertyKey(transform(property.getKey()));
            boolean setFunctionName = property.isAnonymousFunctionDefinition() || property.getValue() instanceof FunctionNode functionNode && functionNode.isAnonymous();
            if (needsInferredClassName) {
                /*
                 * The inferred name must be installed before evaluating an anonymous class's static
                 * elements. Cache the object and key so the class definition can use the key
                 * without changing property evaluation order.
                 */
                ScopedValue keyTemp = ScopedValue.create("(computed property key)");
                ParseResult.Expr namedClass = transformPropertyValue(property.getValue(), null, object, keyTemp);
                return (b) -> {
                    b.beginBlock();
                    keyTemp.bind(b, computedKey);
                    b.beginCreateDataPropertyComputedKey(false);
                    object.accept(b);
                    keyTemp.accept(b);
                    namedClass.accept(b);
                    b.endCreateDataPropertyComputedKey();
                    b.endBlock();
                };
            }
            return (b) -> {
                b.beginCreateDataPropertyComputedKey(setFunctionName);
                object.accept(b);
                computedKey.accept(b);
                value.accept(b);
                b.endCreateDataPropertyComputedKey();
            };
        } else if (property.isProto()) {
            return (b) -> {
                b.beginSetObjectPrototype();
                object.accept(b);
                value.accept(b);
                b.endSetObjectPrototype();
            };
        } else {
            assert property.getKey() != null;
            boolean setFunctionName = property.isAnonymousFunctionDefinition();
            if (dictionary && !setFunctionName) {
                return (b) -> {
                    b.beginCreateDictionaryDataProperty(property.getKeyNameTS());
                    object.accept(b);
                    value.accept(b);
                    b.endCreateDictionaryDataProperty();
                };
            }
            return (b) -> {
                b.beginCreateDataProperty(property.getKeyNameTS(), setFunctionName);
                object.accept(b);
                value.accept(b);
                b.endCreateDataProperty();
            };
        }
    }

    @Override
    public ParseResult.Expr enterTryNode(TryNode tryNode) {
        ParseResult.Expr tryBlock = transform(tryNode.getBody());
        ParseResult.Void result = tryBlock;
        if (!tryNode.getCatchBlocks().isEmpty()) {
            for (Block catchParamBlock : tryNode.getCatchBlocks()) {
                CatchNode catchClause = (CatchNode) catchParamBlock.getLastStatement();
                Expression catchParameter = catchClause.getException();
                Block catchBody = catchClause.getBody();
                Expression pattern = catchClause.getDestructuringPattern();

                // manually enter the catch block; this hack is only necessary to be able to
                // evaluate the condition in the same block
                try (EnvironmentCloseable catchParamEnv = enterBlockEnvironment(catchParamBlock)) {
                    lc.push(catchParamBlock);
                    try {
                        // mark variables as declared
                        for (Statement statement : catchParamBlock.getStatements().subList(0, catchParamBlock.getStatementCount() - 1)) {
                            assert statement instanceof VarNode;
                            ParseResult.Expr empty = transform(statement);
                            assert empty.isUndefined() : empty;
                        }

                        ParseResult.Void writeErrorVar = null;
                        ParseResult.Void destructuring = null;
                        if (catchParameter != null) {
                            TruffleString errorVarName = ((IdentNode) catchParameter).getNameTS();
                            VarRef errorVar = environment.findLocalVar(errorVarName);
                            writeErrorVar = errorVar.emitWrite(factory.emitLoadExceptionAsErrorObject());
                            if (pattern != null) {
                                // exception is being destructured
                                destructuring = wrapTemporalDeadZoneInit(catchParamBlock.getScope(),
                                                transformAssignment(pattern, pattern, errorVar.emitRead(), true));
                            }
                        }

                        ParseResult.Void catchBlock = transform(catchBody);

                        ParseResult.Expr conditionExpression;
                        if (catchClause.getExceptionCondition() != null) {
                            conditionExpression = transform(catchClause.getExceptionCondition());
                        } else {
                            conditionExpression = null; // equivalent to constant true
                        }
                        result = factory.createTryCatch(result, catchBlock, writeErrorVar, catchParamEnv::wrapBlockScope, destructuring, conditionExpression);
                        result = ensureHasSourceSection(result, tryNode);
                    } finally {
                        lc.pop(catchParamBlock);
                    }
                }
            }
        }
        if (tryNode.getFinallyBody() != null) {
            ParseResult.Void finallyBlock = transform(tryNode.getFinallyBody());
            result = factory.createTryFinally(result, wrapSaveAndRestoreCompletionValue(wrapClearCompletionValue(finallyBlock)));
        }
        return wrapClearAndGetCompletionValue(result);
    }

    @Override
    public ParseResult.Expr enterThrowNode(com.oracle.js.parser.ir.ThrowNode throwNode) {
        ParseResult.Expr expr = transform(throwNode.getExpression());
        ParseResult.Expr throwExpr = factory.createThrow(expr).asUndefinedExpr();
        return tagStatement(throwExpr, throwNode);
    }

    @Override
    public ParseResult.Expr enterSwitchNode(com.oracle.js.parser.ir.SwitchNode switchNode) {
        Block switchBlock = lc.getCurrentBlock();
        assert switchBlock.isSwitchBlock();

        InternalSlotId switchVarName = makeUniqueTempVarNameForStatement("switch", switchNode.getLineNumber());
        environment.declareLocalVar(switchVarName);

        boolean isSwitchTypeofString = isSwitchTypeofStringConstant(switchNode);
        ParseResult.Expr switchExpression;
        if (isSwitchTypeofString) {
            switchExpression = createTypeofOperand((UnaryNode) switchNode.getExpression());
        } else {
            switchExpression = transform(switchNode.getExpression());
        }

        VarRef switchVar = environment.findInternalSlot(switchVarName);
        ParseResult.Expr writeSwitchNode = switchVar.emitWrite(switchExpression);

        ParseResult.Expr switchExpr;
        try (JumpTargetCloseable<BreakTarget> target = currentFunction().pushBreakTarget(null)) {
            ParseResult.Void switchBody = defaultSwitchNode(switchNode, switchVar, isSwitchTypeofString);
            switchExpr = wrapClearAndGetCompletionValue(target.wrapBreakTargetNode(switchBody));
        }
        return writeSwitchNode.andThen(switchExpr);
    }

    private ParseResult.Void defaultSwitchNode(com.oracle.js.parser.ir.SwitchNode switchNode, VarRef switchVar, boolean isSwitchTypeofString) {
        List<CaseNode> cases = switchNode.getCases();
        int size = cases.size() + (switchNode.hasDefaultCase() ? 0 : 1);
        int[] jumptable = new int[size];
        int defaultpos = -1;
        List<ParseResult.Expr> declarationList = new ArrayList<>();
        List<ParseResult.Expr> statementList = new ArrayList<>();
        List<ParseResult.Expr> caseExprList = new ArrayList<>();
        int lastNonEmptyIndex = -1;
        for (CaseNode switchCase : cases) {
            if (switchCase.getTest() != null) {
                jumptable[caseExprList.size()] = statementList.size();
                ParseResult.Expr readSwitchVarNode = switchVar.emitRead();
                caseExprList.add(createSwitchCaseExpr(isSwitchTypeofString, switchCase, readSwitchVarNode));
            } else {
                defaultpos = statementList.size();
            }
            if (!switchCase.getStatements().isEmpty()) {
                List<Statement> statements = switchCase.getStatements();
                for (int i = 0; i < statements.size(); i++) {
                    Statement statement = statements.get(i);
                    if (statement instanceof VarNode varNode) {
                        if (varNode.isHoistableDeclaration()) {
                            declarationList.add(transform(statement));
                            if (annexBBlockToFunctionTransfer(varNode)) {
                                statement = varNode.setFlag(VarNode.IS_ANNEXB_BLOCK_TO_FUNCTION_TRANSFER);
                            } else {
                                continue;
                            }
                        }
                    }
                    ParseResult.Expr statementNode = transform(statement);
                    if (currentFunction().returnsLastStatementResult()) {
                        if (!statement.isCompletionValueNeverEmpty()) {
                            if (lastNonEmptyIndex >= 0) {
                                statementList.set(lastNonEmptyIndex, wrapSetCompletionValue(statementList.get(lastNonEmptyIndex)));
                                lastNonEmptyIndex = -1;
                            }
                        } else {
                            lastNonEmptyIndex = statementList.size();
                        }
                    }
                    statementList.add(statementNode);
                }
            }
        }
        if (currentFunction().returnsLastStatementResult() && lastNonEmptyIndex >= 0) {
            statementList.set(lastNonEmptyIndex, wrapSetCompletionValue(statementList.get(lastNonEmptyIndex)));
        }
        // set default case position to the end
        jumptable[jumptable.length - 1] = defaultpos != -1 ? defaultpos : statementList.size();
        return factory.createSwitch(declarationList.toArray(EMPTY_EXPR_ARRAY), caseExprList.toArray(EMPTY_EXPR_ARRAY), jumptable, statementList.toArray(EMPTY_EXPR_ARRAY));
    }

    private ParseResult.Expr createSwitchCaseExpr(boolean isSwitchTypeofString, CaseNode switchCase, ParseResult.Expr readSwitchVarNode) {
        ParseResult.Expr comparison;
        if (isSwitchTypeofString) {
            TruffleString typeString = (TruffleString) ((LiteralNode<?>) switchCase.getTest()).getValue();
            comparison = factory.createTypeofEquals(readSwitchVarNode, typeString);
        } else {
            comparison = factory.createBinary(BinaryOperation.IDENTICAL, readSwitchVarNode, transform(switchCase.getTest()));
        }
        return assignTag(comparison, switchCase.getTest(), TAG_EXPRESSION | TAG_STATEMENT);
    }

    /**
     * Identifies whether a SwitchNode matches the pattern where the expression is a typeof() and
     * the cases are all string constants.
     */
    private static boolean isSwitchTypeofStringConstant(SwitchNode switchNode) {
        if (!(switchNode.getExpression() instanceof UnaryNode unary && unary.isTokenType(TokenType.TYPEOF))) {
            return false;
        }
        for (CaseNode switchCase : switchNode.getCases()) {
            com.oracle.js.parser.ir.Node test = switchCase.getTest();
            if (!(test == null || (test instanceof LiteralNode && Strings.isTString(((LiteralNode<?>) test).getValue())))) {
                return false;
            }
        }
        return true;
    }

    private ParseResult.Expr discardResult(ParseResult.Expr test) {
        if (currentFunction().returnsLastStatementResult()) {
            return test.discard();
        }
        return test;
    }

    @Override
    public ParseResult.Expr enterEmptyNode(com.oracle.js.parser.ir.EmptyNode emptyNode) {
        return ParseResult.undefined();
    }

    @Override
    public ParseResult.Expr enterWithNode(com.oracle.js.parser.ir.WithNode withNode) {
        if (context.isOptionDisableWith()) {
            throw Errors.createSyntaxError("with statement is disabled.");
        }
        // Store with object in synthetic block environment that can be captured by closures/eval.
        FunctionNode function = lc.getCurrentFunction();
        Environment withParentEnv = (function.hasClosures() || function.hasEval()) ? new BlockEnvironment(environment, nodeFactory, context) : environment;
        try (EnvironmentCloseable withParent = new EnvironmentCloseable(withParentEnv)) {
            ParseResult.Expr withExpression = transform(withNode.getExpression());
            ParseResult.Expr toObject = factory.createToObjectForWithStatement(context, withExpression);
            InternalSlotId withVarName = makeUniqueTempVarNameForStatement("with", withNode.getLineNumber());
            environment.declareInternalSlot(withVarName);
            ParseResult.Expr writeWith = environment.findInternalSlot(withVarName).emitWrite(toObject);
            ParseResult.Expr withStatement;
            try (EnvironmentCloseable withEnv = enterWithEnvironment(withVarName)) {
                ParseResult.Void withBody = transform(withNode.getBody());
                withStatement = tagStatement(factory.createWith(writeWith, wrapClearAndGetCompletionValue(withBody)), withNode);
            }
            return withParent.wrapBlockScope(withStatement);
        }
    }

    private EnvironmentCloseable enterWithEnvironment(Object withVarName) {
        return new EnvironmentCloseable(new WithEnvironment(environment, nodeFactory, context, withVarName));
    }

    private static Object[] getTemplateStrings(List<Expression> expressions) {
        Object[] strings = new Object[expressions.size()];
        for (int i = 0; i < strings.length; i++) {
            Expression expression = expressions.get(i);
            if (expression instanceof LiteralNode<?> literal) {
                strings[i] = literal.getValue();
                assert strings[i] instanceof TruffleString;
            } else if (expression instanceof UnaryNode && expression.isTokenType(TokenType.VOID)) {
                // The parser represents invalid tagged-template escapes as void 0.
                strings[i] = Undefined.instance;
            } else {
                throw Errors.shouldNotReachHereUnexpectedValue(expression);
            }
        }
        return strings;
    }

    @Override
    public ParseResult.Expr enterTemplateLiteralNode(TemplateLiteralNode templateLiteralNode) {
        ParseResult.Expr result = null;
        if (templateLiteralNode instanceof TemplateLiteralNode.TaggedTemplateLiteralNode) {
            TemplateLiteralNode.TaggedTemplateLiteralNode tagged = (TemplateLiteralNode.TaggedTemplateLiteralNode) templateLiteralNode;
            Object identity = translationPass == null ? new Object() : translationPass.nextTemplateIdentity();
            result = factory.createTemplateObject(identity, getTemplateStrings(tagged.getRawStrings()), getTemplateStrings(tagged.getCookedStrings()));
        } else {
            List<Expression> expressions = ((TemplateLiteralNode.UntaggedTemplateLiteralNode) templateLiteralNode).getExpressions();
            for (int i = 0; i < expressions.size(); i++) {
                ParseResult.Expr expr = transform(expressions.get(i));
                if (i % 2 != 0) {
                    expr = factory.createToString(expr);
                }
                result = result == null ? expr : factory.createBinary(BinaryOperation.ADD, result, expr);
            }
        }
        return tagExpression(result, templateLiteralNode);
    }

    @Override
    public ParseResult.Expr enterDebuggerNode(DebuggerNode debuggerNode) {
        return tagStatement(assignSourceSection(factory.createDebugger(), debuggerNode), debuggerNode);
    }

    @Override
    public ParseResult.Expr enterExpressionStatement(ExpressionStatement expressionStatement) {
        ParseResult.Expr expression = transform(expressionStatement.getExpression());
        return tagStatement(expression, expressionStatement);
    }

    @Override
    public ParseResult.Expr enterJoinPredecessorExpression(JoinPredecessorExpression expr) {
        return tagExpression(transform(expr.getExpression()), expr);
    }

    private ParseResult.Expr transformClassWithInferredName(ClassNode classNode, ParseResult.Expr inferredClassName) {
        lc.push(classNode);
        try {
            return translateClassNode(classNode, inferredClassName);
        } finally {
            lc.pop(classNode);
        }
    }

    @Override
    public ParseResult.Expr enterClassNode(ClassNode classNode) {
        return translateClassNode(classNode, null);
    }

    private ParseResult.Expr translateClassNode(ClassNode classNode, ParseResult.Expr inferredClassName) {
        Scope classHeadScope = classNode.getClassHeadScope();
        Scope classBodyScope = classNode.getScope();
        boolean needsScope = classHeadScope.hasDeclarations() || classBodyScope.hasDeclarations();
        try (EnvironmentCloseable strictEnv = new EnvironmentCloseable(new StrictEnvironment(environment, nodeFactory, context));
                        EnvironmentCloseable blockEnv = new EnvironmentCloseable(needsScope ? newClassEnvironment(classHeadScope) : environment)) {
            TruffleString className = null;
            Symbol classNameSymbol = null;
            IdentNode ident = classNode.getIdent();
            if (ident != null) {
                className = ident.getNameTS();
                classNameSymbol = classHeadScope.getExistingSymbol(ident.getName());
            }

            ParseResult.Expr classHeritage = transform(classNode.getClassHeritage());

            VarRef classProtoVar = environment.createTempVar("proto");
            VarRef ctorVar = environment.createTempVar("ctor");
            VarRef ctorParentVar = environment.createTempVar("ctorParent");
            ParseResult.Expr classProto = classProtoVar.emitRead();
            ParseResult.Expr classFunction = ctorVar.emitRead();
            ParseResult.Void classDefinition;
            try (EnvironmentCloseable privateEnv = new EnvironmentCloseable(newPrivateEnvironment(classBodyScope))) {
                ParseResult.Void initCtorParentAndProto = b1 -> {
                    classProtoVar.emitWrite(factory.createObjectWithPrototype(b -> {
                        b.beginBlock(); // [protoParent]
                        if (classHeritage != null) {
                            ScopedValue superclass = ScopedValue.create("(superclass)");
                            superclass.bind(b, classHeritage);

                            b.beginConditional();
                            b.beginIsNull();
                            superclass.accept(b);
                            b.endIsNull();
                            // if (superclass === null)
                            b.beginBlock();
                            ctorParentVar.emitWrite(JSBytecodeRootNodeGen.Builder::emitLoadFunctionPrototype).accept(b);
                            factory.createConstantNull().accept(b);
                            b.endBlock();
                            // else
                            b.beginBlock();
                            b.beginIfThen();
                            b.beginNot();
                            b.beginIsConstructor();
                            superclass.accept(b);
                            b.endIsConstructor();
                            b.endNot();
                            b.emitThrowError(JSErrorType.TypeError, "not a constructor");
                            b.endIfThen();

                            b.beginIfThen();
                            b.beginIsGenerator();
                            superclass.accept(b);
                            b.endIsGenerator();
                            b.emitThrowError(JSErrorType.TypeError, "class cannot extend a generator function");
                            b.endIfThen();

                            ctorParentVar.emitWrite(superclass).accept(b);
                            b.beginCheckClassHeritagePrototype();
                            factory.createReadProperty(context, superclass, JSObject.PROTOTYPE).accept(b);
                            b.endCheckClassHeritagePrototype();
                            b.endBlock();
                            b.endConditional();
                        } else {
                            ctorParentVar.emitWrite(JSBytecodeRootNodeGen.Builder::emitLoadFunctionPrototype).accept(b);
                            b.emitLoadObjectPrototype();
                        }
                        b.endBlock();
                    })).accept(b1);
                };

                ParseResult.Expr ctorParent = ctorParentVar.emitRead();
                FunctionParseResult ctorFunctionParseResult = (FunctionParseResult) transform(classNode.getConstructor().getValue()).stripTags();
                FunctionNode constructorNode = (FunctionNode) classNode.getConstructor().getValue();
                ctorFunctionParseResult.init();
                ParseResult.Expr ctorFunctionExpr = factory.createFunctionCreate(ctorFunctionParseResult.functionData(), ctorParent,
                                environment.getCurrentBlockScopeSlot() != null ? factory.createScopeFrame(0, 0, environment.getCurrentBlockScopeSlot()) : null);
                if (constructorNode.needsSuper()) {
                    ctorFunctionExpr = makeMethod(ctorFunctionExpr, classProto);
                }
                ParseResult.Void initCtor = ctorVar.emitWrite(ctorFunctionExpr);
                ParseResult.Void initCtorPrototype = b -> {
                    b.beginSetClassPrototype();
                    classFunction.accept(b);
                    classProto.accept(b);
                    b.endSetClassPrototype();
                    b.beginDefineClassConstructor();
                    classProto.accept(b);
                    classFunction.accept(b);
                    b.endDefineClassConstructor();
                };

                boolean hasClassDecorators = classNode.getDecorators() != null && !classNode.getDecorators().isEmpty();
                boolean hasStaticElementDecorators = classNode.getClassElements().stream().anyMatch(element -> element.isStatic() && element.getDecorators() != null);
                boolean hasInstanceElementDecorators = classNode.getClassElements().stream().anyMatch(element -> !element.isStatic() && element.getDecorators() != null);
                VarRef classDecoratorsVar = hasClassDecorators ? environment.createTempVar("classDecorators") : null;
                ParseResult.Expr classDecorators = hasClassDecorators ? classDecoratorsVar.emitRead() : null;
                // Evaluate the class decorator expressions before the heritage expression.
                ParseResult.Void initClassDecorators = hasClassDecorators
                                ? classDecoratorsVar.emitWrite(factory.createDecoratorListEvaluation(transformClassDecorators(classNode.getDecorators())))
                                : ParseResult.empty();

                VarRef instanceFieldsVar = environment.createTempVar("instanceFields");
                VarRef staticElementsVar = environment.createTempVar("staticElements");
                VarRef staticExtraInitializersVar = hasStaticElementDecorators ? environment.createTempVar("staticExtraInitializers") : null;
                VarRef instanceExtraInitializersVar = hasInstanceElementDecorators ? environment.createTempVar("instanceExtraInitializers") : null;
                VarRef classExtraInitializersVar = hasClassDecorators ? environment.createTempVar("classExtraInitializers") : null;
                ParseResult.Void initInstanceFields = instanceFieldsVar.emitWrite(b -> b.emitNewClassElementList(classNode.getInstanceElementCount()));
                ParseResult.Void initStaticElements = staticElementsVar.emitWrite(b -> b.emitNewClassElementList(classNode.getStaticElementCount()));
                ParseResult.Void initStaticExtraInitializers = hasStaticElementDecorators
                                ? staticExtraInitializersVar.emitWrite(factory.createSimpleArrayList())
                                : ParseResult.empty();
                ParseResult.Void initInstanceExtraInitializers = hasInstanceElementDecorators
                                ? instanceExtraInitializersVar.emitWrite(factory.createSimpleArrayList())
                                : ParseResult.empty();
                ParseResult.Void initClassExtraInitializers = hasClassDecorators
                                ? classExtraInitializersVar.emitWrite(factory.createSimpleArrayList())
                                : ParseResult.empty();
                ParseResult.Expr instanceFields = instanceFieldsVar.emitRead();
                ParseResult.Expr staticElements = staticElementsVar.emitRead();
                ParseResult.Expr staticExtraInitializers = hasStaticElementDecorators ? staticExtraInitializersVar.emitRead() : null;
                ParseResult.Expr instanceExtraInitializers = hasInstanceElementDecorators ? instanceExtraInitializersVar.emitRead() : null;
                ParseResult.Expr classExtraInitializers = hasClassDecorators ? classExtraInitializersVar.emitRead() : null;

                ParseResult.Expr classElements = transformClassElementDefinitionList(classNode, classNode.getClassElements(), classProto, classFunction,
                                classNameSymbol, instanceFields, staticElements, staticExtraInitializers, instanceExtraInitializers);

                ParseResult.Void setElements = classNode.hasInstanceFieldsOrAccessors()
                                ? factory.createSetHiddenProperty(classFunction, JSFunction.CLASS_ELEMENTS_ID, instanceFields)
                                : ParseResult.empty();
                ParseResult.Expr instanceInitializers = hasInstanceElementDecorators
                                ? factory.createSimpleArrayListToArray(instanceExtraInitializers)
                                : factory.createConstant(ScriptArray.EMPTY_OBJECT_ARRAY);
                ParseResult.Void setInitializersNode = factory.createSetHiddenProperty(classFunction, JSFunction.CLASS_INITIALIZERS_ID, instanceInitializers);

                ParseResult.Void writeClassBinding;
                if (className != null) {
                    writeClassBinding = findScopeVar(className, true).emitWrite(classFunction);
                } else {
                    writeClassBinding = ParseResult.empty();
                }

                // internal constructor binding used for private brand checks.
                var writeInternalConstructorBrand = classNode.hasPrivateMethods()
                                ? environment.findLocalVar(ClassNode.PRIVATE_CONSTRUCTOR_BINDING_NAME).emitWrite(classFunction)
                                : ParseResult.empty();

                ParseResult.Void initializeStaticElements = classNode.hasStaticElements()
                                ? factory.createInitializeStaticElements(classFunction, staticElements)
                                : ParseResult.empty();
                ParseResult.Void setPrivateBrand = classNode.hasPrivateInstanceMethods()
                                ? factory.createSetHiddenProperty(classFunction, JSFunction.PRIVATE_BRAND_ID, factory.createNewPrivateName(Strings.constant("Brand")))
                                : ParseResult.empty();
                ParseResult.Void applyClassDecorators = hasClassDecorators
                                ? ctorVar.emitWrite(factory.createApplyClassDecorators(className, classFunction, classDecorators, classExtraInitializers))
                                : ParseResult.empty();
                ParseResult.Void runStaticExtraInitializers = hasStaticElementDecorators
                                ? factory.createRunInitializers(classFunction, staticExtraInitializers)
                                : ParseResult.empty();
                ParseResult.Void runClassExtraInitializers = hasClassDecorators
                                ? factory.createRunInitializers(classFunction, classExtraInitializers)
                                : ParseResult.empty();
                ParseResult.Void setInferredClassName = inferredClassName == null ? ParseResult.empty() : factory.createNamedEvaluation(classFunction, inferredClassName);

                classDefinition = createVoidBlock(initClassDecorators, initCtorParentAndProto, initCtor, initCtorPrototype, setInferredClassName, initInstanceFields, initStaticElements,
                                initStaticExtraInitializers, initInstanceExtraInitializers, setPrivateBrand, classElements, setElements, setInitializersNode,
                                writeInternalConstructorBrand, initClassExtraInitializers, applyClassDecorators, writeClassBinding,
                                runStaticExtraInitializers, initializeStaticElements, runClassExtraInitializers);
                classDefinition = privateEnv.wrapBlockScope(classDefinition);
            }

            if (ident != null) {
                classDefinition = wrapTemporalDeadZoneInit(classHeadScope, classDefinition);
            }
            ParseResult.Void block = blockEnv.wrapBlockScope(classDefinition);
            return tagExpression(block.andThen(classFunction), classNode);
        }
    }

    private ParseResult.Expr[] transformClassDecorators(List<Expression> decorators) {
        if (decorators == null) {
            return EMPTY_EXPR_ARRAY;
        }
        ParseResult.Expr[] transformedDecorators = new ParseResult.Expr[decorators.size()];
        int i = 0;
        for (Expression e : decorators) {
            transformedDecorators[i++] = transform(e);
        }
        return transformedDecorators;
    }

    private Environment newClassEnvironment(Scope scope) {
        assert scope.isClassHeadScope();
        BlockEnvironment classEnv = new BlockEnvironment(environment, nodeFactory, context, scope);
        classEnv.addFrameSlotsFromSymbols(scope.getSymbols());
        return classEnv;
    }

    private Environment newPrivateEnvironment(Scope scope) {
        assert scope.isClassBodyScope();
        if (scope.hasPrivateNames()) {
            PrivateEnvironment privateEnv = new PrivateEnvironment(environment, nodeFactory, context, scope);
            privateEnv.addFrameSlotsFromSymbols(scope.getSymbols());
            return privateEnv;
        }
        return environment;
    }

    @Override
    public ParseResult.Expr enterBlockExpression(BlockExpression blockExpression) {
        return tagExpression(transform(blockExpression.getBlock()), blockExpression);
    }

    @Override
    public ParseResult.Expr enterParameterNode(ParameterNode paramNode) {
        final FunctionEnvironment currentFunction = currentFunction();
        final int argumentIndex = currentFunction.getLeadingArgumentCount() + paramNode.getIndex();
        return loadArgument(argumentIndex, paramNode.isRestParameter());
    }

    private ParseResult.Expr loadArgument(int argumentIndex, boolean isRestParameter) {
        final ParseResult.Expr valueNode;
        if (isRestParameter) {
            valueNode = factory.createAccessRestArgument(argumentIndex);
        } else {
            valueNode = factory.createAccessArgument(argumentIndex);
        }
        return valueNode;
    }

    // ---

    private SourceSection createSourceSection(FunctionNode functionNode) {
        return createSourceSection(functionNode.getStartWithoutParens(), functionNode.getFinishWithoutParens());
    }

    private SourceSection createSourceSection(com.oracle.js.parser.ir.Node node) {
        return createSourceSection(node.getStart(), node.getFinish());
    }

    private SourceSection createSourceSection(int rawStart, int rawFinish) {
        int start = rawStart - prologLength;
        int finish = rawFinish - prologLength;
        int length = sourceLength;
        if (finish <= 0 || length <= start) {
            return source.createUnavailableSection();
        } else {
            start = Math.max(0, start);
            finish = Math.min(length, finish);
            return source.createSection(start, finish - start);
        }
    }

    private <T extends ParseResult> T ensureHasSourceSection(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        if (!resultNode.hasSourceSection()) {
            return assignSourceSection(resultNode, parseNode);
        }
        return resultNode;
    }

    @SuppressWarnings("unchecked")
    private <T extends ParseResult> T assignSourceSection(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        if (resultNode.hasSourceSection() || parseNode == null) {
            return resultNode;
        }
        return wrapSourceSection(resultNode, parseNode);
    }

    private <T extends ParseResult> T wrapSourceSection(T resultNode, com.oracle.js.parser.ir.Node parseNode) {
        if (parseNode == null) {
            return resultNode;
        }
        return wrapSourceSection(resultNode, parseNode, 0);
    }

    @SuppressWarnings("unchecked")
    private <T extends ParseResult> T wrapSourceSection(T resultNode, com.oracle.js.parser.ir.Node parseNode, int tagMask) {
        int start = parseNode.getStart() - prologLength;
        int finish = parseNode.getFinish() - prologLength;
        int length = sourceLength;
        if (finish <= 0 || length <= start) {
            return ApplyTag.of(resultNode, tagMask, -1, -1);
        } else {
            start = Math.max(0, start);
            finish = Math.min(length, finish);
            return ApplyTag.of(resultNode, tagMask, start, finish - start);
        }
    }

    /**
     * Finalizes captured-scope storage after body translation has registered internal slots. The
     * resulting descriptor is used during emission; no slots may be added after this point.
     */
    private FrameDescriptor finalizeBlockFrameDescriptor(BlockEnvironment blockEnv) {
        JSFrameDescriptor logicalDescriptor = blockEnv.getBlockFrameDescriptor();
        return translationPass == null ? logicalDescriptor.toFrameDescriptor() : translationPass.canonicalizeFrame(logicalDescriptor);
    }

    private InternalSlotId makeUniqueTempVarNameForStatement(String prefix, int lineNumber) {
        InternalSlotId name = factory.createInternalSlotId(prefix, lineNumber);
        assert !environment.hasLocalVar(name);
        return name;
    }

    private final class EnvironmentCloseable implements AutoCloseable {
        private final Environment prevEnv = environment;
        private final Environment newEnv;
        private int wrappedInBlockScopeNode;

        EnvironmentCloseable(Environment newEnv) {
            this.newEnv = newEnv;
            environment = newEnv;
        }

        boolean hasBytecodeBlockScope() {
            return prevEnv != newEnv && newEnv instanceof BlockEnvironment blockEnv && !blockEnv.isFunctionBlock();
        }

        public ParseResult.Expr wrapBlockScope(ParseResult.Expr block) {
            if (prevEnv != newEnv && newEnv instanceof BlockEnvironment) {
                return wrapGetCompletionValue(wrapBlockScope((ParseResult.Void) block).asUndefinedExpr());
            }
            return block;
        }

        public ParseResult.Void wrapBlockScope(ParseResult.Void block) {
            if (prevEnv != newEnv) {
                wrappedInBlockScopeNode++;
                assert wrappedInBlockScopeNode == 1;
                if (newEnv instanceof BlockEnvironment blockEnv) {
                    JSFrameSlot[] bytecodeSlots = blockEnv.getBytecodeSlots();
                    if (blockEnv.hasScopeFrame()) {
                        FrameDescriptor blockFrameDescriptor = finalizeBlockFrameDescriptor(blockEnv);
                        return factory.createBlockScope(block, blockEnv.getCurrentBlockScopeSlot(), blockFrameDescriptor, blockEnv.getParentSlot(), blockEnv.isFunctionBlock(),
                                        blockEnv.capturesFunctionFrame(), blockEnv.getScopeLevel() > 1, bytecodeSlots);
                    } else if (bytecodeSlots.length != 0 && !blockEnv.isFunctionBlock()) {
                        return factory.createVirtualBlockScope(block, bytecodeSlots);
                    }
                }
            }
            return block;
        }

        @Override
        public void close() {
            assert environment == newEnv;
            environment = prevEnv;
        }
    }
}
