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
package com.oracle.truffle.js.nodes.function;

import java.util.Arrays;
import java.util.Set;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.library.CachedLibrary;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.JSFrameSlot;
import com.oracle.truffle.js.nodes.JSNodeUtil;
import com.oracle.truffle.js.nodes.JavaScriptBaseNode;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.access.JSTargetableNode;
import com.oracle.truffle.js.nodes.access.WithVarWrapperNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.control.ResumableNode;
import com.oracle.truffle.js.nodes.control.YieldException;
import com.oracle.truffle.js.nodes.instrumentation.JSTags.EvalCallTag;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.Evaluator;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.SafeInteger;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.Symbol;
import com.oracle.truffle.js.runtime.builtins.JSError;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.SimpleArrayList;

public abstract class EvalNode extends JavaScriptNode implements ResumableNode.WithObjectState {
    private static final int NO_STATE_SLOT = -1;

    private final JSContext context;
    @Child protected JavaScriptNode functionNode;
    @Child protected AbstractFunctionArgumentsNode arguments;
    @Child protected DirectEvalNode directEvalNode;

    protected EvalNode(JSContext context, JavaScriptNode function, JavaScriptNode[] args, JavaScriptNode thisObject, Object env, int blockScopeSlot) {
        this(context, function, JSFunctionArgumentsNode.create(context, args), DirectEvalNode.create(context, thisObject, env, blockScopeSlot));
    }

    protected EvalNode(JSContext context, JavaScriptNode functionNode, AbstractFunctionArgumentsNode arguments, DirectEvalNode directEvalNode) {
        this.context = context;
        this.functionNode = functionNode;
        this.arguments = arguments;
        this.directEvalNode = directEvalNode;
    }

    @Override
    public boolean hasTag(Class<? extends Tag> tag) {
        if (tag == EvalCallTag.class) {
            return true;
        } else {
            return super.hasTag(tag);
        }
    }

    @Override
    public final Object execute(VirtualFrame frame) {
        return execute(frame, NO_STATE_SLOT);
    }

    private Object execute(VirtualFrame frame, int stateSlot) {
        Object receiver;
        Object evalFunction;
        if (functionNode instanceof JSTargetableNode reference && JSNodeUtil.getWrappedNode(reference) instanceof WithVarWrapperNode) {
            receiver = reference.evaluateTarget(frame);
            evalFunction = reference.executeWithTarget(frame, receiver);
        } else {
            receiver = Undefined.instance;
            evalFunction = functionNode.execute(frame);
        }
        return executeEvaluated(frame, evalFunction, receiver, stateSlot, null);
    }

    @Override
    public final Object resume(VirtualFrame frame, int stateSlot) {
        if (getState(frame, stateSlot) instanceof EvalArgumentsState state) {
            resetState(frame, stateSlot);
            return executeEvaluated(frame, state.function(), state.receiver(), stateSlot, state);
        }
        return execute(frame, stateSlot);
    }

    @Override
    public final int executeInt(VirtualFrame frame) throws UnexpectedResultException {
        return super.executeInt(frame);
    }

    @Override
    public final double executeDouble(VirtualFrame frame) throws UnexpectedResultException {
        return super.executeDouble(frame);
    }

    @Override
    public final boolean executeBoolean(VirtualFrame frame) throws UnexpectedResultException {
        return super.executeBoolean(frame);
    }

    @Override
    public final void executeVoid(VirtualFrame frame) {
        super.executeVoid(frame);
    }

    protected abstract Object executeEvaluated(VirtualFrame frame, Object evalFunction, Object receiver, int stateSlot, EvalArgumentsState state);

    @Specialization(guards = {"!isEvalOverridden(evalFunction)"})
    protected Object evalNotOverridden(VirtualFrame frame, Object evalFunction, Object receiver, int stateSlot, EvalArgumentsState state) {
        Object[] args = evaluateArguments(frame, evalFunction, receiver, 0, stateSlot, state);
        Object source = args.length == 0 ? Undefined.instance : args[0];
        return directEvalNode.executeWithSource(frame, source);
    }

    @Specialization(guards = {"isEvalOverridden(evalFunction)"})
    protected Object evalOverridden(VirtualFrame frame, Object evalFunction, Object receiver, int stateSlot, EvalArgumentsState state,
                    @Cached("createCall()") JSFunctionCallNode redirectCall) {
        Object[] args = evaluateArguments(frame, evalFunction, receiver, JSArguments.RUNTIME_ARGUMENT_COUNT, stateSlot, state);
        return redirectCall.executeCall(args);
    }

