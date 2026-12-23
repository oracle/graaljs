/*
 * Copyright (c) 2019, 2026, Oracle and/or its affiliates. All rights reserved.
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
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.junit.Test;

import com.oracle.truffle.api.object.Shape;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.test.JSTest;

public class MultiContextShapeTest {

    @Test
    public void ordinaryObjectShape() {
        testSameShapeAcrossContexts("({key: 'value'});");
        testSameShapeAcrossContexts("Object.create(null);");
        testSameShapeAcrossContexts("Object.create({});");
    }

    @Test
    public void arrayShape() {
        testSameShapeAcrossContexts("[3,1,4,1,5,9,2,6,5,3,5,9]");
    }

    @Test
    public void promiseShape() {
        testSameShapeAcrossContexts("Promise.resolve(42);");
    }

    @Test
    public void functionShape() {
        testSameShapeAcrossContexts("(function() {});");
        testSameShapeAcrossContexts("function foo() {} foo;");
    }

    @Test
    public void argumentsShape() {
        testSameShapeAcrossContexts("(function() {return arguments;})();");
        testSameShapeAcrossContexts("(function() {'use strict'; return arguments;})();");
    }

    @Test
    public void classShape() {
        testSameShapeAcrossContexts("class C {} C;");
        testSameShapeAcrossContexts("class C extends null {} C;");
    }

    /**
     * The prototype of objects of more shapes than {@code GetPrototypeNode} caches, by built-ins that
     * all call sites share.
     */
    @Test
    public void prototypeOfManyShapes() {
        Source source = Source.create(ID, """
                        (function() {
                            const classes = [
                                class { constructor() { this.a = 1; } },
                                class { constructor() { this.b = 1; } },
                                class { constructor() { this.c = 1; } },
                                class { constructor() { this.d = 1; } },
                                class extends Array {},
                                class { constructor() { return new Proxy(this, {}); } }
                            ];
                            const objects = classes.map(c => new c());
                            const same = (o, c) => Object.getPrototypeOf(o) === c.prototype;
                            const sameByReflect = (o, c) => Reflect.getPrototypeOf(o) === c.prototype;
                            const instance = (o, c) => o instanceof c;
                            const derived = (o, c) => Object.create(o) instanceof c;
                            const checks = [same, sameByReflect, instance, derived];
                            for (let i = 0; i < 100; i++) {
                                objects.forEach((o, j) => classes.forEach((c, k) => checks.forEach((check, l) => {
                                    if (check(o, c) !== (j === k)) {
                                        throw new Error(`object ${j}, class ${k}, check ${l}`);
                                    }
                                })));
                                // each object becomes an instance of the previous class
                                objects.forEach((o, j) => Object.setPrototypeOf(o, classes.at(j - 1).prototype));
                                objects.push(objects.shift());
                            }
                            return Object.getPrototypeOf(Object.create(null)) === null && !(Object.create(null) instanceof Object);
                        })();
                        """);
        try (Engine engine = JSTest.newEngineBuilder().build()) {
            for (int i = 0; i < 2; i++) {
                try (Context context = JSTest.newContextBuilder().engine(engine).build()) {
                    assertTrue(context.eval(source).asBoolean());
                }
            }
        }
    }

    @Test
    public void regExpGroupsShape() {
        String[] expressions = {
                        "/(?<group>a)/.exec('a').groups",
                        "new RegExp('(?<group>a)').exec('a').groups",
                        "/(?<group>a)/d.exec('a').indices.groups",
                        "/(?<group>a)|(?<group>b)/.exec('b').groups"
        };
        for (String expression : expressions) {
            // Keep the source alive across contexts so GC cannot evict the parsed code.
            Source source = createSource(expression);
            try (Engine engine = JSTest.newEngineBuilder().build()) {
                Shape previousShape = null;
                for (int i = 0; i < 2; i++) {
                    try (Context context = JSTest.newContextBuilder().engine(engine).build()) {
                        Shape shape = evalWithoutInterop(context, source).getShape();
                        assertTrue(shape.getProperty(Strings.constant("group")).getLocation().isConstant());
                        if (previousShape != null) {
                            assertSame(previousShape, shape);
                        }
                        previousShape = shape;
                    }
                }
            }
        }
    }

    @Test
    public void regExpGroupsWithDifferentIndices() {
        try (Context context = JSTest.newContextBuilder().build()) {
            JSDynamicObject first = evalWithoutInterop(context, "/(?<group>a)(b)/.exec('ab').groups");
            assertEquals("a", context.eval(ID, "_testObject.group").asString());
            JSDynamicObject second = evalWithoutInterop(context, "/(a)(?<group>b)/.exec('ab').groups");
            assertEquals("b", context.eval(ID, "_testObject.group").asString());
            assertNotSame(first.getShape(), second.getShape());

            first = evalWithoutInterop(context, "/(?<group>a)|(?<group>b)/.exec('b').groups");
            assertEquals("b", context.eval(ID, "_testObject.group").asString());
            second = evalWithoutInterop(context, "/(?<group>a)|(b)(?<group>c)/.exec('bc').groups");
            assertEquals("c", context.eval(ID, "_testObject.group").asString());
            assertNotSame(first.getShape(), second.getShape());
        }
    }

    private static void testSameShapeAcrossContexts(String source) {
        try (Engine engine = JSTest.newEngineBuilder().build()) {
            Shape lastShape = null;
            for (int i = 0; i < 2; i++) {
                try (Context c = JSTest.newContextBuilder().engine(engine).build()) {
                    Value object = c.eval(ID, source);
                    JSDynamicObject jsobject = unwrapJSObject(c, object);
                    Shape objShape = jsobject.getShape();
                    if (lastShape != null) {
                        assertSame(lastShape, objShape);
                    }
                    lastShape = objShape;
                }
            }
        }
    }

    private static Source createSource(String expression) {
        // Exporting the groups object to interop materializes its lazy properties.
        return Source.create(ID, "globalThis._testObject = " + expression + "; void 0");
    }

    private static JSDynamicObject evalWithoutInterop(Context context, String expression) {
        return evalWithoutInterop(context, createSource(expression));
    }

    private static JSDynamicObject evalWithoutInterop(Context context, Source source) {
        context.eval(source);
        return (JSDynamicObject) JSObject.get(JavaScriptLanguage.getJSRealm(context).getGlobalObject(), Strings.constant("_testObject"));
    }

    private static JSDynamicObject unwrapJSObject(Context c, Value value) {
        final String key = "_testObject";
        c.getBindings(ID).putMember(key, value);
        return (JSDynamicObject) JSObject.get(JavaScriptLanguage.getJSRealm(c).getGlobalObject(), Strings.fromJavaString(key));
    }

}
