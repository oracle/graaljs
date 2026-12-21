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
package com.oracle.truffle.js.test.interop;

import static org.junit.Assert.assertEquals;

import java.math.BigDecimal;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.junit.Test;

import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.test.JSTest;

/**
 * Comparisons and the remainder of a host long with a JS number give the same results whichever
 * specialization computes them.
 */
public class GitHub1176 {

    private static final long[] LONGS = {
                    0, 1, -1, 7, 10, 11, -10, 1000, 123456,
                    Integer.MAX_VALUE, Integer.MIN_VALUE, 1L << 31, -(1L << 31) - 1,
                    (1L << 53) - 1, 1L << 53, (1L << 53) + 1, -(1L << 53), -(1L << 53) - 1,
                    Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MIN_VALUE, Long.MIN_VALUE + 1,
    };

    private static final Object[] NUMBERS = {
                    0, 1, -1, 7, 10, 3, -3, 1000, Integer.MAX_VALUE, Integer.MIN_VALUE,
                    0.0, -0.0, 0.5, -0.5, 6.5, 7.0, 7.5, 10.5, -10.5, 1000.0,
                    0x1p31, -0x1p31 - 1, 0x1p53, 0x1p53 + 2, -0x1p53, 0x1p63, -0x1p63, 0x1p63 + 2048, -0x1p63 - 2048,
                    9.223372036854775E18, 1e19, -1e19, Double.MAX_VALUE, Double.MIN_VALUE,
                    Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN,
    };

    private static final String[] OPERATORS = {"<", ">", "<=", ">=", "==", "!=", "===", "!==", "%", "is"};

    @Test
    public void testFreshFunctionForEachPair() {
        try (Context context = JSTest.newContextBuilder().build()) {
            for (String operator : OPERATORS) {
                for (long a : LONGS) {
                    for (Object b : NUMBERS) {
                        check(operator, a, b, function(context, operator, false), false);
                        check(operator, a, b, function(context, operator, true), true);
                    }
                }
            }
        }
    }

    @Test
    public void testOneFunctionForAllPairs() {
        try (Context context = JSTest.newContextBuilder().build()) {
            for (String operator : OPERATORS) {
                Value longFirst = function(context, operator, false);
                Value longLast = function(context, operator, true);
                for (int round = 0; round < 2; round++) {
                    for (long a : LONGS) {
                        for (Object b : NUMBERS) {
                            check(operator, a, b, longFirst, false);
                            check(operator, a, b, longLast, true);
                        }
                    }
                }
            }
        }
    }

    @Test
    public void testNumbersBeforeAndAfterLongs() {
        try (Context context = JSTest.newContextBuilder().build()) {
            for (String operator : OPERATORS) {
                Value function = function(context, operator, false);
                for (int round = 0; round < 2; round++) {
                    for (Object a : NUMBERS) {
                        for (Object b : NUMBERS) {
                            assertEquals(a + " " + operator + " " + b, expected(operator, new Operand(a), new Operand(b)), result(function.execute(a, b)));
                        }
                    }
                    for (long a : LONGS) {
                        check(operator, a, 7, function, false);
                        check(operator, a, 7.5, function, false);
                    }
                }
            }
        }
    }

    @Test
    public void testConstantOperand() {
        try (Context context = JSTest.newContextBuilder().build()) {
            for (String operator : OPERATORS) {
                if (operator.equals("is")) {
                    continue;
                }
                for (Object constant : new Object[]{0, 7, 10, -1, 1000, 7.5, -0.5}) {
                    Value constantLast = evalUncached(context, "(function (a) { return a " + operator + " " + constant + "; })");
                    Value constantFirst = evalUncached(context, "(function (b) { return " + constant + " " + operator + " b; })");
                    for (int round = 0; round < 2; round++) {
                        for (long value : LONGS) {
                            assertEquals(value + " " + operator + " " + constant, expected(operator, new Operand(value), new Operand(constant)), result(constantLast.execute(value)));
                            assertEquals(constant + " " + operator + " " + value, expected(operator, new Operand(constant), new Operand(value)), result(constantFirst.execute(value)));
                        }
                        // and with a number, after the longs
                        assertEquals(expected(operator, new Operand(7), new Operand(constant)), result(constantLast.execute(7)));
                        assertEquals(expected(operator, new Operand(constant), new Operand(6.5)), result(constantFirst.execute(6.5)));
                    }
                }
            }
        }
    }

