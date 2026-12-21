/*
 * Copyright (c) 2020, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.nodes.access;

import java.util.Set;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.function.JSFunctionCallNode;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.objects.Accessor;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.Undefined;

/**
 * Sets the value of a private field with a private name in a JS object. Throws a TypeError if the
 * object does not have a field with this private name.
 */
public abstract class PrivateFieldSetNode extends JavaScriptNode {
    @Child private JavaScriptNode targetNode;
    @Child private JavaScriptNode keyNode;
    @Child private JavaScriptNode valueNode;
    @Child private JavaScriptNode brandNode;
    protected final JSContext context;
    private final TruffleString keyName;

    @NeverDefault
    public static PrivateFieldSetNode create(JSContext context, TruffleString keyName) {
        return create(null, null, null, null, context, keyName);
    }

    @NeverDefault
    public static PrivateFieldSetNode create(JavaScriptNode targetNode, JavaScriptNode keyNode, JavaScriptNode valueNode, JavaScriptNode brandNode, JSContext context, TruffleString keyName) {
        return PrivateFieldSetNodeGen.create(targetNode, keyNode, valueNode, brandNode, context, keyName);
    }

    protected PrivateFieldSetNode(JavaScriptNode targetNode, JavaScriptNode keyNode, JavaScriptNode valueNode, JavaScriptNode brandNode, JSContext context, TruffleString keyName) {
        this.targetNode = targetNode;
        this.keyNode = keyNode;
        this.valueNode = valueNode;
        this.brandNode = brandNode;
        this.context = context;
        this.keyName = keyName;
    }

    @Override
    public final Object execute(VirtualFrame frame) {
        Object target = targetNode.execute(frame);
        Object key = keyNode.execute(frame);
        Object value = valueNode.execute(frame);
        Object brand = brandNode == null ? null : brandNode.execute(frame);
        return executeEvaluated(target, key, value, brand);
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

    public abstract Object executeEvaluated(Object target, Object key, Object value, Object brand);

    @SuppressWarnings("truffle-static-method")
    @Specialization
    Object doField(JSObject target, HiddenKey key, Object value, Object brand,
                    @Bind Node node,
                    @Cached DynamicObject.PutNode putField,
                    @Cached @Shared InlinedBranchProfile errorBranch) {
        if (!putField.executeIfPresent(target, key, value)) {
            errorBranch.enter(node);
            missing(target, key, value, brand);
        }
        return value;
    }

    @Specialization
    Object doAccessor(JSObject target, Accessor accessor, Object value, Object brand,
                    @Cached PrivateBrandCheckNode brandCheck,
                    @Cached("createCall()") JSFunctionCallNode callNode,
                    @Cached @Shared InlinedBranchProfile errorBranch) {
        if (brandCheck.executeEvaluated(target, brand) == Undefined.instance) {
            errorBranch.enter(this);
            return missing(target, accessor, value, brand);
        }
        Object setter = accessor.getSetter();
        if (setter == Undefined.instance) {
            errorBranch.enter(this);
            throw Errors.createTypeErrorCannotSetAccessorProperty(keyName, target, this);
        }
        callNode.executeCall(JSArguments.createOneArg(target, setter, value));
        return value;
    }

    @TruffleBoundary
    @Fallback
    Object missing(@SuppressWarnings("unused") Object target, @SuppressWarnings("unused") Object key, @SuppressWarnings("unused") Object value, @SuppressWarnings("unused") Object brand) {
        throw Errors.createTypeErrorCannotSetPrivateMember(keyName, this);
    }

    @Override
    protected JavaScriptNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return create(cloneUninitialized(targetNode, materializedTags), cloneUninitialized(keyNode, materializedTags), cloneUninitialized(valueNode, materializedTags),
                        cloneUninitialized(brandNode, materializedTags), context, keyName);
    }
}
