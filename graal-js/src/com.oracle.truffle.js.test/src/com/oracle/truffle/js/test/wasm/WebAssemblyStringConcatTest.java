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
package com.oracle.truffle.js.test.wasm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.nio.file.Path;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.PolyglotAccess;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import com.oracle.truffle.js.runtime.SerializedData;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

/** Checks concat limits and JS exception identity across contexts sharing one engine. */
@RunWith(Parameterized.class)
public class WebAssemblyStringConcatTest {
    private final boolean compiled;

    public WebAssemblyStringConcatTest(boolean compiled) {
        this.compiled = compiled;
    }

    @Parameterized.Parameters(name = "compiled={0}")
    public static Object[][] data() {
        return new Object[][]{{false}, {true}};
    }

    private Engine createEngine() {
        boolean supportsCompilation = Engine.supportsCompilation();
        Assume.assumeTrue("Optimizing runtime is not available", !compiled || supportsCompilation);
        Engine.Builder engineBuilder = Engine.newBuilder().allowExperimentalOptions(true);
        if (supportsCompilation) {
            engineBuilder.option("engine.Compilation", Boolean.toString(compiled));
        }
        if (compiled) {
            engineBuilder.option("engine.CompileImmediately", "true").option("engine.BackgroundCompilation", "false").option("engine.CompilationFailureAction", "Throw");
        }
        return engineBuilder.build();
    }

    private static Source fixtureSource() throws IOException {
        return Source.newBuilder("js", Path.of("src/com.oracle.truffle.js.test/wasm/fixtures/js_string_concat_module.js").toFile()).build();
    }

    @Test
    public void contextSpecificLimits() throws IOException {
        try (Engine engine = createEngine()) {
            Source fixture = fixtureSource();
            try (Context empty = contextBuilder(engine, 0).build(); Context small = contextBuilder(engine, 64).build(); Context large = contextBuilder(engine, 128).build()) {
                empty.eval(fixture);
                small.eval(fixture);
                large.eval(fixture);
                Value emptyExports = empty.eval("js", "instantiateConcat()");
                Value smallExports = small.eval("js", "instantiateConcat()");
                Value largeExports = large.eval("js", "instantiateConcat()");
                for (int i = 0; i < 3; i++) {
                    check(empty, emptyExports, 0);
                    check(small, smallExports, 64);
                    check(large, largeExports, 128);
                }
            }
        }
    }

    @Test
    public void clonedModulesUseReceivingLimit() throws IOException {
        try (Engine engine = createEngine(); TestHelper large = new TestHelper(contextBuilder(engine, 128)); TestHelper small = new TestHelper(contextBuilder(engine, 64))) {
            large.getPolyglotContext().eval(fixtureSource());
            large.runVoid("var module = new WebAssembly.Module(concatBytes, {builtins: ['js-string']})");
            cloneAndCheck(large, small, 64);
            cloneAndCheck(small, large, 128);
        }
    }

    private static void cloneAndCheck(TestHelper source, TestHelper target, int limit) {
        Object module = JSObject.get(source.getGlobalObject(), Strings.fromJavaString("module"));
        target.enterContext();
        try {
            Object clone = new SerializedData(module).deserialize(target.getRealm());
            JSObject.set(target.getGlobalObject(), Strings.fromJavaString("module"), clone);
        } finally {
            target.leaveContext();
        }
        Value exports = target.runValue("new WebAssembly.Instance(module, {env: {jsTag: WebAssembly.JSTag}}).exports");
        check(target.getPolyglotContext(), exports, limit);
    }

    private static Context.Builder contextBuilder(Engine engine, int limit) {
        return JSTest.newContextBuilder("js", "wasm").engine(engine).allowPolyglotAccess(PolyglotAccess.ALL).option("js.webassembly", "true").option("js.string-length-limit", Integer.toString(limit));
    }

    private static void check(Context context, Value exports, int limit) {
        Value isRangeError = context.eval("js", "e => e instanceof RangeError && Object.getPrototypeOf(e) === RangeError.prototype");
        Value intrinsic = context.eval("js", "(a, b) => String.prototype.concat.call(a, b)");
        String full = "x".repeat(limit);
        String oversized = "x".repeat(limit + 1);
        for (Value concat : new Value[]{intrinsic, exports.getMember("direct"), exports.getMember("call")}) {
            assertEquals(full, concat.execute(full, "").asString());
            assertEquals(full, concat.execute("", full).asString());
            assertEquals(full, concat.execute("x".repeat(limit / 2), "x".repeat(limit / 2)).asString());
            expectRangeError(isRangeError, concat, full, "x");
            // Existing host strings may already exceed this context's limit.
            expectRangeError(isRangeError, concat, oversized, "");
            expectRangeError(isRangeError, concat, "", oversized);
        }
        assertTrue(isRangeError.execute(exports.getMember("caught").execute(full, "x")).asBoolean());
    }

    private static void expectRangeError(Value isRangeError, Value concat, String left, String right) {
        try {
            concat.execute(left, right);
            fail("Expected a JavaScript RangeError");
        } catch (PolyglotException ex) {
            assertTrue(ex.toString(), ex.isGuestException());
            assertTrue(ex.toString(), isRangeError.execute(ex.getGuestObject()).asBoolean());
        }
    }
}
