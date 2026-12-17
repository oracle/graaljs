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

import java.lang.reflect.Modifier;
import java.util.Set;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.TruffleLanguage;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.ImportStatic;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.InstrumentableNode;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.interop.ArityException;
import com.oracle.truffle.api.interop.HeapIsolationException;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.interop.UnsupportedTypeException;
import com.oracle.truffle.api.library.CachedLibrary;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;
import com.oracle.truffle.js.nodes.JSNodeUtil;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.control.ResumableNode;
import com.oracle.truffle.js.nodes.function.JSFunctionArgumentsNode.ArgumentsState;
import com.oracle.truffle.js.nodes.instrumentation.JSInputGeneratingNodeWrapper;
import com.oracle.truffle.js.nodes.instrumentation.JSTags;
import com.oracle.truffle.js.nodes.instrumentation.JSTags.ObjectAllocationTag;
import com.oracle.truffle.js.nodes.instrumentation.NodeObjectDescriptor;
import com.oracle.truffle.js.nodes.interop.ExportValueNode;
import com.oracle.truffle.js.nodes.interop.ImportValueNode;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.builtins.JSAdapter;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.java.JavaPackageObject;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.Undefined;

/**
 * 11.2.2 The new Operator.
 */
@ImportStatic({JSConfig.class})
public abstract class JSNewNode extends JavaScriptNode {

    private static final int NO_STATE_SLOT = -1;

    @Child protected JavaScriptNode targetNode;
    @Child protected AbstractFunctionArgumentsNode arguments;

    protected final JSContext context;

    protected JSNewNode(JSContext context, JavaScriptNode targetNode, AbstractFunctionArgumentsNode arguments) {
        this.context = context;
        this.targetNode = targetNode;
        this.arguments = arguments;
    }

    @Override
    public boolean hasTag(Class<? extends Tag> tag) {
        if (tag == ObjectAllocationTag.class) {
            return true;
        }
        return super.hasTag(tag);
    }

    @Override
    public Object getNodeObject() {
        NodeObjectDescriptor descriptor = JSTags.createNodeObjectDescriptor();
        descriptor.addProperty("isNew", true);
        descriptor.addProperty("isInvoke", false);
        return descriptor;
    }

    @Override
    public InstrumentableNode materializeInstrumentableNodes(Set<Class<? extends Tag>> materializedTags) {
        if (materializationNeeded(materializedTags)) {
            JavaScriptNode newTarget = JSInputGeneratingNodeWrapper.create(cloneUninitialized(getTarget(), materializedTags));
            JSNewNode materialized = create(context, newTarget, AbstractFunctionArgumentsNode.cloneUninitialized(arguments, materializedTags));
            arguments.materializeInstrumentableArguments();
            transferSourceSectionAndTags(this, materialized);
            return materialized;
        }
        return this;
    }

    private boolean materializationNeeded(Set<Class<? extends Tag>> materializedTags) {
        if (materializedTags.contains(ObjectAllocationTag.class)) {
            return (!getTarget().hasSourceSection() && !JSNodeUtil.isInputGeneratingNode(getTarget()));
        }
        return false;
    }

    public static JSNewNode create(JSContext context, JavaScriptNode function, AbstractFunctionArgumentsNode arguments) {
        if (arguments.getSpreadArgumentNodes() != null) {
            return JSNewNodeGen.JSNewWithSpreadNodeGen.create(context, function, arguments);
        }
        return JSNewNodeGen.create(context, function, arguments);
    }

    public JavaScriptNode getTarget() {
        return targetNode;
    }

