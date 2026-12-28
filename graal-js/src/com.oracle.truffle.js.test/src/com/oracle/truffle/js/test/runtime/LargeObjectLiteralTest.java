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
package com.oracle.truffle.js.test.runtime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.builtins.JSDictionary;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

public class LargeObjectLiteralTest {
    private static String properties(int count) {
        StringBuilder members = new StringBuilder();
        for (int i = 0; i < count; i++) {
            members.append("p").append(i).append(":").append(i).append(",");
        }
        return members.toString();
    }

    private static boolean isDictionary(TestHelper helper, String members) {
        return JSDictionary.isJSDictionaryObject((JSObject) helper.runNoPolyglot("({" + members + "})"));
    }

    @Test
    public void testDictionaryThreshold() {
        String members = properties(JSConfig.DictionaryObjectThreshold);
        for (String bci : new String[]{"false", "true"}) {
            try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, bci))) {
                assertFalse(isDictionary(helper, members));
                assertEquals(JSConfig.DictionaryObject, isDictionary(helper, members + "last:42"));
            }
        }
    }

    @Test
    public void testBytecodeRepeatedConstruction() {
        String literal = "({" + properties(JSConfig.DictionaryObjectThreshold + 1) + "})";
        try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            for (String source : new String[]{
                            "(function make() { return " + literal + "; })()",
                            "(() => " + literal + ")()",
                            "var obj; for (let i = 0; i < 2; i++) { obj = " + literal + "; } obj",
                            "var n = 2; while (n--) { obj = " + literal + "; } obj",
                            "do { obj = " + literal + "; } while (false); obj"}) {
                assertFalse(JSDictionary.isJSDictionaryObject((JSObject) helper.runNoPolyglot(source)));
            }
        }
    }

    @Test
    public void testBytecodeFallbacks() {
        String members = properties(JSConfig.DictionaryObjectThreshold + 1);
        try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            assertFalse(isDictionary(helper, "__proto__:null," + members));
            for (String extra : new String[]{"__proto__:null", "get x(){return 42}", "set x(v){}", "['x']:42", "...{x:42}"}) {
                assertFalse(extra, isDictionary(helper, members + extra));
            }
        }
    }

    @Test
    public void testAstAccessorToDataProperty() {
        checkAccessorToDataProperty("false");
    }

    @Test
    public void testBytecodeAccessorToDataProperty() {
        checkAccessorToDataProperty("true");
    }

    private static void checkAccessorToDataProperty(String bci) {
        String members = properties(JSConfig.DictionaryObjectThreshold + 1);
        try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, bci))) {
            assertTrue(helper.runBoolean("""
                            const o = {%s};
                            Object.defineProperty(o, "p0", {get() { return 1; }});
                            Object.defineProperty(o, "p0", {value: 2});
                            const d = Object.getOwnPropertyDescriptor(o, "p0");
                            d.value === 2 && d.enumerable && !d.writable && d.configurable &&
                                !Reflect.set(o, "p0", 3) && Reflect.deleteProperty(o, "p0");
                            """.formatted(members)));
            assertTrue(helper.runBoolean("""
                            Object.defineProperty(o, "p1", {get() { return 1; }});
                            Object.defineProperty(o, "p1", {value: 2, writable: true, configurable: false});
                            const e = Object.getOwnPropertyDescriptor(o, "p1");
                            e.value === 2 && e.enumerable && e.writable && !e.configurable &&
                                Reflect.set(o, "p1", 3) && o.p1 === 3 && !Reflect.deleteProperty(o, "p1");
                            """));
        }
    }

    @Test
    public void testBytecodeMemberSemantics() {
        String members = properties(JSConfig.DictionaryObjectThreshold + 1);
        try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            assertTrue(helper.runBoolean("""
                            const log = [];
                            const o = {%s x:log.push(1), y:log.push(2), x:log.push(3), f:()=>42, C:class {}, 2:2, 1:1};
                            const d = Object.getOwnPropertyDescriptor(o, "x");
                            d.writable && d.configurable && d.enumerable && d.value === 3 &&
                                log.join() === "1,2,3" && Object.keys(o).slice(0, 3).join() === "1,2,p0" &&
                                o.f.name === "f" && o.C.name === "C";
                            """.formatted(members)));
        }
    }
}
