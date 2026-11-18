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
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.junit.Test;

import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.builtins.intl.JSCollatorObject;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

public class LocaleCompareTest {

    @Test
    public void testDefaultCollatorReuse() {
        try (TestHelper helper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.LOCALE_NAME, "en-US"))) {
            helper.enterContext();
            try {
                JSRealm realm = helper.getRealm();
                assertNull(realm.getCachedDefaultCollator());
                helper.runVoid("'a'.localeCompare('b', 'en'); 'a'.localeCompare('b', undefined, {});");
                assertNull(realm.getCachedDefaultCollator());
                helper.runVoid("'a'.localeCompare('b');");
                JSCollatorObject cached = realm.getCachedDefaultCollator();
                assertNotNull(cached);
                helper.runVoid("'c'.localeCompare('d', undefined, undefined); 'e'.localeCompare('f');");
                assertSame(cached, realm.getCachedDefaultCollator());
                helper.runVoid("'2'.localeCompare('10', undefined, {numeric: true}); new Intl.Collator('sv').compare('\u00e4', 'z');");
                assertSame(cached, realm.getCachedDefaultCollator());
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testDefaultComparisonSemantics() {
        try (Context context = JSTest.newContextBuilder().build()) {
            assertTrue(context.eval(JavaScriptLanguage.ID, """
                            const compare = new Intl.Collator().compare;
                            const pairs = [
                                ['', ''], ['a', 'b'], ['A', 'a'], ['2', '10'], ['a-b', 'ab'],
                                ['\u00e9', 'e\u0301'], ['\u00e4', 'z'], ['I', '\u0131'], ['\ud83d\ude00', '\ud83d\ude03'],
                                ['\ud800', 'a'], ['a\0b', 'ab']
                            ];
                            pairs.every(([a, b]) =>
                                Math.sign(a.localeCompare(b)) === Math.sign(compare(a, b)) &&
                                Math.sign(b.localeCompare(a, undefined, undefined)) === Math.sign(compare(b, a)));
                            """).asBoolean());
        }
    }

    @Test
    public void testArgumentProcessing() {
        try (Context context = JSTest.newContextBuilder().build()) {
            String log = context.eval(JavaScriptLanguage.ID, """
                            'a'.localeCompare('b'); // Warm the default cache first.
                            const log = [];
                            const receiver = {toString() { log.push('this'); return 'a'; }};
                            const other = {toString() { log.push('that'); return 'b'; }};
                            const locales = {
                                get length() { log.push('length'); return 1; },
                                get 0() { log.push('locale'); return 'en'; }
                            };
                            const options = new Proxy({}, {
                                get(target, key) { log.push(key); return undefined; }
                            });
                            for (let i = 0; i < 2; i++) {
                                String.prototype.localeCompare.call(receiver, other, locales, options);
                            }
                            log.join(',');
                            """).asString();
            String expected = "this,that,length,locale,usage,localeMatcher,collation,numeric,caseFirst,sensitivity,ignorePunctuation";
            assertEquals(expected + "," + expected, log);
        }
    }

    @Test
    public void testMutableArguments() {
        try (Context context = JSTest.newContextBuilder().option(JSContextOptions.LOCALE_NAME, "en-US").build()) {
            assertTrue(context.eval(JavaScriptLanguage.ID, """
                            'a'.localeCompare('b');
                            const options = {};
                            const lexical = '2'.localeCompare('10', undefined, options);
                            options.numeric = true;
                            const numeric = '2'.localeCompare('10', undefined, options);
                            const locales = ['en'];
                            const english = '\u00e4'.localeCompare('z', locales);
                            locales[0] = 'sv';
                            const swedish = '\u00e4'.localeCompare('z', locales);
                            lexical > 0 && numeric < 0 && english < 0 && swedish > 0;
                            """).asBoolean());
        }
    }

    @Test
    public void testErrorsAndStringCoercion() {
        try (Context context = JSTest.newContextBuilder().build()) {
            assertTrue(context.eval(JavaScriptLanguage.ID, """
                            'a'.localeCompare('b');
                            function throws(type, f) {
                                try { f(); } catch (e) { return e instanceof type; }
                                return false;
                            }
                            const errors =
                                throws(RangeError, () => 'a'.localeCompare('a', 'not_a_locale')) &&
                                throws(TypeError, () => 'a'.localeCompare('a', undefined, null)) &&
                                throws(RangeError, () => 'a'.localeCompare('a', undefined, {sensitivity: 'invalid'})) &&
                                throws(TypeError, () => String.prototype.localeCompare.call(null, 'a')) &&
                                throws(TypeError, () => 'a'.localeCompare(Symbol()));
                            const order = [];
                            const receiver = {toString() { order.push('this'); return 'a'; }};
                            const other = {toString() { order.push('that'); return 'b'; }};
                            String.prototype.localeCompare.call(receiver, other);
                            const original = Intl.Collator;
                            Intl.Collator = () => { throw new Error('public constructor must not be called'); };
                            try {
                                errors && order.join(',') === 'this,that' && 'a'.localeCompare('b') < 0;
                            } finally {
                                Intl.Collator = original;
                            }
                            """).asBoolean());
        }
    }

    @Test
    public void testRealmIsolation() {
        try (TestHelper helper = new TestHelper()) {
            helper.enterContext();
            try {
                JSRealm parent = helper.getRealm();
                JSRealm child = parent.createChildRealm();
                var script = helper.parse("'a'.localeCompare('b');");
                script.run(parent);
                JSCollatorObject parentCollator = parent.getCachedDefaultCollator();
                assertNotNull(parentCollator);
                assertNull(child.getCachedDefaultCollator());
                script.run(child);
                JSCollatorObject childCollator = child.getCachedDefaultCollator();
                assertNotNull(childCollator);
                assertNotSame(parentCollator, childCollator);
                script.run(parent);
                script.run(child);
                assertSame(parentCollator, parent.getCachedDefaultCollator());
                assertSame(childCollator, child.getCachedDefaultCollator());
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testLocaleIsolation() {
        try (Engine engine = Engine.create();
                        Context english = JSTest.newContextBuilder().engine(engine).option(JSContextOptions.LOCALE_NAME, "en-US").build();
                        Context swedish = JSTest.newContextBuilder().engine(engine).option(JSContextOptions.LOCALE_NAME, "sv").build()) {
            for (int i = 0; i < 2; i++) {
                assertTrue(english.eval(JavaScriptLanguage.ID, "'\u00e4'.localeCompare('z') < 0").asBoolean());
                assertTrue(swedish.eval(JavaScriptLanguage.ID, "'\u00e4'.localeCompare('z') > 0").asBoolean());
            }
            english.enter();
            JSCollatorObject englishCollator;
            try {
                englishCollator = JavaScriptLanguage.getCurrentJSRealm().getCachedDefaultCollator();
            } finally {
                english.leave();
            }
            swedish.enter();
            try {
                assertNotSame(englishCollator, JavaScriptLanguage.getCurrentJSRealm().getCachedDefaultCollator());
            } finally {
                swedish.leave();
            }
        }
    }
}
