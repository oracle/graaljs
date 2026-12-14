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
package com.oracle.truffle.js.parser.env;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

import com.oracle.js.parser.ir.Scope;
import com.oracle.js.parser.ir.Symbol;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JSFrameDescriptor;
import com.oracle.truffle.js.nodes.JSFrameSlot;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ReadNode;
import com.oracle.truffle.js.nodes.RepeatableNode;
import com.oracle.truffle.js.nodes.access.EvalVariableNode;
import com.oracle.truffle.js.nodes.access.JSTargetableNode;
import com.oracle.truffle.js.nodes.access.JSWriteFrameSlotNode;
import com.oracle.truffle.js.nodes.access.ReadElementNode;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.access.WriteElementNode;
import com.oracle.truffle.js.nodes.access.WriteNode;
import com.oracle.truffle.js.nodes.access.WritePropertyNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.parser.BytecodeFactory;
import com.oracle.truffle.js.parser.ParseResult;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.objects.Null;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.Pair;

public abstract class Environment {

    private final Environment parent;
    private final FunctionEnvironment functionEnvironment;
    private final boolean strictMode;
    protected final NodeFactory factory;
    protected final JSContext context;
    protected final BytecodeFactory bytecodeFactory = BytecodeFactory.getDefaultInstance();

    public Environment(Environment parent, NodeFactory factory, JSContext context) {
        this(parent, factory, context, parent != null && parent.isStrictMode());
    }

    protected Environment(Environment parent, NodeFactory factory, JSContext context, boolean strictMode) {
        this.parent = parent;
        this.factory = factory;
        this.context = context;
        this.strictMode = strictMode;
        this.functionEnvironment = this instanceof FunctionEnvironment ? (FunctionEnvironment) this : (parent == null ? null : parent.functionEnvironment);
    }

    public JSFrameSlot declareLocalVar(Object name) {
        return function().declareLocalVar(name);
    }

    public boolean hasLocalVar(Object name) {
        return getFunctionFrameDescriptor().findFrameSlot(name) != null;
    }

    public VarRef findThisVar() {
        return findInternalSlot(FunctionEnvironment.THIS_SLOT_IDENTIFIER, true);
    }

    public void reserveThisSlot() {
        declareInternalSlot(FunctionEnvironment.THIS_SLOT_IDENTIFIER);
    }

    public VarRef findSuperVar() {
        assert !function().isGlobal();
        return findInternalSlot(FunctionEnvironment.SUPER_SLOT_IDENTIFIER);
    }

    public void reserveSuperSlot() {
        declareInternalSlot(FunctionEnvironment.SUPER_SLOT_IDENTIFIER);
    }

    public VarRef findArgumentsVar() {
        assert !function().isGlobal();
        return findInternalSlot(FunctionEnvironment.ARGUMENTS_SLOT_IDENTIFIER);
    }

    public void reserveArgumentsSlot() {
        declareInternalSlot(FunctionEnvironment.ARGUMENTS_SLOT_IDENTIFIER);
    }

    public VarRef findNewTargetVar() {
        assert !function().isGlobal();
        return findInternalSlot(FunctionEnvironment.NEW_TARGET_SLOT_IDENTIFIER);
    }

    public void reserveNewTargetSlot() {
        declareInternalSlot(FunctionEnvironment.NEW_TARGET_SLOT_IDENTIFIER);
    }

    public VarRef findAsyncContextVar() {
        // top-level-await uses async generators in global scope
        assert !function().isGlobal() || function().isAsyncGeneratorFunction();
        declareLocalVar(FunctionEnvironment.ASYNC_CONTEXT_SLOT_IDENTIFIER);
        return findInternalSlot(FunctionEnvironment.ASYNC_CONTEXT_SLOT_IDENTIFIER);
    }

    public VarRef findAsyncResultVar() {
        // top-level-await uses async generators in global scope
        assert !function().isGlobal() || function().isAsyncGeneratorFunction();
        declareLocalVar(FunctionEnvironment.ASYNC_RESULT_SLOT_IDENTIFIER);
        return findInternalSlot(FunctionEnvironment.ASYNC_RESULT_SLOT_IDENTIFIER);
    }

    public VarRef findYieldValueVar() {
        assert !function().isGlobal();
        declareLocalVar(FunctionEnvironment.YIELD_VALUE_SLOT_IDENTIFIER);
        return findInternalSlot(FunctionEnvironment.YIELD_VALUE_SLOT_IDENTIFIER);
    }

    public VarRef findDynamicScopeVar() {
        assert !function().isGlobal();
        return findInternalSlot(FunctionEnvironment.DYNAMIC_SCOPE_IDENTIFIER);
    }

    public void reserveDynamicScopeSlot() {
        assert !function().isGlobal();
        declareInternalSlot(FunctionEnvironment.DYNAMIC_SCOPE_IDENTIFIER);
    }

    public JSFrameSlot declareInternalSlot(@SuppressWarnings("unused") Object name) {
        throw unsupported();
    }

    public final JavaScriptNode createLocal(JSFrameSlot frameSlot, int frameLevel, int scopeLevel) {
        return factory.createReadFrameSlot(frameSlot, factory.createScopeFrame(frameLevel, scopeLevel, getBlockScopeSlot(frameLevel, scopeLevel)), false);
    }

    public final ParseResult.Expr emitLoadLocal(JSFrameSlot frameSlot, int frameLevel, int scopeLevel) {
        return bytecodeFactory.createReadFrameSlot(frameSlot, bytecodeFactory.createScopeFrame(frameLevel, scopeLevel, getBlockScopeSlot(frameLevel, scopeLevel)), false);
    }

    public final VarRef findInternalSlot(Object name) {
        return findInternalSlot(name, false, 0);
    }

    public final VarRef findInternalSlot(Object name, boolean allowDebug) {
        return findInternalSlot(name, allowDebug, 0);
    }

    protected final VarRef findInternalSlot(Object name, boolean allowDebug, int skippedFrames) {
        Environment current = this;
        int frameLevel = 0;
        int scopeLevel = 0;
        do {
            if (frameLevel >= skippedFrames) {
                int effectiveScopeLevel = scopeLevel;
                JSFrameSlot slot = current.findBlockFrameSlot(name);
                if (slot == null) {
                    slot = current.findFunctionFrameSlot(name);
                    effectiveScopeLevel += current.getScopeLevel();
                }
                if (slot != null) {
                    return new FrameSlotVarRef(slot, effectiveScopeLevel, frameLevel, name, current);
                }
            }

            if (current instanceof FunctionEnvironment) {
                frameLevel++;
                scopeLevel = 0;
            } else if (current instanceof BlockEnvironment && current.hasScopeFrame()) {
                scopeLevel++;
            } else if (current instanceof DebugEnvironment && name instanceof TruffleString nameStr) {
                if (allowDebug && ((DebugEnvironment) current).hasMember(nameStr)) {
                    return new DebugVarRef(nameStr, frameLevel);
                }
            }
            current = current.getParent();
        } while (current != null);

        return null;
    }

    /**
     * Like {@link Function#compose(Function)}, but allows the receiver function to be null.
     */
    static <T> Function<T, T> compose(Function<T, T> inner, Function<T, T> before) {
        Objects.requireNonNull(before);
        if (inner == null) {
            return before;
        }
        return inner.compose(before);
    }

    public final VarRef findLocalVar(TruffleString name) {
        return findVar(name, true, true, false, true, true, false);
    }

    public final VarRef findVar(TruffleString name, boolean skipWith) {
        return findVar(name, skipWith, skipWith, false, false, false, false);
    }

    public final VarRef findBlockScopedVar(TruffleString name) {
        return findVar(name, true, true, false, true, true, true);
    }

    public final VarRef findVar(TruffleString name, boolean skipWith, boolean skipEval, boolean skipBlockScoped, boolean skipGlobal, boolean skipMapped) {
        return findVar(name, skipWith, skipEval, skipBlockScoped, skipGlobal, skipMapped, false);
    }