    @Test
    public void testSameValueZero() {
        try (Context context = JSTest.newContextBuilder().build()) {
            Value includes = evalUncached(context, "(function (a, b) { return [a].includes(b); })");
            for (long a : LONGS) {
                for (Object b : NUMBERS) {
                    // A long cannot be NaN, so === and SameValueZero agree for these pairs.
                    Object sameValueZero = expected("===", new Operand(a), new Operand(b));
                    assertEquals("[" + a + "L].includes(" + b + ")", sameValueZero, includes.execute(a, b).asBoolean());
                    assertEquals("[" + b + "].includes(" + a + "L)", sameValueZero, includes.execute(b, a).asBoolean());
                }
            }
        }
    }

    private static Value function(Context context, String operator, boolean swapped) {
        String expression = operator.equals("is") ? "Object.is(a, b)" : "a " + operator + " b";
        return evalUncached(context, "(function (" + (swapped ? "b, a" : "a, b") + ") { return " + expression + "; })");
    }

    /**
     * Evaluates the code from a source that is not cached, so that every function has nodes of its
     * own, which no other function has specialized.
     */
    private static Value evalUncached(Context context, String code) {
        return context.eval(Source.newBuilder(JavaScriptLanguage.ID, code, "GitHub1176.js").cached(false).buildLiteral());
    }

    private static void check(String operator, long a, Object b, Value function, boolean swapped) {
        if (swapped) {
            assertEquals(b + " " + operator + " " + a + "L", expected(operator, new Operand(b), new Operand(a)), result(function.execute(a, b)));
        } else {
            assertEquals(a + "L " + operator + " " + b, expected(operator, new Operand(a), new Operand(b)), result(function.execute(a, b)));
        }
    }

    /**
     * A boolean, or the bits of a double, so that 0 and -0 are told apart.
     */
    private static Object result(Value value) {
        return value.isBoolean() ? (Object) value.asBoolean() : (Object) Double.doubleToLongBits(value.asDouble());
    }

    private static Object expected(String operator, Operand a, Operand b) {
        if (operator.equals("%")) {
            // the remainder is computed with Numbers
            return Double.doubleToLongBits(a.doubleValue % b.doubleValue);
        }
        if (a.exact == null || b.exact == null) {
            if (operator.equals("is")) {
                return a.isNaN() ? b.isNaN() : a.doubleValue == b.doubleValue;
            }
            // comparisons with NaN are false, comparisons with an infinity are those of doubles
            return compare(operator, a.isNaN() || b.isNaN() ? null : Double.compare(a.doubleValue, b.doubleValue));
        }
        int comparison = a.exact.compareTo(b.exact);
        if (operator.equals("is")) {
            return comparison == 0 && a.isNegativeZero() == b.isNegativeZero();
        }
        return compare(operator, comparison);
    }

    private static boolean compare(String operator, Integer comparison) {
        if (comparison == null) {
            return operator.equals("!=") || operator.equals("!==");
        }
        return switch (operator) {
            case "<" -> comparison < 0;
            case ">" -> comparison > 0;
            case "<=" -> comparison <= 0;
            case ">=" -> comparison >= 0;
            case "==", "===" -> comparison == 0;
            case "!=", "!==" -> comparison != 0;
            default -> throw new IllegalArgumentException(operator);
        };
    }

    /**
     * The mathematical value of a long, an int or a double, where it has one, and its value as a
     * Number.
     */
    private static final class Operand {
        final BigDecimal exact;
        final double doubleValue;

        Operand(Object value) {
            if (value instanceof Long l) {
                exact = new BigDecimal(l);
                doubleValue = l;
            } else if (value instanceof Integer i) {
                exact = new BigDecimal(i);
                doubleValue = i;
            } else {
                doubleValue = (Double) value;
                exact = Double.isNaN(doubleValue) || Double.isInfinite(doubleValue) ? null : new BigDecimal(doubleValue);
            }
        }

        boolean isNaN() {
            return Double.isNaN(doubleValue);
        }

        boolean isNegativeZero() {
            return exact != null && exact.signum() == 0 && Double.doubleToRawLongBits(doubleValue) == Double.doubleToRawLongBits(-0.0);
        }
    }
}