    private Object[] evaluateArguments(VirtualFrame frame, Object function, Object receiver, int offset, int stateSlot, EvalArgumentsState state) {
        int argCount = arguments.getCount(frame);
        if (stateSlot == NO_STATE_SLOT) {
            return arguments.executeFillObjectArray(frame, createArguments(function, receiver, offset, argCount), offset);
        }
        if (arguments.hasSpread()) {
            return resumeSpreadArguments(frame, function, receiver, offset, argCount, stateSlot, state);
        }
        return resumeFixedArguments(frame, function, receiver, offset, argCount, stateSlot, state);
    }

    private static Object[] createArguments(Object function, Object receiver, int offset, int argCount) {
        return offset == 0 ? new Object[argCount] : JSArguments.createInitial(receiver, function, argCount);
    }

    @ExplodeLoop
    private Object[] resumeFixedArguments(VirtualFrame frame, Object function, Object receiver, int offset, int argCount, int stateSlot, EvalArgumentsState state) {
        Object[] args = state == null ? createArguments(function, receiver, offset, argCount) : Arrays.copyOf((Object[]) state.arguments(), offset + argCount);
        int start = state == null ? 0 : state.argumentIndex();
        for (int i = 0; i < argCount; i++) {
            if (i >= start) {
                try {
                    args[offset + i] = arguments.getArgumentNode(i).execute(frame);
                } catch (YieldException e) {
                    setState(frame, stateSlot, new EvalArgumentsState(function, receiver, i, Arrays.copyOf(args, offset + i)));
                    throw e;
                }
            }
        }
        return args;
    }

    @ExplodeLoop
    @SuppressWarnings("unchecked")
    private Object[] resumeSpreadArguments(VirtualFrame frame, Object function, Object receiver, int offset, int argCount, int stateSlot, EvalArgumentsState state) {
        SimpleArrayList<Object> args;
        int start;
        if (state == null) {
            args = SimpleArrayList.create((long) offset + argCount + JSConfig.SpreadArgumentPlaceholderCount);
            if (offset != 0) {
                args.addUnchecked(receiver);
                args.addUnchecked(function);
            }
            start = 0;
        } else {
            args = (SimpleArrayList<Object>) state.arguments();
            start = state.argumentIndex();
        }
        for (int i = 0; i < argCount; i++) {
            if (i >= start) {
                try {
                    JavaScriptNode argument = arguments.getArgumentNode(i);
                    if (argument instanceof SpreadArgumentNode spread) {
                        spread.executeToList(frame, args);
                    } else {
                        args.addUncached(argument.execute(frame));
                    }
                } catch (YieldException e) {
                    setState(frame, stateSlot, new EvalArgumentsState(function, receiver, i, args));
                    throw e;
                }
            }
        }
        return args.toArray();
    }

    protected record EvalArgumentsState(Object function, Object receiver, int argumentIndex, Object arguments) {
    }

    protected final boolean isEvalOverridden(Object function) {
        return function != getRealm().getEvalFunctionObject();
    }

    public static EvalNode create(JSContext context, JavaScriptNode functionNode, JavaScriptNode[] args, JavaScriptNode thisObject, Object env, JSFrameSlot blockScopeSlot) {
        return EvalNodeGen.create(context, functionNode, args, thisObject, env, blockScopeSlot != null ? blockScopeSlot.getIndex() : -1);
    }

    @TruffleBoundary
    public static String formatEvalOrigin(Node callNode, JSContext context, String defaultName) {
        if (callNode == null || !context.isOptionV8CompatibilityMode()) {
            return defaultName;
        }
        SourceSection sourceSection = callNode.getEncapsulatingSourceSection();
        return formatEvalOrigin(callNode, sourceSection, context, defaultName);
    }

    @TruffleBoundary
    public static String formatEvalOrigin(Node callNode, SourceSection sourceSection, JSContext context, String defaultName) {
        if (callNode == null || !context.isOptionV8CompatibilityMode() || sourceSection == null) {
            return defaultName;
        }
        String sourceName = sourceSection.getSource().getName();
        String callerName = callNode.getRootNode().getName();
        if (callerName == null || callerName.startsWith(":")) {
            callerName = Strings.toJavaString(JSError.getAnonymousFunctionNameStackTrace(context));
        }
        if (sourceName.startsWith(Evaluator.EVAL_AT_SOURCE_NAME_PREFIX)) {
            return Evaluator.EVAL_AT_SOURCE_NAME_PREFIX + callerName + " (" + sourceName + ")";
        } else {
            return Evaluator.EVAL_AT_SOURCE_NAME_PREFIX + callerName + " (" + sourceName + ":" + sourceSection.getStartLine() + ":" + sourceSection.getStartColumn() + ")";
        }
    }

    @TruffleBoundary
    public static Node findCallNode(JSRealm realm) {
        JavaScriptBaseNode caller = realm.getCallNode();
        if (isValidCallNode(caller)) {
            return caller;
        }
        return Truffle.getRuntime().iterateFrames(frameInstance -> {
            Node callNode = frameInstance.getCallNode();
            // Skip built-in function frames to find the true caller.
            if (isValidCallNode(callNode)) {
                return callNode;
            } else {
                return null;
            }
        });
    }

