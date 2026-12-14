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

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.nodes.DirectCallNode;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.js.nodes.JavaScriptBaseNode;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.builtins.JSFunction;

/**
 * Call helper for internal JS function targets, caching on the call target and entering the function
 * realm. Arguments must use the JSArguments layout, including the function object.
 */
public abstract class InternalCallNode extends JavaScriptBaseNode {
    static final int LIMIT = 3;

    protected InternalCallNode() {
    }

    @NeverDefault
    public static InternalCallNode create() {
        return InternalCallNodeGen.create();
    }

    public final Object execute(CallTarget callTarget, Object[] arguments) {
        return execute(callTarget, arguments, arguments);
    }

    /**
     * Calls an internal target using separate JSArguments for realm selection. Bytecode
     * continuations pass the saved frame's arguments here, while their call arguments use the
     * continuation calling convention.
     */
    public abstract Object execute(CallTarget callTarget, Object[] arguments, Object[] realmArguments);

    @SuppressWarnings("unused")
    @Specialization(guards = "callTarget == cachedCallTarget", limit = "LIMIT")
    protected static Object directCall(CallTarget callTarget, Object[] arguments, Object[] realmArguments,
                    @Cached("callTarget") CallTarget cachedCallTarget,
                    @Cached("create(cachedCallTarget)") DirectCallNode directCallNode) {
        JSRealm previousRealm = JSFunction.enterFunctionRealm(directCallNode, realmArguments);
        try {
            return directCallNode.call(arguments);
        } finally {
            JSFunction.leaveFunctionRealm(directCallNode, previousRealm);
        }
    }

    @Specialization
    protected static Object indirectCall(CallTarget callTarget, Object[] arguments, Object[] realmArguments,
                    @Cached IndirectCallNode indirectCallNode) {
        JSRealm previousRealm = JSFunction.enterFunctionRealm(indirectCallNode, realmArguments);
        try {
            return indirectCallNode.call(callTarget, arguments);
        } finally {
            JSFunction.leaveFunctionRealm(indirectCallNode, previousRealm);
        }
    }
}