    public final VarRef findVar(TruffleString name, boolean skipWith, boolean skipEval, boolean skipBlockScoped, boolean skipGlobal, boolean skipMapped, boolean skipVar) {
        Environment current = this;
        int frameLevel = 0;
        int scopeLevel = 0;
        Function<VarRef, VarRef> wrapClosure = null;
        do {
            if (current instanceof WithEnvironment) {
                if (!skipWith) {
                    wrapClosure = makeWithWrapClosure(wrapClosure, name, ((WithEnvironment) current).getWithVarIdentifier());
                }
                // with environments don't introduce any variables, skip lookup
            } else if (current instanceof GlobalEnvironment) {
                // We can distinguish 3 cases:
                // 1. HasLexicalDeclaration: statically resolved to lexical declaration (with TDZ).
                // 2. HasVarDeclaration: statically resolved to global object property.
                // Note: 1. and 2. mutually exclude each other (early SyntaxError).
                // 3. Undeclared global (external lexical declaration or global object property).
                // .. Dynamically resolved using lexical global scope and global object lookups.
                GlobalEnvironment globalEnv = (GlobalEnvironment) current;
                if (globalEnv.hasLexicalDeclaration(name)) {
                    return wrapIn(wrapClosure, new GlobalLexVarRef(name, globalEnv.hasConstDeclaration(name), globalEnv));
                } else if (!globalEnv.hasVarDeclaration(name)) {
                    wrapClosure = makeGlobalWrapClosure(wrapClosure, name);
                }
            } else if (current instanceof DebugEnvironment debugEnv) {
                if (debugEnv.hasMember(name)) {
                    wrapClosure = makeDebugWrapClosure(wrapClosure, name, frameLevel);
                } else {
                    wrapClosure = makeGlobalWrapClosure(wrapClosure, name);
                }
            } else {
                int effectiveScopeLevel = scopeLevel;
                JSFrameSlot slot = current.findBlockFrameSlot(name);
                if (slot == null) {
                    slot = current.findFunctionFrameSlot(name);
                    effectiveScopeLevel += current.getScopeLevel();
                }
                if (slot != null) {
                    if ((!skipBlockScoped || !(JSFrameUtil.isConst(slot) || JSFrameUtil.isLet(slot))) &&
                                    (!skipVar || (JSFrameUtil.isConst(slot) || JSFrameUtil.isLet(slot)))) {
                        VarRef varRef;
                        if (!skipMapped && isMappedArgumentsParameter(slot, current)) {
                            varRef = new MappedArgumentVarRef(slot, effectiveScopeLevel, frameLevel, name, current);
                        } else if (JSFrameUtil.isArguments(slot)) {
                            assert !current.function().isArrowFunction() && !current.function().isGlobal() && !current.function().isEval();
                            varRef = new ArgumentsVarRef(slot, effectiveScopeLevel, frameLevel, name, current);
                        } else {
                            assert frameLevel == 0 || JSFrameUtil.isClosedOver(slot) || (current.getScope() != null && current.getScope().hasNestedEval()) : slot;
                            varRef = new FrameSlotVarRef(slot, effectiveScopeLevel, frameLevel, name, current);
                        }
                        return wrapIn(wrapClosure, varRef);
                    }
                }

                if (!skipEval && current.function().isDynamicallyScoped() && current.findBlockFrameSlot(FunctionEnvironment.DYNAMIC_SCOPE_IDENTIFIER) != null) {
                    wrapClosure = makeEvalWrapClosure(wrapClosure, name, frameLevel, scopeLevel, current);
                }

                if (current instanceof FunctionEnvironment) {
                    FunctionEnvironment fnEnv = current.function();
                    if (fnEnv.isNamedFunctionExpression() && fnEnv.getFunctionName().equals(name)) {
                        return wrapIn(wrapClosure, new FunctionCalleeVarRef(frameLevel, name, current));
                    }

                    frameLevel++;
                    scopeLevel = 0;
                } else if (current instanceof BlockEnvironment && current.hasScopeFrame()) {
                    scopeLevel++;
                }
            }
            current = current.getParent();
        } while (current != null);

        if (skipGlobal) {
            return null;
        }

        return wrapIn(wrapClosure, new GlobalVarRef(name));
    }

    void ensureFrameLevelAvailable(int frameLevel) {
        int level = 0;
        for (FunctionEnvironment currentFunction = this.function(); currentFunction != null && level < frameLevel; currentFunction = currentFunction.getParentFunction(), level++) {
            currentFunction.setNeedsParentFrame(true);
        }
    }

    private Function<VarRef, VarRef> makeEvalWrapClosure(Function<VarRef, VarRef> wrapClosure, TruffleString name, int frameLevel, int scopeLevel, Environment current) {
        JSFrameSlot dynamicScopeSlot = Objects.requireNonNull(current.findBlockFrameSlot(FunctionEnvironment.DYNAMIC_SCOPE_IDENTIFIER));
        return compose(wrapClosure, wrappee -> {
            VarRef dynamicScopeRef = new FrameSlotVarRef(dynamicScopeSlot, scopeLevel, frameLevel, FunctionEnvironment.DYNAMIC_SCOPE_IDENTIFIER, current);
            return new WrappedEvalVarRef(name, wrappee, dynamicScopeRef);
        });
    }

    private Function<VarRef, VarRef> makeWithWrapClosure(Function<VarRef, VarRef> wrapClosure, TruffleString name, Object withVarName) {
        return compose(wrapClosure, wrappee -> {
            VarRef withObjVarRef = Objects.requireNonNull(findInternalSlot(withVarName));
            return new WrappedWithVarRef(name, wrappee, withObjVarRef);
        });
    }

    private Function<VarRef, VarRef> makeGlobalWrapClosure(Function<VarRef, VarRef> wrapClosure, TruffleString name) {
        return compose(wrapClosure, wrappee -> new WrappedGlobalVarRef(name, wrappee));
    }

    private Function<VarRef, VarRef> makeDebugWrapClosure(Function<VarRef, VarRef> wrapClosure, TruffleString name, int frameLevel) {
        return compose(wrapClosure, wrappee -> new WrappedDebugVarRef(name, wrappee, frameLevel));
    }

    private static VarRef wrapIn(Function<VarRef, VarRef> wrapClosure, VarRef wrappee) {
        if (wrapClosure != null) {
            return wrapClosure.apply(wrappee);
        }
        return wrappee;
    }

    public JSFrameSlot findBlockFrameSlot(@SuppressWarnings("unused") Object name) {
        return null;
    }

    public JSFrameSlot findFunctionFrameSlot(@SuppressWarnings("unused") Object name) {
        return null;
    }

    public JSFrameDescriptor getBlockFrameDescriptor() {
        throw unsupported();
    }

    private static boolean isMappedArgumentsParameter(JSFrameSlot slot, Environment current) {
        FunctionEnvironment function = current.function();
        return function.hasMappedParameters() && !function.isStrictMode() && function.hasSimpleParameterList() && JSFrameUtil.isParam(slot);
    }

    public final Environment getParent() {
        return parent;
    }

    public final FunctionEnvironment function() {
        return functionEnvironment;
    }

    public final Environment getParentAt(int frameLevel, int scopeLevel) {
        Environment current = this;
        int currentFrameLevel = 0;
        int currentScopeLevel = 0;
        do {
            if (currentFrameLevel == frameLevel && currentScopeLevel == scopeLevel) {
                return current;
            }
            if (current instanceof FunctionEnvironment) {
                currentFrameLevel++;
                currentScopeLevel = 0;
            } else if (current instanceof BlockEnvironment && current.hasScopeFrame()) {
                currentScopeLevel++;
            }
            current = current.getParent();
        } while (current != null);

        return null;
    }

    public VarRef createTempVar() {
        return createTempVar("tmp");
    }

    public VarRef createTempVar(String desc) {
        JSFrameSlot var = declareTempVar(desc);
        return findTempVar(var);
    }

