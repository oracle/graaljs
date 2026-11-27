/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.scriptengine.test;

import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;

import javax.script.ScriptContext;
import javax.script.ScriptEngineManager;
import javax.script.ScriptException;
import javax.script.SimpleScriptContext;

import com.oracle.truffle.api.test.SubprocessTestUtils;
import org.graalvm.nativeimage.ImageInfo;
import org.graalvm.polyglot.Context;
import org.junit.Test;

import com.oracle.truffle.api.test.GCUtils;
import com.oracle.truffle.js.scriptengine.GraalJSScriptEngine;

/**
 * Verifies that the polyglot {@link Context} of a script engine becomes unreachable, and can
 * therefore be automatically closed, once the script engine is no longer referenced by the
 * embedder.
 */
public class TestScriptEngineGC {

    @Test
    public void testDefaultScriptContextCollected() throws Exception {
        Runnable runnable = () -> GCUtils.assertGc("Polyglot context of an unreachable script engine must be collected", evalInDefaultScriptContext(false));
        if (ImageInfo.inImageCode()) {
            runnable.run();
        } else {
            SubprocessTestUtils.newBuilder(TestScriptEngineGC.class, runnable).run();
        }
    }

    @Test
    public void testCustomScriptContextCollected() throws Exception {
        Runnable runnable = () -> GCUtils.assertGc("Polyglot context of an unreachable script context must be collected", evalInCustomScriptContext());
        if (ImageInfo.inImageCode()) {
            runnable.run();
        } else {
            SubprocessTestUtils.newBuilder(TestScriptEngineGC.class, runnable).run();
        }
    }

    @Test
    public void testClosedEngineCollected() throws Exception {
        Runnable runnable = () -> GCUtils.assertGc("Polyglot context of a closed script engine must be collected", evalInDefaultScriptContext(true));
        if (ImageInfo.inImageCode()) {
            runnable.run();
        } else {
            SubprocessTestUtils.newBuilder(TestScriptEngineGC.class, runnable).run();
        }
    }

    @Test
    public void testClearedGlobalsInLivePolyglotContext() throws Exception {
        Runnable runnable = () -> {
            GraalJSScriptEngine engine = createEngine();
            try (Context polyglotContext = engine.getPolyglotContext()) {
                assertTrue((boolean) engine.eval("engine !== undefined && context !== undefined"));
                Reference<?> engineRef = new WeakReference<>(engine);
                Reference<?> scriptContextRef = new WeakReference<>(engine.getContext());
                engine = null;
                GCUtils.assertGc("Reading engine must not retain it", engineRef);
                GCUtils.assertGc("Reading context must not retain it", scriptContextRef);
                assertTrue(polyglotContext.eval("js", "engine === undefined && context === undefined").asBoolean());
            } catch (ScriptException e) {
                throw new AssertionError(e);
            }
        };
        if (ImageInfo.inImageCode()) {
            runnable.run();
        } else {
            SubprocessTestUtils.newBuilder(TestScriptEngineGC.class, runnable).run();
        }
    }

    @Test
    public void testOverriddenGlobalsRetainAssignedValue() throws Exception {
        Runnable runnable = () -> {
            try (GraalJSScriptEngine engine = createEngine()) {
                for (String key : new String[]{"engine", "context"}) {
                    Object replacement = new Object();
                    Reference<?> ref = new WeakReference<>(replacement);
                    engine.put(key, replacement);
                    replacement = null;
                    GCUtils.assertNotGc("Assignment to " + key + " must retain its value", ref);
                    assertSame(ref.get(), engine.eval(key));
                    assertTrue((boolean) engine.eval("!Object.prototype.propertyIsEnumerable.call(this, '" + key + "') && delete this." + key));
                }
            } catch (ScriptException e) {
                throw new AssertionError(e);
            }
        };
        if (ImageInfo.inImageCode()) {
            runnable.run();
        } else {
            SubprocessTestUtils.newBuilder(TestScriptEngineGC.class, runnable).run();
        }
    }

    private static GraalJSScriptEngine createEngine() {
        return (GraalJSScriptEngine) new ScriptEngineManager().getEngineByName(TestEngine.TESTED_ENGINE_NAME);
    }

    private static Reference<Context> evalInDefaultScriptContext(boolean close) {
        try {
            GraalJSScriptEngine engine = createEngine();
            engine.eval("var x = 42;");
            Reference<Context> contextRef = new WeakReference<>(engine.getPolyglotContext());
            if (close) {
                engine.close();
            }
            return contextRef;
        } catch (ScriptException e) {
            throw new AssertionError(e);
        }
    }

    private static Reference<Context> evalInCustomScriptContext() {
        try {
            GraalJSScriptEngine engine = createEngine();
            // The ENGINE_SCOPE of a new SimpleScriptContext is a SimpleBindings, not GraalJSBindings.
            ScriptContext scriptContext = new SimpleScriptContext();
            scriptContext.setAttribute("input", 42, ScriptContext.ENGINE_SCOPE);
            engine.eval("var x = input;", scriptContext);
            Context context = engine.getPolyglotContext(scriptContext);
            assertTrue((boolean) engine.eval("x === 42 && !('polyglot.context' in this)", scriptContext));
            assertSame(context, scriptContext.getAttribute("polyglot.context", ScriptContext.ENGINE_SCOPE));
            return new WeakReference<>(context);
        } catch (ScriptException e) {
            throw new AssertionError(e);
        }
    }
}
