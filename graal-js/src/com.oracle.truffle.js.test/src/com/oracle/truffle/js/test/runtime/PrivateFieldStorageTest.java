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
package com.oracle.truffle.js.test.runtime;

import static com.oracle.truffle.js.lang.JavaScriptLanguage.ID;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.graalvm.polyglot.Context;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.oracle.truffle.api.object.DoubleLocation;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.object.IntLocation;
import com.oracle.truffle.api.object.Property;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.test.JSTest;

public class PrivateFieldStorageTest {
    private Context context;

    @Before
    public void setUp() {
        context = JSTest.newContextBuilder().build();
        context.initialize(ID);
        context.enter();
    }

    @After
    public void tearDown() {
        context.leave();
        context.close();
    }

    private JSObject evaluateObject(String expression) {
        context.eval(ID, "globalThis.testObject = " + expression + "; void 0");
        return (JSObject) JSObject.get(JavaScriptLanguage.getJSRealm(context).getGlobalObject(), Strings.constant("testObject"));
    }

    private static Property privateField(JSObject object, String name) {
        for (Property property : object.getShape().getPropertyListInternal(true)) {
            if (property.getKey() instanceof HiddenKey key && (key.getName().equals(name) || key.getName().equals("#" + name))) {
                return property;
            }
        }
        throw new AssertionError("Missing private field " + name + " in " + object.getShape());
    }

    @Test
    public void undefinedFieldsDoNotReserveObjectStorage() {
        JSObject object = evaluateObject("new class { #x; #y = undefined; #z = void 0; }");
        for (String name : new String[]{"x", "y", "z"}) {
            Property property = privateField(object, name);
            assertTrue("undefined field uses instance storage: " + property, property.getLocation().isConstant());
            assertSame(Undefined.instance, property.getLocation().getConstantValue());
        }
    }

    @Test
    public void firstIntegerStoresUsePrimitiveStorage() {
        JSObject object = evaluateObject("new class { #x; #y; #z; constructor() { this.#x = 1000; this.#y = 2000; this.#z = 3000; } }");
        for (String name : new String[]{"x", "y", "z"}) {
            Property property = privateField(object, name);
            assertTrue("boxed integer field: " + property, property.getLocation() instanceof IntLocation);
        }
    }

    @Test
    public void firstDoubleStoresUsePrimitiveStorage() {
        JSObject object = evaluateObject("new class { #x; #y; #z; constructor() { this.#x = 0.5; this.#y = -0; this.#z = NaN; } }");
        for (String name : new String[]{"x", "y", "z"}) {
            Property property = privateField(object, name);
            assertTrue("boxed double field: " + property, property.getLocation() instanceof DoubleLocation);
        }
    }

    @Test
    public void firstStaticStoreUsesPrimitiveStorage() {
        JSObject object = evaluateObject("(class { static #x; static { this.#x = 1000; } })");
        Property property = privateField(object, "x");
        assertTrue("boxed static field: " + property, property.getLocation() instanceof IntLocation);
    }

    @Test
    public void numericInitializersKeepPrimitiveStorage() {
        JSObject object = evaluateObject("new class { #x = 1000; #y = 0.5; }");
        assertTrue(privateField(object, "x").getLocation() instanceof IntLocation);
        assertTrue(privateField(object, "y").getLocation() instanceof DoubleLocation);
    }

    @Test
    public void stagingExtensibilityChecksArePreserved() {
        try (Context staging = JSTest.newContextBuilder().option("js.ecmascript-version", "staging").build()) {
            assertTrue(staging.eval(ID, """
                            class Return { constructor(object) { return object; } }
                            class Stamp extends Return {
                                #x;
                                static set(object, value) { object.#x = value; }
                                static get(object) { return object.#x; }
                            }
                            const object = {};
                            new Stamp(object);
                            Object.freeze(object);
                            Stamp.set(object, 42);
                            let rejected = false;
                            try { new Stamp(Object.preventExtensions({})); }
                            catch (error) { rejected = error instanceof TypeError; }
                            rejected && Stamp.get(object) === 42;
                            """).asBoolean());
        }
    }

    @Test
    public void decoratedFieldsAndAutoAccessors() {
        try (Context staging = JSTest.newContextBuilder().option("js.ecmascript-version", "staging").build()) {
            assertTrue(staging.eval(ID, """
                            let initialized = 0;
                            let access;
                            function decorate(value, context) {
                                access = context.access;
                                context.addInitializer(function() {
                                    if (context.access.has(this)) throw new Error('field initialized too early');
                                    initialized++;
                                });
                            }
                            class C {
                                @decorate #x;
                                accessor y;
                                get x() { return this.#x; }
                            }
                            let valid = true;
                            for (let i = 0; i < 100; i++) {
                                const object = new C();
                                valid &&= object.x === undefined && object.y === undefined && access.has(object);
                                access.set(object, 42);
                                valid &&= object.x === 42;
                                object.y = 0.5;
                                valid &&= object.y === 0.5;
                            }
                            valid && initialized === 100;
                            """).asBoolean());
        }
    }

    @Test
    public void laterUndefinedStoreDoesNotResetGeneralizedStorage() {
        JSObject object = evaluateObject("new class { #x; constructor() { this.#x = {}; this.#x = undefined; this.#x = 1000; } }");
        assertFalse(privateField(object, "x").getLocation() instanceof IntLocation);
        assertTrue(context.eval(ID, "Reflect.ownKeys(testObject).length === 0").asBoolean());
    }
}
