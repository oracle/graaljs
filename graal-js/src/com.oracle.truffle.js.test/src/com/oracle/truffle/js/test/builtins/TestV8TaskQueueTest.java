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
package com.oracle.truffle.js.test.builtins;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotAccess;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import org.junit.Test;

import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.test.JSTest;

/**
 * Tests for the foreground-task helper enabled by TestV8 mode.
 */
public class TestV8TaskQueueTest {

    private static Context.Builder newTestContextBuilder() {
        return JSTest.newContextBuilder().option(JSContextOptions.TESTV8_MODE_NAME, "true").option(JSContextOptions.V8_REALM_BUILTIN_NAME, "true");
    }

    @Test
    public void testSetTimeoutExposure() {
        try (Context context = JSTest.newContextBuilder().build()) {
            assertEquals("undefined", context.eval("js", "typeof setTimeout").asString());
        }
        for (boolean enabled : new boolean[]{false, true}) {
            try (Context context = newTestContextBuilder().option(JSContextOptions.TESTV8_MODE_NAME, Boolean.toString(enabled)).option(JSContextOptions.SHELL_NAME, "true").option(
                            JSContextOptions.V8_COMPATIBILITY_MODE_NAME, "true").build()) {
                assertEquals(enabled ? "function" : "undefined", context.eval("js", "typeof setTimeout").asString());
                context.eval("js", "var child = Realm.createAllowCrossRealmAccess();");
                assertEquals(enabled ? "function" : "undefined", context.eval("js", "Realm.eval(child, 'typeof setTimeout')").asString());
                if (enabled) {
                    assertTrue(context.eval("js", "setTimeout === TestV8.setTimeout && Realm.eval(child, 'setTimeout === TestV8.setTimeout')").asBoolean());
                }
            }
        }
    }

    @Test
    public void testSetTimeoutIgnoresNonCallableCallbacks() {
        try (Context context = newTestContextBuilder().build()) {
            context.eval("js", """
                            const events = [];
                            setTimeout(() => events.push('first'));
                            setTimeout();
                            for (const callback of [null, 42, "events.push('string')", {}, new Proxy({}, {})]) {
                                setTimeout(callback);
                            }
                            setTimeout(new Proxy(() => events.push('last'), {}));
                            """);
            assertEquals("first,last", context.eval("js", "events.join(',')").asString());
        }
    }

    @Test
    public void testCrossRealmTaskOrdering() {
        try (Context context = newTestContextBuilder().build()) {
            context.eval("js", """
                            const events = [];
                            const child = Realm.createAllowCrossRealmAccess();
                            Realm.global(child).events = events;
                            Realm.eval(child, `
                                TestV8.setTimeout(function() {
                                    if (this !== globalThis || Object.getPrototypeOf({}) !== Object.prototype) {
                                        throw new Error('incorrect callback realm');
                                    }
                                    events.push('child');
                                    Promise.resolve().then(() => events.push('child microtask'));
                                    setTimeout(() => events.push('nested task'));
                                });
                            `);
                            setTimeout(() => events.push('parent'));
                            Promise.resolve().then(() => events.push('initial microtask'));
                            """);
            assertEquals("initial microtask,child,child microtask,parent,nested task", context.eval("js", "events.join(',')").asString());
        }
    }

    @Test
    public void testNestedInteropDoesNotDrainTasks() {
        try (Context context = newTestContextBuilder().allowPolyglotAccess(PolyglotAccess.ALL).build()) {
            context.eval("js", """
                            const events = [];
                            const child = Realm.createAllowCrossRealmAccess();
                            Realm.global(child).events = events;
                            setTimeout(() => {
                                events.push('begin');
                                setTimeout(() => events.push('parent'));
                                Realm.eval(child, "setTimeout(() => events.push('child'))");
                                Promise.resolve().then(() => events.push('microtask'));
                                Polyglot.eval('js', '42');
                                events.push('end');
                            });
                            """);
            assertEquals("begin,end,microtask,parent,child", context.eval("js", "events.join(',')").asString());
        }
    }

    @Test
    public void testNestedInteropInRejectionHandlerDoesNotDrainTasks() {
        try (Context context = newTestContextBuilder().allowPolyglotAccess(PolyglotAccess.ALL).option(JSContextOptions.UNHANDLED_REJECTIONS_NAME, "handler").build()) {
            context.eval("js", """
                            const events = [];
                            Graal.setUnhandledPromiseRejectionHandler(() => {
                                events.push('begin');
                                setTimeout(() => events.push('timer'));
                                Polyglot.eval('js', '42');
                                events.push('end');
                            });
                            Promise.reject('unhandled');
                            """);
            assertEquals("begin,end,timer", context.eval("js", "events.join(',')").asString());
        }
    }

    @Test
    public void testAsyncContextSnapshot() {
        try (Context context = newTestContextBuilder().option(JSContextOptions.ASYNC_CONTEXT_NAME, "true").build()) {
            context.eval("js", """
                            const observed = [];
                            const variable = new AsyncContext.Variable({defaultValue: 'default'});
                            const child = Realm.createAllowCrossRealmAccess();
                            Object.assign(Realm.global(child), {observed, variable});
                            Realm.eval(child, `
                                variable.run('child', () => TestV8.setTimeout(() => observed.push(variable.get())));
                            `);
                            variable.run('parent', () => setTimeout(() => observed.push(variable.get())));
                            """);
            assertEquals("child,parent", context.eval("js", "observed.join(',')").asString());
            assertEquals("default", context.eval("js", "variable.get()").asString());
        }
    }

    @Test
    public void testAgentIsolation() {
        try (Engine engine = JSTest.newEngineBuilder().build();
                        Context first = newTestContextBuilder().engine(engine).build();
                        Context second = newTestContextBuilder().engine(engine).build()) {
            first.getBindings("js").putMember("checkOtherAgent", (ProxyExecutable) arguments -> {
                second.eval("js", "var done = false; setTimeout(() => done = true);");
                assertTrue(second.getBindings("js").getMember("done").asBoolean());
                assertFalse(first.getBindings("js").getMember("done").asBoolean());
                return null;
            });
            first.eval("js", "var done = false; setTimeout(() => done = true); checkOtherAgent();");
            assertTrue(first.getBindings("js").getMember("done").asBoolean());
        }
    }
}