    public VarRef findTempVar(JSFrameSlot frameSlot) {
        return new VarRef(frameSlot.getIdentifier()) {

            @Override
            public JSFrameSlot getFrameSlot() {
                return frameSlot;
            }

            @Override
            public JavaScriptNode createReadNode() {
                return factory.createReadCurrentFrameSlot(frameSlot);
            }

            @Override
            public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
                return factory.createWriteCurrentFrameSlot(frameSlot, rhs);
            }

            @Override
            public JavaScriptNode createDeleteNode() {
                throw Errors.shouldNotReachHere();
            }

            @Override
            public ParseResult.Expr emitRead() {
                return bytecodeFactory.createReadCurrentFrameSlot(frameSlot);
            }

            @Override
            public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
                return bytecodeFactory.createWriteCurrentFrameSlot(frameSlot, rhs);
            }

            @Override
            public ParseResult.Expr emitDelete() {
                throw Errors.shouldNotReachHere();
            }
        };
    }

    private JSFrameSlot declareTempVar(String prefix) {
        return declareLocalVar(factory.createInternalSlotId(prefix, getFunctionFrameDescriptor().getSize()));
    }

    public JSFrameDescriptor getFunctionFrameDescriptor() {
        return function().getFunctionFrameDescriptor();
    }

    public final boolean isStrictMode() {
        return strictMode;
    }

    public int getScopeLevel() {
        throw unsupported();
    }

    public boolean hasScopeFrame() {
        return false;
    }

    public Scope getScope() {
        return null;
    }

    private UnsupportedOperationException unsupported() {
        return new UnsupportedOperationException(getClass().getName());
    }

    public final JSFrameSlot getBlockScopeSlot(int frameLevel, int scopeLevel) {
        Environment current = this;
        for (int currentFrameLevel = frameLevel; currentFrameLevel > 0; currentFrameLevel--) {
            current = current.function().getParent();
        }
        int currentScopeLevel = scopeLevel;
        while (current != null) {
            if (current instanceof FunctionEnvironment) {
                assert currentScopeLevel == 0;
                return null;
            } else if (current instanceof BlockEnvironment && current.hasScopeFrame()) {
                if (currentScopeLevel == 0) {
                    return function().getBlockScopeSlot();
                }
                currentScopeLevel--;
            }
            current = current.getParent();
        }
        return null;
    }

    public JSFrameSlot getCurrentBlockScopeSlot() {
        return null;
    }

    public void addFrameSlotsFromSymbols(Iterable<com.oracle.js.parser.ir.Symbol> symbols) {
        addFrameSlotsFromSymbols(symbols, false, null);
    }

    public void addFrameSlotsFromSymbols(Iterable<com.oracle.js.parser.ir.Symbol> symbols, boolean onlyBlockScoped, Predicate<Symbol> filter) {
        for (com.oracle.js.parser.ir.Symbol symbol : symbols) {
            if (symbol.isBlockScoped() || (!onlyBlockScoped && symbol.isVar() && !symbol.isGlobal() && !symbol.isThis() && !symbol.isSuper() && !symbol.isNewTarget())) {
                if (symbol.isFunctionSelf()) {
                    // Function self reference is retrieved from arguments, no frame slot needed.
                    continue;
                }
                if (filter == null || filter.test(symbol)) {
                    addFrameSlotFromSymbol(symbol);
                }
            }
        }
    }

    public void addFrameSlotFromSymbol(Symbol symbol) {
        // Frame slot may already exist for simple parameters and "arguments".
        assert !getBlockFrameDescriptor().contains(symbol.getNameTS()) || this instanceof FunctionEnvironment : symbol;
        getBlockFrameDescriptor().findOrAddFrameSlot(symbol.getNameTS(), symbol.getFlags(), FrameSlotKind.Illegal);
    }

    public boolean isDynamicallyScoped() {
        return false;
    }

    /**
     * Environment chain contains a dynamic scope (eval or with) that may shadow variables.
     */
    public boolean isDynamicScopeContext() {
        return getParent() == null ? false : getParent().isDynamicScopeContext();
    }

    public Environment getVariableEnvironment() {
        return function().getVariableEnvironment();
    }

    public abstract static class VarRef {
        protected final Object name;

        protected VarRef(Object name) {
            assert name == null || JSFrameSlot.isAllowedIdentifierType(name) : name;
            this.name = name;
        }

        public abstract JavaScriptNode createReadNode();

        public abstract ParseResult.Expr emitRead();

        public ParseResult.Expr emitReadForCall() {
            return emitRead();
        }

        public ParseResult.Reference emitReference() {
            return null;
        }

        public abstract JavaScriptNode createWriteNode(JavaScriptNode rhs);

        public abstract ParseResult.Expr emitWrite(ParseResult.Expr rhs);

        public boolean isFunctionLocal() {
            return false;
        }

        public boolean isFrameVar() {
            return getFrameSlot() != null;
        }

        public boolean isGlobal() {
            return false;
        }

        public boolean isConst() {
            return false;
        }

        public JSFrameSlot getFrameSlot() {
            return null;
        }

        public TruffleString getName() {
            assert name instanceof TruffleString : name;
            return (TruffleString) name;
        }

        public abstract JavaScriptNode createDeleteNode();

        public abstract ParseResult.Expr emitDelete();

        public Pair<Supplier<JavaScriptNode>, UnaryOperator<JavaScriptNode>> createCompoundAssignNode() {
            return new Pair<>(this::createReadNode, this::createWriteNode);
        }

        public Pair<Supplier<ParseResult.Expr>, UnaryOperator<ParseResult.Expr>> emitCompoundAssign() {
            return new Pair<>(this::emitRead, this::emitWrite);
        }

        public VarRef withTDZCheck() {
            return withTDZCheck(true);
        }

        public VarRef withTDZCheck(@SuppressWarnings("unused") boolean checkTDZ) {
            return this;
        }

        public VarRef withRequired(@SuppressWarnings("unused") boolean required) {
            return this;
        }

        public boolean hasTDZCheck() {
            return false;
        }

        /**
         * Creates a TDZ check for this binding, or {@code null} if no check is needed.
         */
        public JavaScriptNode createTDZCheckNode() {
            return hasTDZCheck() ? createReadNode() : null;
        }

        public ParseResult.Expr emitTDZCheck() {
            return hasTDZCheck() ? emitRead() : null;
        }

        public boolean hasBeenDeclared() {
            JSFrameSlot frameSlot = getFrameSlot();
            return frameSlot != null && (frameSlot.hasBeenDeclared() || !JSFrameUtil.hasTemporalDeadZone(frameSlot));
        }

        public void setHasBeenDeclared(boolean declared) {
            JSFrameSlot frameSlot = getFrameSlot();
            if (frameSlot != null && frameSlot.hasBeenDeclared() != declared) {
                frameSlot.setHasBeenDeclared(declared);
            }
        }

        @Override
        public String toString() {
            return getClass().getSimpleName() + "(" + getName() + ")";
        }
    }

    public abstract class AbstractFrameVarRef extends VarRef {
        protected final int scopeLevel;
        protected final int frameLevel;
        protected final Environment resolvedEnv;

        public AbstractFrameVarRef(int scopeLevel, int frameLevel, Object name, Environment resolvedEnv) {
            super(name);
            this.scopeLevel = scopeLevel;
            this.frameLevel = frameLevel;
            this.resolvedEnv = resolvedEnv;
            ensureFrameLevelAvailable(frameLevel);
        }

        public int getScopeLevel() {
            return scopeLevel;
        }

        public int getFrameLevel() {
            return frameLevel;
        }

        @Override
        public boolean isFunctionLocal() {
            return frameLevel == 0;
        }

        @Override
        public boolean isGlobal() {
            return false;
        }

        @Override
        public JavaScriptNode createDeleteNode() {
            return factory.createConstantBoolean(false);
        }

        @Override
        public ParseResult.Expr emitDelete() {
            return bytecodeFactory.createConstantBoolean(false);
        }

        public ScopeFrameNode createScopeFrameNode() {
            return factory.createScopeFrame(frameLevel, getEffectiveScopeLevel(), getBlockScopeSlot());
        }

        public BytecodeFactory.LoadScopeFrame emitLoadScopeFrame() {
            return bytecodeFactory.createScopeFrame(frameLevel, getEffectiveScopeLevel(), getBlockScopeSlot());
        }

        public JSFrameSlot getBlockScopeSlot() {
            if (frameLevel != 0) {
                // block scope slot is only needed for function-local accesses
                return null;
            } else if (isInCurrentFunctionFrame()) {
                return null;
            }
            return resolvedEnv.getCurrentBlockScopeSlot();
        }

        private int getEffectiveScopeLevel() {
            if (isInCurrentFunctionFrame()) {
                return 0;
            }
            return scopeLevel;
        }

        protected boolean isInCurrentFunctionFrame() {
            return frameLevel == 0 && (scopeLevel == Environment.this.getScopeLevel());
        }
    }

    public class FrameSlotVarRef extends AbstractFrameVarRef {
        protected final JSFrameSlot frameSlot;
        private final boolean checkTDZ;

        public FrameSlotVarRef(JSFrameSlot frameSlot, int scopeLevel, int frameLevel, Object name, Environment current) {
            this(frameSlot, scopeLevel, frameLevel, name, current, JSFrameUtil.needsTemporalDeadZoneCheck(frameSlot, frameLevel));
        }

        public FrameSlotVarRef(JSFrameSlot frameSlot, int scopeLevel, int frameLevel, Object name, Environment current, boolean checkTDZ) {
            super(scopeLevel, frameLevel, name, current);
            this.frameSlot = frameSlot;
            this.checkTDZ = checkTDZ;
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return frameSlot;
        }

        @Override
        public boolean isConst() {
            return JSFrameUtil.isConst(frameSlot);
        }

        @Override
        public JavaScriptNode createReadNode() {
            JavaScriptNode readNode = factory.createReadFrameSlot(frameSlot, createScopeFrameNode(), checkTDZ);
            if (JSFrameUtil.isImportBinding(frameSlot)) {
                return factory.createReadImportBinding(readNode);
            }
            return readNode;
        }

        @Override
        public JavaScriptNode createTDZCheckNode() {
            return checkTDZ ? factory.createReadFrameSlot(frameSlot, createScopeFrameNode(), true) : null;
        }

        @Override
        public ParseResult.Expr emitTDZCheck() {
            return checkTDZ ? bytecodeFactory.createReadFrameSlot(frameSlot, emitLoadScopeFrame(), true) : null;
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            return factory.createWriteFrameSlot(frameSlot, createScopeFrameNode(), rhs, checkTDZ);
        }

        @Override
        public VarRef withTDZCheck(@SuppressWarnings("hiding") boolean checkTDZ) {
            if (this.checkTDZ == checkTDZ || !JSFrameUtil.hasTemporalDeadZone(frameSlot)) {
                return this;
            }
            return new FrameSlotVarRef(frameSlot, scopeLevel, frameLevel, name, resolvedEnv, checkTDZ);
        }

        @Override
        public ParseResult.Expr emitRead() {
            ParseResult.Expr readNode = bytecodeFactory.createReadFrameSlot(frameSlot, emitLoadScopeFrame(), checkTDZ);
            if (JSFrameUtil.isImportBinding(frameSlot)) {
                return bytecodeFactory.createReadImportBinding(readNode);
            }
            return readNode;
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteFrameSlot(frameSlot, emitLoadScopeFrame(), rhs, checkTDZ);
        }

        @Override
        public boolean hasTDZCheck() {
            return checkTDZ;
        }
    }

    private abstract class AbstractArgumentsVarRef extends AbstractFrameVarRef {
        AbstractArgumentsVarRef(int scopeLevel, int frameLevel, TruffleString name, Environment current) {
            super(scopeLevel, frameLevel, name, current);
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return null;
        }
    }

    private final class FunctionCalleeVarRef extends AbstractArgumentsVarRef {
        FunctionCalleeVarRef(int frameLevel, TruffleString name, Environment current) {
            super(0, frameLevel, name, current);
        }

        @Override
        public JavaScriptNode createReadNode() {
            return factory.createAccessCallee(frameLevel);
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            return factory.createWriteConstantVariable(rhs, isStrictMode(), getName());
        }

        @Override
        public ParseResult.Expr emitRead() {
            return bytecodeFactory.createAccessCallee(frameLevel);
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteConstantVariable(rhs, isStrictMode(), getName());
        }
    }

    private final class ArgumentsVarRef extends AbstractArgumentsVarRef {
        private final JSFrameSlot frameSlot;

        ArgumentsVarRef(JSFrameSlot frameSlot, int scopeLevel, int frameLevel, TruffleString name, Environment current) {
            super(scopeLevel, frameLevel, name, current);
            this.frameSlot = frameSlot;
        }

        @Override
        public JavaScriptNode createReadNode() {
            JavaScriptNode argumentsVarNode = factory.createReadFrameSlot(frameSlot, createScopeFrameNode());
            if (function().isDirectArgumentsAccess()) {
                FunctionEnvironment currentFunction = resolvedEnv.function();
                // Direct arguments access is only enabled for functions with no formal parameters.
                JavaScriptNode createArgumentsObjectNode = factory.createArgumentsObjectNode(context, isStrictMode(), currentFunction.getLeadingArgumentCount(), 0);
                JavaScriptNode writeNode = factory.createWriteFrameSlot(frameSlot, createScopeFrameNode(), createArgumentsObjectNode);
                return factory.createAccessArgumentsArrayDirectly(writeNode, argumentsVarNode, currentFunction.getLeadingArgumentCount());
            } else {
                return argumentsVarNode;
            }
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            assert !resolvedEnv.function().isDirectArgumentsAccess();
            return factory.createWriteFrameSlot(frameSlot, createScopeFrameNode(), rhs);
        }

        @Override
        public ParseResult.Expr emitRead() {
            return bytecodeFactory.createReadFrameSlot(frameSlot, emitLoadScopeFrame());
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteFrameSlot(frameSlot, emitLoadScopeFrame(), rhs);
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return frameSlot;
        }
    }

    public class MappedArgumentVarRef extends AbstractArgumentsVarRef {
        private final JSFrameSlot frameSlot;
        private final int parameterIndex;

        public MappedArgumentVarRef(JSFrameSlot frameSlot, int scopeLevel, int frameLevel, TruffleString name, Environment current) {
            super(scopeLevel, frameLevel, name, current);
            assert !JSFrameUtil.hasTemporalDeadZone(frameSlot);
            assert current.function().hasSimpleParameterList();
            assert !current.function().isDirectArgumentsAccess();
            assert frameSlot.getMappedParameterIndex() != -1;
            this.frameSlot = frameSlot;
            this.parameterIndex = frameSlot.getMappedParameterIndex();
        }

        private VarRef findArgumentsObject() {
            return findInternalSlot(FunctionEnvironment.ARGUMENTS_SLOT_IDENTIFIER, false, getFrameLevel());
        }

        @Override
        public JavaScriptNode createReadNode() {
            VarRef argumentsObject = findArgumentsObject();
            ReadElementNode readArgumentsObjectElement = factory.createReadElementNode(context, argumentsObject.createReadNode(), factory.createConstantInteger(parameterIndex));
            JavaScriptNode readUnconnectedArgument = factory.createReadFrameSlot(frameSlot, createScopeFrameNode());
            return factory.createGuardDisconnectedArgumentRead(parameterIndex, readArgumentsObjectElement, argumentsObject.createReadNode(), readUnconnectedArgument, frameSlot);
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            VarRef argumentsObject = findArgumentsObject();
            WriteElementNode writeArgumentsObjectElement = factory.createWriteElementNode(argumentsObject.createReadNode(), factory.createConstantInteger(parameterIndex), null, context, false);
            JSWriteFrameSlotNode writeUnconnectedArgument = factory.createWriteFrameSlot(frameSlot, createScopeFrameNode(), null);
            return factory.createGuardDisconnectedArgumentWrite(parameterIndex, writeArgumentsObjectElement, argumentsObject.createReadNode(), rhs, writeUnconnectedArgument, frameSlot);
        }

        @Override
        public ParseResult.Expr emitRead() {
            VarRef argumentsObject = findArgumentsObject();
            return bytecodeFactory.createGuardDisconnectedArgumentRead(parameterIndex, argumentsObject.emitRead(), frameSlot, emitLoadScopeFrame());
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            VarRef argumentsObject = findArgumentsObject();
            return bytecodeFactory.createGuardDisconnectedArgumentWrite(parameterIndex, argumentsObject.emitRead(), rhs, frameSlot, emitLoadScopeFrame());
        }
    }

    public class GlobalVarRef extends VarRef {
        private final boolean required;

        public GlobalVarRef(TruffleString name) {
            this(name, true);
        }

        private GlobalVarRef(TruffleString name, boolean required) {
            super(name);
            assert !Null.NAME.equals(name);
            this.required = required;
        }

        @Override
        public JavaScriptNode createReadNode() {
            if (name.equals(Undefined.NAME)) {
                return factory.createConstantUndefined();
            }

            if (!required) {
                return factory.createReadProperty(context, factory.createGlobalObject(), getName());
            }

            return factory.createReadGlobalProperty(context, getName());
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            return factory.createWriteProperty(factory.createGlobalObject(), getName(), rhs, context, isStrictMode(), isGlobal(), required);
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return null;
        }

        @Override
        public boolean isGlobal() {
            return true;
        }

        @Override
        public JavaScriptNode createDeleteNode() {
            JavaScriptNode element = factory.createConstantString(getName());
            JavaScriptNode object = factory.createGlobalObject();
            return factory.createDeleteProperty(object, element, isStrictMode());
        }

        @Override
        public VarRef withRequired(@SuppressWarnings("hiding") boolean required) {
            if (this.required != required) {
                return new GlobalVarRef(getName(), required);
            }
            return this;
        }

        @Override
        public ParseResult.Expr emitRead() {
            if (name.equals(Undefined.NAME)) {
                return bytecodeFactory.createConstantUndefined();
            }
            return bytecodeFactory.createReadGlobalProperty(context, getName(), required);
        }

        @Override
        public ParseResult.Expr emitReadForCall() {
            if (name.equals(Undefined.NAME)) {
                return bytecodeFactory.createConstantUndefined();
            }
            return bytecodeFactory.createReadGlobalPropertyForCall(context, getName(), required);
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteGlobalProperty(getName(), rhs, isStrictMode(), required);
        }

        @Override
        public ParseResult.Expr emitDelete() {
            return bytecodeFactory.createDeleteProperty(bytecodeFactory.createGlobalObject(), bytecodeFactory.createConstantString(getName()), isStrictMode());
        }
    }

    public class GlobalLexVarRef extends VarRef {
        private final boolean isConst;
        private final boolean required;
        private final boolean checkTDZ;
        private final GlobalEnvironment globalEnv;

        public GlobalLexVarRef(TruffleString name, boolean isConst, GlobalEnvironment globalEnv) {
            this(name, isConst, globalEnv, true, false);
        }

        private GlobalLexVarRef(Object name, boolean isConst, GlobalEnvironment globalEnv, boolean required, boolean checkTDZ) {
            super(name);
            assert name instanceof TruffleString nameStr && !nameStr.equals(Null.NAME) && !GlobalEnvironment.isGlobalObjectConstant(nameStr) : name;
            this.isConst = isConst;
            this.required = required;
            this.checkTDZ = checkTDZ;
            this.globalEnv = globalEnv;
        }

        @Override
        public JavaScriptNode createReadNode() {
            if (!required) {
                JavaScriptNode globalScope = factory.createGlobalScopeTDZCheck(context, getName(), checkTDZ);
                return factory.createReadProperty(context, globalScope, getName());
            }
            return factory.createReadLexicalGlobal(getName(), checkTDZ, context);
        }

        @Override
        public JavaScriptNode createTDZCheckNode() {
            return checkTDZ ? factory.createGlobalScopeTDZCheck(context, getName(), true) : null;
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            return factory.createWriteLexicalGlobal(getName(), rhs, checkTDZ, context, required);
        }

        @Override
        public boolean isFunctionLocal() {
            return function().isGlobal();
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return null;
        }

        @Override
        public boolean isGlobal() {
            return true;
        }

        @Override
        public boolean isConst() {
            return isConst;
        }

        @Override
        public JavaScriptNode createDeleteNode() {
            JavaScriptNode element = factory.createConstantString(getName());
            JavaScriptNode object = factory.createGlobalScope(context);
            return factory.createDeleteProperty(object, element, isStrictMode());
        }

        @Override
        public VarRef withRequired(@SuppressWarnings("hiding") boolean required) {
            if (this.required != required) {
                return new GlobalLexVarRef(name, isConst, globalEnv, required, checkTDZ);
            }
            return this;
        }

        @Override
        public VarRef withTDZCheck(@SuppressWarnings("hiding") boolean checkTDZ) {
            if (this.checkTDZ != checkTDZ) {
                return new GlobalLexVarRef(name, isConst, globalEnv, required, checkTDZ);
            }
            return this;
        }

        @Override
        public boolean hasTDZCheck() {
            return checkTDZ;
        }

        @Override
        public boolean hasBeenDeclared() {
            return globalEnv.hasBeenDeclared((TruffleString) name);
        }

        @Override
        public void setHasBeenDeclared(boolean declared) {
            globalEnv.setHasBeenDeclared((TruffleString) name, declared);
        }

        @Override
        public ParseResult.Expr emitRead() {
            return bytecodeFactory.createReadLexicalGlobal(getName(), checkTDZ, required);
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteLexicalGlobal(getName(), rhs, checkTDZ, required);
        }

        @Override
        public ParseResult.Expr emitDelete() {
            return bytecodeFactory.createConstantBoolean(false);
        }
    }

    public abstract class WrappedVarRef extends VarRef {
        protected final VarRef wrappee;

        protected WrappedVarRef(Object name, VarRef wrappee) {
            super(name);
            this.wrappee = wrappee;
        }

        @Override
        public JavaScriptNode createReadNode() {
            JavaScriptNode delegateNode = wrappee.createReadNode();
            assert delegateNode instanceof ReadNode || delegateNode instanceof RepeatableNode : delegateNode;
            JSTargetableNode scopeAccessNode = factory.createReadProperty(context, null, getName());
            return createAccessWrapperNode(delegateNode, scopeAccessNode);
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            JavaScriptNode delegateNode = createWriteDelegate(rhs);
            assert delegateNode instanceof WriteNode : delegateNode;
            JSTargetableNode scopeAccessNode = factory.createWriteProperty(null, getName(), null, context, isStrictMode());
            return createAccessWrapperNode(delegateNode, scopeAccessNode);
        }

        protected final JavaScriptNode createWriteDelegate(JavaScriptNode rhs) {
            if (wrappee.isConst()) {
                JavaScriptNode tdzCheck = wrappee.createTDZCheckNode();
                return factory.createWriteConstantVariable(rhs, true, getName(), tdzCheck);
            }
            return wrappee.createWriteNode(rhs);
        }

        protected final ParseResult.Expr emitWriteDelegate(ParseResult.Expr rhs) {
            if (wrappee.isConst()) {
                ParseResult.Expr tdzCheck = wrappee.emitTDZCheck();
                ParseResult.Expr rhsWithTDZCheck = tdzCheck != null ? rhs.andThen(tdzCheck) : rhs;
                return bytecodeFactory.createWriteConstantVariable(rhsWithTDZCheck, true, getName());
            }
            return wrappee.emitWrite(rhs);
        }

        @Override
        public JavaScriptNode createDeleteNode() {
            JavaScriptNode delegateNode = wrappee.createDeleteNode();
            JSTargetableNode scopeAccessNode = factory.createDeleteProperty(null, factory.createConstantString(getName()), isStrictMode());
            return createAccessWrapperNode(delegateNode, scopeAccessNode);
        }

        protected abstract JavaScriptNode createAccessWrapperNode(JavaScriptNode delegateNode, JSTargetableNode scopeAccessNode);

        @Override
        public boolean isFunctionLocal() {
            return wrappee.isFunctionLocal();
        }

        @Override
        public JSFrameSlot getFrameSlot() {
            return null;
        }

        @Override
        public boolean isGlobal() {
            return wrappee.isGlobal();
        }

        public VarRef getWrappee() {
            return wrappee;
        }

        @Override
        public boolean hasTDZCheck() {
            return wrappee.hasTDZCheck();
        }
    }

    class WrappedGlobalVarRef extends WrappedVarRef {

        WrappedGlobalVarRef(Object name, VarRef wrappee) {
            super(name, wrappee);
        }

        @Override
        public VarRef withTDZCheck(boolean withTDZCheck) {
            return new WrappedGlobalVarRef(name, wrappee.withTDZCheck(withTDZCheck));
        }

        @Override
        public VarRef withRequired(boolean required) {
            return new WrappedGlobalVarRef(name, wrappee.withRequired(required));
        }

        @Override
        protected JavaScriptNode createAccessWrapperNode(JavaScriptNode delegateNode, JSTargetableNode scopeAccessNode) {
            JavaScriptNode globalScope = factory.createGlobalScope(context);
            return factory.createGlobalVarWrapper(getName(), delegateNode, globalScope, scopeAccessNode);
        }

        @Override
        public ParseResult.Expr emitRead() {
            ParseResult.Expr wrappeeRead = wrappee.emitRead();
            return b -> {
                b.beginConditional();
                b.emitHasLexicalGlobalBinding(getName());
                b.emitGetLexicalGlobalBinding(getName(), true, hasTDZCheck());
                wrappeeRead.accept(b);
                b.endConditional();
            };
        }

        @Override
        public ParseResult.Expr emitReadForCall() {
            ParseResult.Expr wrappeeRead = wrappee.emitReadForCall();
            return b -> {
                b.beginConditional();
                b.emitHasLexicalGlobalBinding(getName());
                b.emitGetLexicalGlobalBinding(getName(), true, hasTDZCheck());
                wrappeeRead.accept(b);
                b.endConditional();
            };
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            ParseResult.Expr lexicalExistsBeforeRhs = b -> {
                b.beginHasProperty(getName());
                b.emitGetGlobalScope();
                b.endHasProperty();
            };
            ParseResult.Expr lexicalWrite = bytecodeFactory.createCheckedWriteLexicalGlobal(getName(), rhs, true);
            ParseResult.Expr wrappeeWrite = wrappee.emitWrite(rhs);
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginConditional();
                    lexicalExistsBeforeRhs.accept(b);
                    lexicalWrite.accept(b);
                    wrappeeWrite.accept(b);
                    b.endConditional();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginIfThenElse();
                    lexicalExistsBeforeRhs.accept(b);
                    lexicalWrite.acceptVoid(b);
                    wrappeeWrite.acceptVoid(b);
                    b.endIfThenElse();
                }
            };
        }

        @Override
        public ParseResult.Expr emitDelete() {
            ParseResult.Expr wrappeeDelete = wrappee.emitDelete();
            return b -> {
                b.beginConditional();
                b.emitHasLexicalGlobalBinding(getName());
                bytecodeFactory.createConstantBoolean(false).accept(b);
                wrappeeDelete.accept(b);
                b.endConditional();
            };
        }
    }

    class WrappedEvalVarRef extends WrappedVarRef {
        private final VarRef dynamicScopeRef;

        WrappedEvalVarRef(Object name, VarRef wrappee, VarRef dynamicScopeRef) {
            super(name, wrappee);
            this.dynamicScopeRef = dynamicScopeRef;
        }

        @Override
        public VarRef withTDZCheck(boolean withTDZCheck) {
            return new WrappedEvalVarRef(name, wrappee.withTDZCheck(withTDZCheck), dynamicScopeRef);
        }

        @Override
        public VarRef withRequired(boolean required) {
            return new WrappedEvalVarRef(name, wrappee.withRequired(required), dynamicScopeRef);
        }

        @Override
        protected JSTargetableNode createAccessWrapperNode(JavaScriptNode delegateNode, JSTargetableNode scopeAccessNode) {
            JavaScriptNode dynamicScopeNode = dynamicScopeRef.createReadNode();
            return new EvalVariableNode(context, getName(), delegateNode, dynamicScopeNode, scopeAccessNode);
        }

        private void emitIsNotShadowedByEval(JSBytecodeRootNodeGen.Builder b) {
            // IsUndefined and Not both produce booleans; no truthiness conversion is needed.
            b.beginPrimitiveBoolOr();
            b.beginIsUndefined();
            dynamicScopeRef.emitRead().accept(b);
            b.endIsUndefined();
            b.beginNot();
            b.beginHasProperty(getName());
            dynamicScopeRef.emitRead().accept(b);
            b.endHasProperty();
            b.endNot();
            b.endPrimitiveBoolOr();
        }

        @Override
        public ParseResult.Expr emitRead() {
            ParseResult.Expr wrappeeRead = wrappee.emitRead();
            return b -> {
                b.beginConditional();
                // if (dynamicScope === undefined || !HasProperty(dynamicScope, name))
                emitIsNotShadowedByEval(b);
                // then
                wrappeeRead.accept(b);
                // else
                b.beginGetProperty(getName());
                dynamicScopeRef.emitRead().accept(b);
                b.endGetProperty();
                b.endConditional();
            };
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            ParseResult.Expr wrappeeWrite = emitWriteDelegate(rhs);
            return b -> {
                b.beginConditional();
                // if (dynamicScope === undefined || !HasProperty(dynamicScope, name))
                emitIsNotShadowedByEval(b);
                // then
                wrappeeWrite.accept(b);
                // else
                b.beginSetProperty(getName(), isStrictMode());
                dynamicScopeRef.emitRead().accept(b);
                rhs.accept(b);
                b.endSetProperty();
                b.endConditional();
            };
        }

        @Override
        public ParseResult.Expr emitDelete() {
            ParseResult.Expr wrappeeDelete = wrappee.emitDelete();
            return b -> {
                b.beginConditional();
                // if (dynamicScope === undefined || !HasProperty(dynamicScope, name))
                emitIsNotShadowedByEval(b);
                // then
                wrappeeDelete.accept(b);
                // else
                b.beginDeleteFixedProperty(getName(), isStrictMode());
                dynamicScopeRef.emitRead().accept(b);
                b.endDeleteFixedProperty();
                b.endConditional();
            };
        }
    }

    class WrappedWithVarRef extends WrappedVarRef {
        private final VarRef withObjVarRef;

        WrappedWithVarRef(Object name, VarRef wrappee, VarRef withObjVarRef) {
            super(name, wrappee);
            this.withObjVarRef = withObjVarRef;
        }

        @Override
        public VarRef withTDZCheck(boolean withTDZCheck) {
            return new WrappedWithVarRef(name, wrappee.withTDZCheck(withTDZCheck), withObjVarRef);
        }

        @Override
        public VarRef withRequired(boolean required) {
            return new WrappedWithVarRef(name, wrappee.withRequired(required), withObjVarRef);
        }

        @Override
        protected JavaScriptNode createAccessWrapperNode(JavaScriptNode delegateNode, JSTargetableNode withAccessNode) {
            JavaScriptNode withTarget = factory.createWithTarget(context, getName(), withObjVarRef.createReadNode());
            return factory.createWithVarWrapper(context, getName(), isStrictMode(), withTarget, withAccessNode, delegateNode);
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            JavaScriptNode delegateNode = createWriteDelegate(rhs);
            assert delegateNode instanceof WriteNode : delegateNode;
            JSTargetableNode withAccessNode = factory.createWriteProperty(null, getName(), null, context, isStrictMode(), false, true);
            return createAccessWrapperNode(delegateNode, withAccessNode);
        }

        @Override
        public ParseResult.Expr emitRead() {
            VarRef withTargetTempVar = Environment.this.createTempVar();
            return withTargetTempVar.emitWrite(emitWithTarget()).andThen(emitReadResolved(withTargetTempVar, wrappee.emitRead()));
        }

        @Override
        public ParseResult.Reference emitReference() {
            return new ParseResult.Reference(emitWithTarget(), receiver -> emitReadResolved(receiver, wrappee.emitRead()));
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            VarRef withTargetTempVar = Environment.this.createTempVar();
            VarRef rhsTempVar = Environment.this.createTempVar();
            // The fallback may resolve another dynamic scope, so leave its RHS unevaluated.
            ParseResult.Expr defaultWrite = emitWriteDelegate(rhs);
            return emitWriteResolved(withTargetTempVar, true, rhs, rhsTempVar, defaultWrite);
        }

        @Override
        public ParseResult.Expr emitDelete() {
            VarRef withTargetTempVar = Environment.this.createTempVar();
            return withTargetTempVar.emitWrite(emitWithTarget()).andThen(emitDeleteResolved(withTargetTempVar, wrappee.emitDelete()));
        }

        @Override
        public Pair<Supplier<ParseResult.Expr>, UnaryOperator<ParseResult.Expr>> emitCompoundAssign() {
            VarRef withTargetTempVar = Environment.this.createTempVar();
            Pair<Supplier<ParseResult.Expr>, UnaryOperator<ParseResult.Expr>> suppliers = wrappee.emitCompoundAssign();
            Supplier<ParseResult.Expr> innerReadSupplier = suppliers.getFirst();
            UnaryOperator<ParseResult.Expr> innerWriteSupplier = suppliers.getSecond();
            Supplier<ParseResult.Expr> readSupplier = () -> withTargetTempVar.emitWrite(emitWithTarget()).andThen(emitReadResolved(withTargetTempVar, innerReadSupplier.get()));
            UnaryOperator<ParseResult.Expr> writeSupplier = (rhs) -> {
                VarRef rhsTempVar = Environment.this.createTempVar();
                ParseResult.Expr defaultWrite = wrappee.isConst()
                                ? emitWriteDelegate(rhsTempVar.emitRead())
                                : innerWriteSupplier.apply(rhsTempVar.emitRead());
                return emitWriteResolved(withTargetTempVar, false, rhs, rhsTempVar, defaultWrite);
            };
            return new Pair<>(readSupplier, writeSupplier);
        }

        @Override
        public Pair<Supplier<JavaScriptNode>, UnaryOperator<JavaScriptNode>> createCompoundAssignNode() {
            // Use temp var to ensure unscopables check is evaluated only once.
            VarRef withTargetTempVar = Environment.this.createTempVar();
            Pair<Supplier<JavaScriptNode>, UnaryOperator<JavaScriptNode>> suppliers = wrappee.createCompoundAssignNode();
            Supplier<JavaScriptNode> innerReadSupplier = suppliers.getFirst();
            UnaryOperator<JavaScriptNode> innerWriteSupplier = wrappee.isConst() ? this::createWriteDelegate : suppliers.getSecond();
            Supplier<JavaScriptNode> readSupplier = () -> {
                JavaScriptNode withTarget = withTargetTempVar.createReadNode();
                JSTargetableNode readWithProperty = factory.createReadProperty(context, null, getName());
                return factory.createWithVarWrapper(context, getName(), isStrictMode(), withTarget, readWithProperty, innerReadSupplier.get());
            };
            UnaryOperator<JavaScriptNode> writeSupplier = (rhs) -> {
                JavaScriptNode withTarget = withTargetTempVar.createWriteNode(factory.createWithTarget(context, getName(), withObjVarRef.createReadNode()));
                WritePropertyNode writeWithProperty = factory.createWriteProperty(null, getName(), null, context, isStrictMode(), false, true);
                return factory.createWithVarWrapper(context, getName(), isStrictMode(), withTarget, writeWithProperty, innerWriteSupplier.apply(rhs));
            };
            return new Pair<>(readSupplier, writeSupplier);
        }

        private ParseResult.Expr emitWithTarget() {
            return bytecodeFactory.createWithTarget(getName(), withObjVarRef.emitRead());
        }

        private ParseResult.Expr emitReadResolved(VarRef withTargetTempVar, ParseResult.Expr defaultRead) {
            return emitReadResolved(withTargetTempVar.emitRead(), defaultRead);
        }

        private ParseResult.Expr emitReadResolved(ParseResult.Expr withTarget, ParseResult.Expr defaultRead) {
            ParseResult.Expr missingBinding = isStrictMode() ? createMissingWithBindingReferenceError() : bytecodeFactory.createConstantUndefined();
            return b -> {
                b.beginConditional();
                b.beginIsUndefined();
                withTarget.accept(b);
                b.endIsUndefined();
                defaultRead.accept(b);
                if (context.isOptionNashornCompatibilityMode()) {
                    b.beginGetProperty(getName());
                    withTarget.accept(b);
                    b.endGetProperty();
                } else {
                    b.beginConditional();
                    b.beginHasProperty(getName());
                    withTarget.accept(b);
                    b.endHasProperty();
                    b.beginGetProperty(getName());
                    withTarget.accept(b);
                    b.endGetProperty();
                    missingBinding.accept(b);
                    b.endConditional();
                }
                b.endConditional();
            };
        }

        private ParseResult.Expr emitDeleteResolved(VarRef withTargetTempVar, ParseResult.Expr defaultDelete) {
            return b -> {
                b.beginConditional();
                b.beginIsUndefined();
                withTargetTempVar.emitRead().accept(b);
                b.endIsUndefined();
                defaultDelete.accept(b);
                b.beginDeleteFixedProperty(getName(), isStrictMode());
                withTargetTempVar.emitRead().accept(b);
                b.endDeleteFixedProperty();
                b.endConditional();
            };
        }

        private ParseResult.Expr emitWriteResolved(VarRef withTargetTempVar, boolean initializeWithTarget, ParseResult.Expr rhs, VarRef rhsTempVar, ParseResult.Expr defaultWrite) {
            ParseResult.Expr missingBinding = createMissingWithBindingReferenceError();
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginBlock();
                    if (initializeWithTarget) {
                        withTargetTempVar.emitWrite(emitWithTarget()).acceptVoid(b);
                    } else {
                        rhsTempVar.emitWrite(rhs).acceptVoid(b);
                    }

                    b.beginConditional();
                    b.beginIsUndefined();
                    withTargetTempVar.emitRead().accept(b);
                    b.endIsUndefined();
                    defaultWrite.accept(b);
                    b.beginBlock();
                    if (initializeWithTarget) {
                        rhsTempVar.emitWrite(rhs).acceptVoid(b);
                    }
                    if (isStrictMode()) {
                        b.beginConditional();
                        b.beginHasProperty(getName());
                        withTargetTempVar.emitRead().accept(b);
                        b.endHasProperty();
                        b.beginSetProperty(getName(), true);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        missingBinding.accept(b);
                        b.endConditional();
                    } else {
                        b.beginConditional();
                        b.beginHasProperty(getName());
                        withTargetTempVar.emitRead().accept(b);
                        b.endHasProperty();
                        b.beginSetProperty(getName(), false);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        b.beginSetProperty(getName(), false);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        b.endConditional();
                    }
                    b.endBlock();
                    b.endConditional();
                    b.endBlock();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginBlock();
                    if (initializeWithTarget) {
                        withTargetTempVar.emitWrite(emitWithTarget()).acceptVoid(b);
                    } else {
                        rhsTempVar.emitWrite(rhs).acceptVoid(b);
                    }

                    b.beginIfThenElse();
                    b.beginIsUndefined();
                    withTargetTempVar.emitRead().accept(b);
                    b.endIsUndefined();
                    defaultWrite.acceptVoid(b);
                    b.beginBlock();
                    if (initializeWithTarget) {
                        rhsTempVar.emitWrite(rhs).acceptVoid(b);
                    }
                    if (isStrictMode()) {
                        b.beginIfThenElse();
                        b.beginHasProperty(getName());
                        withTargetTempVar.emitRead().accept(b);
                        b.endHasProperty();
                        b.beginSetProperty(getName(), true);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        missingBinding.acceptVoid(b);
                        b.endIfThenElse();
                    } else {
                        b.beginIfThenElse();
                        b.beginHasProperty(getName());
                        withTargetTempVar.emitRead().accept(b);
                        b.endHasProperty();
                        b.beginSetProperty(getName(), false);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        b.beginSetProperty(getName(), false);
                        withTargetTempVar.emitRead().accept(b);
                        rhsTempVar.emitRead().accept(b);
                        b.endSetProperty();
                        b.endIfThenElse();
                    }
                    b.endBlock();
                    b.endIfThenElse();
                    b.endBlock();
                }
            };
        }

        private ParseResult.Expr createMissingWithBindingReferenceError() {
            return bytecodeFactory.createThrowError(JSErrorType.ReferenceError, getName().toJavaStringUncached() + " is not defined");
        }
    }

    class DebugVarRef extends VarRef {
        private final int frameLevel;

        DebugVarRef(TruffleString name, int frameLevel) {
            super(name);
            this.frameLevel = frameLevel;
            ensureFrameLevelAvailable(frameLevel);
        }

        @Override
        public JavaScriptNode createReadNode() {
            JavaScriptNode debugScope = factory.createDebugScope(context, factory.createAccessCallee(frameLevel - 1));
            return factory.createDebugVarWrapper(getName(), factory.createConstantUndefined(), debugScope, factory.createReadProperty(context, null, getName()));
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            return factory.createWriteConstantVariable(rhs, isStrictMode(), getName());
        }

        @Override
        public JavaScriptNode createDeleteNode() {
            return factory.createConstantBoolean(false);
        }

        @Override
        public ParseResult.Expr emitRead() {
            return emitDebugRead(getName(), frameLevel, bytecodeFactory.createConstantUndefined());
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            return bytecodeFactory.createWriteConstantVariable(rhs, isStrictMode(), getName());
        }

        @Override
        public ParseResult.Expr emitDelete() {
            return bytecodeFactory.createConstantBoolean(false);
        }

    }

    class WrappedDebugVarRef extends WrappedVarRef {
        private final int frameLevel;

        WrappedDebugVarRef(Object name, VarRef wrappee, int frameLevel) {
            super(name, wrappee);
            this.frameLevel = frameLevel;
            ensureFrameLevelAvailable(frameLevel);
        }

        @Override
        public VarRef withTDZCheck(boolean withTDZCheck) {
            return new WrappedDebugVarRef(name, wrappee.withTDZCheck(withTDZCheck), frameLevel);
        }

        @Override
        public VarRef withRequired(boolean required) {
            return new WrappedDebugVarRef(name, wrappee.withRequired(required), frameLevel);
        }

        @Override
        protected JavaScriptNode createAccessWrapperNode(JavaScriptNode delegateNode, JSTargetableNode scopeAccessNode) {
            JavaScriptNode debugScope = factory.createDebugScope(context, factory.createAccessCallee(frameLevel - 1));
            return factory.createDebugVarWrapper(getName(), delegateNode, debugScope, scopeAccessNode);
        }

        @Override
        public ParseResult.Expr emitRead() {
            return emitDebugRead(getName(), frameLevel, wrappee.emitRead());
        }

        @Override
        public ParseResult.Expr emitReadForCall() {
            return emitDebugRead(getName(), frameLevel, wrappee.emitReadForCall());
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            ParseResult.Expr debugScope = emitDebugScope(frameLevel);
            ParseResult.Expr hasDebugBinding = emitDebugHasBinding(getName(), debugScope);
            ParseResult.Expr debugWrite = bytecodeFactory.createWriteProperty(debugScope, getName(), rhs, isStrictMode());
            ParseResult.Expr defaultWrite = emitWriteDelegate(rhs);
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginConditional();
                    hasDebugBinding.accept(b);
                    debugWrite.accept(b);
                    defaultWrite.accept(b);
                    b.endConditional();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginIfThenElse();
                    hasDebugBinding.accept(b);
                    debugWrite.acceptVoid(b);
                    defaultWrite.acceptVoid(b);
                    b.endIfThenElse();
                }
            };
        }

        @Override
        public ParseResult.Expr emitDelete() {
            ParseResult.Expr debugScope = emitDebugScope(frameLevel);
            ParseResult.Expr hasDebugBinding = emitDebugHasBinding(getName(), debugScope);
            ParseResult.Expr debugDelete = bytecodeFactory.createDeleteProperty(debugScope,
                            bytecodeFactory.createConstantString(getName()), isStrictMode());
            ParseResult.Expr defaultDelete = wrappee.emitDelete();
            return b -> {
                b.beginConditional();
                hasDebugBinding.accept(b);
                debugDelete.accept(b);
                defaultDelete.accept(b);
                b.endConditional();
            };
        }
    }

    private ParseResult.Expr emitDebugRead(TruffleString name, int frameLevel, ParseResult.Expr defaultRead) {
        ParseResult.Expr debugScope = emitDebugScope(frameLevel);
        ParseResult.Expr hasDebugBinding = emitDebugHasBinding(name, debugScope);
        ParseResult.Expr debugRead = bytecodeFactory.createReadProperty(context, debugScope, name);
        return b -> {
            b.beginConditional();
            hasDebugBinding.accept(b);
            debugRead.accept(b);
            defaultRead.accept(b);
            b.endConditional();
        };
    }

    private ParseResult.Expr emitDebugScope(int frameLevel) {
        assert frameLevel > 0;
        return bytecodeFactory.createGetHiddenProperty(bytecodeFactory.createAccessCallee(frameLevel - 1), JSFunction.DEBUG_SCOPE_ID);
    }

    private static ParseResult.Expr emitDebugHasBinding(TruffleString name, ParseResult.Expr debugScope) {
        return b -> {
            b.beginHasProperty(name);
            debugScope.accept(b);
            b.endHasProperty();
        };
    }

    final class ActiveModuleRef extends AbstractArgumentsVarRef {
        ActiveModuleRef(int scopeLevel, int frameLevel, Environment current) {
            super(scopeLevel, frameLevel, null, current);
        }

        @Override
        public JavaScriptNode createReadNode() {
            return factory.createAccessFrameArgument(createScopeFrameNode(), 0);
        }

        @Override
        public JavaScriptNode createWriteNode(JavaScriptNode rhs) {
            throw Errors.shouldNotReachHere();
        }

        @Override
        public ParseResult.Expr emitRead() {
            return bytecodeFactory.createAccessFrameArgument(emitLoadScopeFrame(), 0);
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr rhs) {
            throw Errors.shouldNotReachHere();
        }
    }

    public VarRef findActiveModule() {
        Environment current = this;
        int frameLevel = 0;
        int scopeLevel = 0;
        while (current.getParent() != null) {
            if (current instanceof FunctionEnvironment) {
                if (((FunctionEnvironment) current).isScriptOrModule()) {
                    break;
                }
                ((FunctionEnvironment) current).setNeedsParentFrame(true);
                frameLevel++;
                scopeLevel = 0;
            } else if (current instanceof BlockEnvironment && current.hasScopeFrame()) {
                scopeLevel++;
            }
            current = current.getParent();
        }
        FunctionEnvironment scriptOrModuleEnv = (FunctionEnvironment) current;
        assert scriptOrModuleEnv.isModule();
        return new ActiveModuleRef(scopeLevel, frameLevel, scriptOrModuleEnv);
    }

    protected String toStringImpl(@SuppressWarnings("unused") Map<String, Integer> state) {
        return this.getClass().getSimpleName();
    }

    protected static String joinElements(Iterable<? extends Object> keySet) {
        StringJoiner sj = new StringJoiner(", ", "{", "}");
        for (Object key : keySet) {
            sj.add(String.valueOf(key));
        }
        return sj.toString();
    }

    @Override
    public String toString() {
        StringJoiner output = new StringJoiner("\n");
        Map<String, Integer> state = new HashMap<>();
        Environment current = this;
        do {
            output.add(current.toStringImpl(state));
            current = current.getParent();
        } while (current != null);
        return output.toString();
    }
}
