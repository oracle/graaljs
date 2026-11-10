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
package com.oracle.truffle.js.nodes.binary;

import java.util.Set;

import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.NodeInfo;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.access.IsObjectNode;
import com.oracle.truffle.js.nodes.access.JSHasPropertyNode;
import com.oracle.truffle.js.nodes.access.JSProxyHasPropertyNode;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.SafeInteger;
import com.oracle.truffle.js.runtime.Symbol;
import com.oracle.truffle.js.runtime.builtins.JSProxyObject;
import com.oracle.truffle.js.runtime.objects.JSObject;

@OperationProxy.Proxyable
@NodeInfo(shortName = "in")
public abstract class InNode extends JSBinaryNode {

    protected InNode(JavaScriptNode left, JavaScriptNode right) {
        super(left, right);
    }

    public static InNode create(JavaScriptNode left, JavaScriptNode right) {
        return InNodeGen.create(left, right);
    }

    @Override
    public boolean isResultAlwaysOfType(Class<?> clazz) {
        return clazz == boolean.class;
    }

    @Specialization(guards = {"!isJSProxy(haystack)"})
    public static boolean doObject(Object needle, JSObject haystack,
                    @Shared @Cached JSHasPropertyNode hasPropertyNode) {
        return hasPropertyNode.executeBoolean(haystack, needle);
    }

    @Specialization
    public static boolean doProxy(Object needle, JSProxyObject haystack,
                    @Bind @SuppressWarnings("unused") JSContext context,
                    @Cached("create(context)") JSProxyHasPropertyNode proxyHasPropertyNode) {
        return proxyHasPropertyNode.executeWithTargetAndKeyBoolean(haystack, needle);
    }

    @Specialization(guards = "isForeignObject(haystack)")
    public static boolean doForeign(Object needle, Object haystack,
                    @Bind Node node,
                    @Cached IsObjectNode isObjectNode,
                    @Shared @Cached JSHasPropertyNode hasPropertyNode,
                    @Cached InlinedBranchProfile errorBranch) {
        if (isObjectNode.executeBoolean(haystack)) {
            return hasPropertyNode.executeBoolean(haystack, needle);
        } else {
            errorBranch.enter(node);
            throw Errors.createTypeErrorNotAnObject(haystack, node);
        }
    }

    @Specialization(guards = "isNullOrUndefined(haystack)")
    public static Object doNullOrUndefined(@SuppressWarnings("unused") Object needle, Object haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Specialization
    public static Object doSymbol(@SuppressWarnings("unused") Object needle, Symbol haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Specialization
    public static Object doTString(@SuppressWarnings("unused") Object needle, TruffleString haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Specialization
    public static Object doSafeInteger(@SuppressWarnings("unused") Object needle, SafeInteger haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Specialization
    public static Object doBigInt(@SuppressWarnings("unused") Object needle, BigInt haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Specialization(guards = "!isTruffleObject(haystack)")
    public static Object doNotTruffleObject(@SuppressWarnings("unused") Object needle, Object haystack,
                    @Bind Node node) {
        throw Errors.createTypeErrorNotAnObject(haystack, node);
    }

    @Override
    protected JavaScriptNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return InNodeGen.create(cloneUninitialized(getLeft(), materializedTags), cloneUninitialized(getRight(), materializedTags));
    }
}