    private static boolean isValidCallNode(Node callNode) {
        return findActiveScriptOrModule(callNode) != null;
    }

    @TruffleBoundary
    public static ScriptOrModule findActiveScriptOrModule(Node callNode) {
        if (callNode != null && callNode.getRootNode() instanceof AbstractFunctionRootNode functionRoot) {
            return functionRoot.getActiveScriptOrModule();
        } else if (callNode != null && callNode.getRootNode() instanceof JSBytecodeRootNode bytecodeRoot) {
            return bytecodeRoot.getActiveScriptOrModule();
        } else {
            return null;
        }
    }

    @Override
    protected JavaScriptNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return EvalNodeGen.create(context, cloneUninitialized(functionNode, materializedTags), AbstractFunctionArgumentsNode.cloneUninitialized(arguments, materializedTags),
                        directEvalNode.copyUninitialized(materializedTags));
    }

    protected abstract static class DirectEvalNode extends JavaScriptBaseNode {
        private final JSContext context;
        private final Object currEnv;
        @Child private JavaScriptNode thisNode;
        @Child private IndirectCallNode callNode;
        private final int blockScopeSlot;

        protected DirectEvalNode(JSContext context, JavaScriptNode thisNode, Object currEnv, int blockScopeSlot) {
            assert currEnv != null;
            this.context = context;
            this.currEnv = currEnv;
            this.thisNode = thisNode;
            this.callNode = IndirectCallNode.create();
            this.blockScopeSlot = blockScopeSlot;
        }

        protected static DirectEvalNode create(JSContext context, JavaScriptNode thisNode, Object currEnv, int blockScopeSlot) {
            return EvalNodeGen.DirectEvalNodeGen.create(context, thisNode, currEnv, blockScopeSlot);
        }

        public abstract Object executeWithSource(VirtualFrame frame, Object source);

        @Specialization
        protected int directEvalInt(int source) {
            return source;
        }

        @Specialization
        protected SafeInteger directEvalSafeInteger(SafeInteger source) {
            return source;
        }

        @Specialization
        protected long directEvalLong(long source) {
            return source;
        }

        @Specialization
        protected double directEvalDouble(double source) {
            return source;
        }

        @Specialization
        protected boolean directEvalBoolean(boolean source) {
            return source;
        }

        @Specialization
        protected Symbol directEvalSymbol(Symbol source) {
            return source;
        }

        @Specialization
        protected BigInt directEvalBigInt(BigInt source) {
            return source;
        }

        @Specialization
        protected JSDynamicObject directEvalJSType(JSDynamicObject source) {
            return source;
        }

        @Specialization
        protected Object directEvalCharSequence(VirtualFrame frame, TruffleString source) {
            return directEvalImpl(frame, source);
        }

        private Object directEvalImpl(VirtualFrame frame, TruffleString sourceCode) {
            final Source source = sourceFromString(sourceCode);
            JSRealm realm = getRealm();
            Object evalThis = thisNode.execute(frame);
            Node evalNode = getParent();
            ScriptNode script = context.getEvaluator().parseDirectEval(context, evalNode, getSourceSection(evalNode), source, currEnv);
            MaterializedFrame blockScopeFrame;
            if (blockScopeSlot >= 0) {
                Object maybeFrame = frame.getObject(blockScopeSlot);
                blockScopeFrame = JSFrameUtil.castMaterializedFrame(maybeFrame);
            } else {
                blockScopeFrame = frame.materialize();
            }
            return script.runEval(callNode, realm, evalThis, blockScopeFrame);
        }

        @TruffleBoundary
        private static SourceSection getSourceSection(Node evalNode) {
            return evalNode.getSourceSection();
        }

        @InliningCutoff
        @Specialization(guards = {"isForeignObject(sourceCode)"}, limit = "3")
        protected Object directEvalForeignObject(VirtualFrame frame, Object sourceCode,
                        @CachedLibrary("sourceCode") InteropLibrary interop,
                        @Cached TruffleString.SwitchEncodingNode switchEncoding) {
            if (interop.isString(sourceCode)) {
                return directEvalImpl(frame, Strings.interopAsTruffleString(sourceCode, interop, switchEncoding));
            } else {
                return sourceCode;
            }
        }

        @TruffleBoundary
        private Source sourceFromString(TruffleString sourceCode) {
            String evalSourceName = formatEvalOrigin(this, context, Evaluator.EVAL_SOURCE_NAME);
            return Source.newBuilder(JavaScriptLanguage.ID, Strings.toJavaString(sourceCode), evalSourceName).cached(false).build();
        }

        protected DirectEvalNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
            return create(context, cloneUninitialized(thisNode, materializedTags), currEnv, blockScopeSlot);
        }

    }

}