    @Override
    public final Object execute(VirtualFrame frame) {
        return executeWithTarget(frame, targetNode.execute(frame), NO_STATE_SLOT, null);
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

    protected abstract Object executeWithTarget(VirtualFrame frame, Object target, int stateSlot, ArgumentsState state);

    @Specialization(guards = "isJSFunction(target)")
    public Object doNewReturnThis(VirtualFrame frame, JSDynamicObject target, int stateSlot, ArgumentsState state,
                    @Cached("createNew()") @Shared JSFunctionCallNode callNew) {
        return callNew.executeCall(evaluateArguments(frame, target, JSArguments.RUNTIME_ARGUMENT_COUNT, stateSlot, state));
    }

    @Specialization(guards = "isJSProxy(proxy)")
    protected Object doNewJSProxy(VirtualFrame frame, JSDynamicObject proxy, int stateSlot, ArgumentsState state,
                    @Cached("createNew()") @Shared JSFunctionCallNode callNew) {
        return doNewReturnThis(frame, proxy, stateSlot, state, callNew);
    }

    @Specialization(guards = "isJSAdapter(target)")
    public Object doJSAdapter(VirtualFrame frame, JSDynamicObject target, int stateSlot, ArgumentsState state,
                    @Cached("createCall()") JSFunctionCallNode callNode) {
        return callJSAdapterNew(target, evaluateArguments(frame, target, 0, stateSlot, state), callNode);
    }

    public static Object callJSAdapterNew(JSDynamicObject adapter, Object[] args, JSFunctionCallNode callNode) {
        Object newFunction = JSObject.get(JSAdapter.getAdaptee(adapter), JSAdapter.NEW);
        if (JSFunction.isJSFunction(newFunction)) {
            return callNode.executeCall(JSArguments.create(adapter, newFunction, args));
        }
        return Undefined.instance;
    }

    @Specialization
    public Object createClassNotFoundError(VirtualFrame frame, JavaPackageObject target, int stateSlot, ArgumentsState state) {
        evaluateArguments(frame, target, 0, stateSlot, state);
        throw Errors.createTypeErrorClassNotFound(target.getPackageName());
    }

    @SuppressWarnings("truffle-static-method")
    @Specialization(guards = {"isForeignObject(target)"})
    public Object doNewForeignObject(VirtualFrame frame, Object target, int stateSlot, ArgumentsState state,
                    @Bind Node node,
                    @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary interop,
                    @Cached ExportValueNode convert,
                    @Cached ImportValueNode toJSType,
                    @Cached InlinedBranchProfile hostClassBranch,
                    @Cached InlinedConditionProfile isAbstractProf) {
        Object newTarget = target;
        int count = arguments.getCount(frame);
        Object[] args = evaluateArguments(frame, target, 0, stateSlot, state);
        // We need to convert (e.g., bind functions) before invoking the constructor
        for (int i = 0; i < args.length; i++) {
            args[i] = convert.execute(args[i]);
        }

        if (!JSConfig.SubstrateVM && context.isOptionNashornCompatibilityMode()) {
            if (count == 1 && interop.isHostObject(target) && interop.isMetaObject(target)) {
                try {
                    if (interop.asHostObject(target) instanceof Class<?> javaType) {
                        hostClassBranch.enter(node);
                        if (isAbstractProf.profile(node, Modifier.isAbstract(javaType.getModifiers()) && !javaType.isArray())) {
                            newTarget = createNashornHostAdapter(javaType, getRealm().getEnv(), node);
                        }
                    }
                } catch (UnsupportedMessageException | HeapIsolationException e) {
                    throw Errors.createTypeErrorInteropException(target, e, "asHostObject", this);
                }
            }
        }

        try {
            return toJSType.executeWithTarget(interop.instantiate(newTarget, args));
        } catch (UnsupportedTypeException | ArityException | UnsupportedMessageException e) {
            throw Errors.createTypeErrorInteropException(target, e, "instantiate", this);
        }
    }

    @TruffleBoundary
    public static Object createNashornHostAdapter(Class<?> type, TruffleLanguage.Env env, Node node) {
        assert !JSConfig.SubstrateVM;
        if (!Modifier.isPublic(type.getModifiers())) {
            throw Errors.createTypeError("new cannot be used with non-public java type " + type.getTypeName() + ".");
        }
        // Equivalent to Java.extend(type)
        try {
            return env.createHostAdapter(new Object[]{env.asHostSymbol(type)});
        } catch (Exception ex) {
            throw Errors.createTypeError(ex.getMessage(), ex, node);
        }
    }

    @Specialization(guards = {"!isJSFunction(target)", "!isJSAdapter(target)", "!isJSProxy(target)", "!isJavaPackage(target)", "!isForeignObject(target)"})
    public Object createFunctionTypeError(VirtualFrame frame, Object target, int stateSlot, ArgumentsState state) {
        evaluateArguments(frame, target, 0, stateSlot, state);
        return throwFunctionTypeError(target);
    }

    @TruffleBoundary
    private Object throwFunctionTypeError(Object target) {
        String targetStr = getTarget().expressionToString();
        Object targetForError = targetStr == null ? target : targetStr;
        if (context.isOptionNashornCompatibilityMode()) {
            throw Errors.createTypeErrorNotAFunction(targetForError, this);
        } else {
            throw Errors.createTypeErrorNotAConstructor(targetForError, this, context);
        }
    }

    protected Object[] evaluateArguments(VirtualFrame frame, Object target, int offset, int stateSlot, ArgumentsState state) {
        assert stateSlot == NO_STATE_SLOT && state == null;
        int count = arguments.getCount(frame);
        Object[] args = offset == 0 ? new Object[count] : JSArguments.createInitial(JSFunction.CONSTRUCT, target, count);
        return arguments.executeFillObjectArray(frame, args, offset);
    }

    @Override
    protected JavaScriptNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return create(context, cloneUninitialized(getTarget(), materializedTags), AbstractFunctionArgumentsNode.cloneUninitialized(arguments, materializedTags));
    }

    protected abstract static class JSNewWithSpreadNode extends JSNewNode implements ResumableNode.WithObjectState {
        protected JSNewWithSpreadNode(JSContext context, JavaScriptNode targetNode, AbstractFunctionArgumentsNode arguments) {
            super(context, targetNode, arguments);
        }

        @Override
        public final Object resume(VirtualFrame frame, int stateSlot) {
            if (getState(frame, stateSlot) instanceof ArgumentsState state) {
                resetState(frame, stateSlot);
                return executeWithTarget(frame, state.function(), stateSlot, state);
            }
            return executeWithTarget(frame, targetNode.execute(frame), stateSlot, null);
        }

        @Override
        protected final Object[] evaluateArguments(VirtualFrame frame, Object target, int offset, int stateSlot, ArgumentsState state) {
            if (stateSlot == NO_STATE_SLOT) {
                return super.evaluateArguments(frame, target, offset, stateSlot, state);
            }
            return JSFunctionArgumentsNode.resumeSpreadArguments(frame, arguments.getSpreadArgumentNodes(), target, JSFunction.CONSTRUCT, offset, this, stateSlot, state);
        }
    }
}
