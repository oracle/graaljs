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

import static org.junit.Assert.assertTrue;

import org.graalvm.polyglot.Context;
import org.junit.Test;

import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.test.JSTest;

public class NumericFieldGeneralizationTest {

    @Test
    public void testRepeatedConstruction() {
        try (Context context = JSTest.newContextBuilder().build()) {
            assertTrue(context.eval(JavaScriptLanguage.ID, """
                            class PublicInt { x = 0; y = 1; constructor(v) { this.x = v; } }
                            class PrivateInt {
                                #x = 0; y = 1;
                                constructor(v) { this.#x = v; }
                                get x() { return this.#x; }
                            }
                            function ConstructorInt(v) { this.x = 0; this.y = 1; this.x = v; }
                            class Derived extends PublicInt { z = 2; }
                            const values = [0.5, -0, NaN, Infinity, -Infinity, 2147483648, 0, {}, 'value'];
                            const objects = [];
                            for (const C of [PublicInt, PrivateInt, ConstructorInt, Derived]) {
                                for (let round = 0; round < 20; round++) {
                                    for (const value of values) {
                                        const object = new C(value);
                                        if (!Object.is(object.x, value) || object.y !== 1) throw new Error('bad value');
                                        objects.push([object, value]);
                                    }
                                }
                            }
                            objects.every(([object, value]) => Object.is(object.x, value) && object.y === 1);
                            """).asBoolean());
        }
    }

    @Test
    public void testFieldDefinitionAndAssignmentSemantics() {
        try (Context context = JSTest.newContextBuilder().build()) {
            assertTrue(context.eval(JavaScriptLanguage.ID, """
                            let setterCalls = 0;
                            const prototype = {set x(value) { setterCalls++; }};
                            class Field { x = 0; constructor(value) { this.x = value; } }
                            Object.setPrototypeOf(Field.prototype, prototype);
                            for (let i = 0; i < 100; i++) {
                                const object = new Field(i + 0.5);
                                const descriptor = Object.getOwnPropertyDescriptor(object, 'x');
                                if (descriptor.value !== i + 0.5 || !descriptor.writable ||
                                    !descriptor.enumerable || !descriptor.configurable) throw new Error('bad descriptor');
                            }
                            function Assignment(value) { this.x = 0; this.x = value; }
                            for (let i = 0; i < 100; i++) new Assignment(i + 0.5);
                            Object.setPrototypeOf(Assignment.prototype, prototype);
                            for (let i = 0; i < 100; i++) {
                                if (Object.hasOwn(new Assignment(i + 0.5), 'x')) throw new Error('setter ignored');
                            }
                            setterCalls === 200;
                            """).asBoolean());
        }
    }
}
