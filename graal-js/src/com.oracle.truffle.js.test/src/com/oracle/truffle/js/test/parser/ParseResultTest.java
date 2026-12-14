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
package com.oracle.truffle.js.test.parser;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;

import org.junit.Test;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.parser.ParseResult;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

public class ParseResultTest extends JSTest {
    @Test
    public void testExpressionSequence() {
        assertSequence((first, second) -> first.andThen(second), 22, "first:void", "second:value");
    }

    @Test
    public void testExpressionSequenceThroughVoid() {
        assertSequence((first, second) -> {
            ParseResult.Void statement = first;
            return statement.andThen(second);
        }, 22, "first:void", "second:value");
    }

    @Test
    public void testStatementSequence() {
        assertSequence((first, second) -> {
            ParseResult.Void statement = second;
            return first.andThen(statement).asUndefinedExpr();
        }, Undefined.instance, "first:void", "second:void");
    }

    @Test
    public void testStatementSequenceThroughVoid() {
        assertSequence((first, second) -> {
            ParseResult.Void before = first;
            ParseResult.Void after = second;
            return before.andThen(after).asUndefinedExpr();
        }, Undefined.instance, "first:void", "second:void");
    }

    @Test
    public void testUndefinedExpression() {
        assertSequence((first, second) -> first.asUndefinedExpr(), Undefined.instance, "first:void");
    }

    @Test
    public void testUndefinedExpressionThroughVoid() {
        assertSequence((first, second) -> {
            ParseResult.Void statement = first;
            return statement.asUndefinedExpr();
        }, Undefined.instance, "first:void");
    }

    @Test
    public void testVoidSequenceUndefinedExpression() {
        assertSequence((first, second) -> ParseResult.Void.of(new ParseResult.Expr[]{first, second}).asUndefinedExpr(),
                        Undefined.instance, "first:void", "second:void");
    }

    @Test
    public void testSingleElementVoidSequence() {
        assertSequence((first, second) -> ParseResult.Void.of(List.of(first)).asUndefinedExpr(), Undefined.instance, "first:void");
    }

    @Test
    public void testEmptyVoidSequence() {
        assertSequence((first, second) -> ParseResult.Void.of(List.of()).asUndefinedExpr(), Undefined.instance);
    }

    @Test
    public void testExpressionListAsVoidSequence() {
        assertSequence((first, second) -> {
            List<ParseResult.Expr> expressions = List.of(first, second);
            return ParseResult.Void.of(expressions).andThen(first);
        }, 11, "first:void", "second:void", "first:value");
    }

    @Test
    public void testNestedVoidSequences() {
        assertSequence((first, second) -> {
            ParseResult.Void nested = ParseResult.Void.of(List.of(first, second));
            return ParseResult.Void.of(List.of(nested.andThen(first), nested)).asUndefinedExpr();
        }, Undefined.instance, "first:void", "second:void", "first:void", "first:void", "second:void");
    }

    @Test
    public void testWrappedSequencesInVoidMode() {
        assertSequence((first, second) -> {
            ParseResult.Expr sequence = first.andThen(second);
            return ParseResult.Void.of(List.of(sequence.discard(), ParseResult.Expr.ofConstant(sequence, 22),
                            sequence.asUndefinedExpr())).asUndefinedExpr();
        }, Undefined.instance, "first:void", "second:void", "first:void", "second:void", "first:void", "second:void");
    }

    @Test
    public void testSequenceFlatteningKeepsLocalScope() {
        for (UnaryOperator<ParseResult.Expr> wrap : List.<UnaryOperator<ParseResult.Expr>> of(UnaryOperator.identity(), ParseResult.Expr::discard,
                        expr -> ParseResult.Expr.ofConstant(expr, 22), ParseResult.Expr::asUndefinedExpr,
                        expr -> new ParseResult.Expr.ThenExpr(ParseResult.empty(), expr))) {
            assertSequence((first, second) -> {
                BytecodeLocal[] local = new BytecodeLocal[1];
                ParseResult.Expr initialize = b -> {
                    local[0] = b.createLocal("sequence local", null);
                    b.beginStoreLocal(local[0]);
                    first.accept(b);
                    b.endStoreLocal();
                    b.emitLoadConstant(Undefined.instance);
                };
                ParseResult.Expr read = b -> b.emitLoadLocal(local[0]);
                return ParseResult.Void.of(List.of(wrap.apply(initialize.andThen(second)), read)).asUndefinedExpr();
            }, Undefined.instance, "first:value", "second:void");
        }
    }

    @Test
    public void testMixedSequence() {
        assertSequence((first, second) -> first.andThen(second).andThen((ParseResult.Void) first).andThen(second),
                        22, "first:void", "second:void", "first:void", "second:value");
    }

    @Test
    public void testUndefinedTailDiscard() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> {
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                ParseResult.Expr sequence = prefix.andThen(ParseResult.undefined());
                assertTrue(sequence.isAlwaysUndefined());
                assertSame(sequence, sequence.discard());
                return sequence.discard();
            }, Undefined.instance, "first:void");
        }
    }

    @Test
    public void testUndefinedTailFollowedByValue() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> {
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                return prefix.andThen(ParseResult.undefined()).andThen(second);
            }, 22, "first:void", "second:value");
        }
    }

    @Test
    public void testUndefinedTailInExpressionList() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> {
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                return ParseResult.Expr.of(List.of(prefix.andThen(ParseResult.undefined()), second));
            }, 22, "first:void", "second:value");
        }
    }

    @Test
    public void testEffectfulUndefinedTailDiscard() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> {
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                ParseResult.Expr sequence = prefix.andThen(second.asUndefinedExpr());
                assertTrue(sequence.isAlwaysUndefined());
                assertSame(sequence, sequence.discard());
                return sequence.discard();
            }, Undefined.instance, "first:void", "second:void");
        }
    }

    @Test
    public void testEffectfulUndefinedTailFollowedByValue() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> {
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                return prefix.andThen(second.asUndefinedExpr()).discard().andThen(first);
            }, 11, "first:void", "second:void", "first:value");
        }
    }

    @Test
    public void testShortCircuitLabelForwardedOnlyToTail() {
        for (boolean voidPrefix : List.of(false, true)) {
            assertSequence((first, second) -> b -> {
                b.beginBlock();
                BytecodeLabel label = b.createLabel();
                b.emitLabel(label);
                ParseResult.Void prefix = voidPrefix ? first::acceptVoid : first;
                ParseResult.Expr tail = new ParseResult.Expr() {
                    @Override
                    public void accept(JSBytecodeRootNodeGen.Builder builder) {
                        throw new AssertionError("Expected short-circuit-aware emission");
                    }

                    @Override
                    public void accept(JSBytecodeRootNodeGen.Builder builder, BytecodeLabel shortCircuitLabel) {
                        assertSame(label, shortCircuitLabel);
                        second.accept(builder);
                    }
                };
                prefix.andThen(tail).accept(b, label);
                b.endBlock();
            }, 22, "first:void", "second:value");
        }
    }

    @Test
    public void testDefaultVoidEmission() {
        assertSequence((first, second) -> {
            ParseResult.Expr expression = first::accept;
            return expression.andThen((ParseResult.Void) second).asUndefinedExpr();
        }, Undefined.instance, "first:value", "second:void");
    }

    private static void assertSequence(BiFunction<ParseResult.Expr, ParseResult.Expr, ParseResult.Expr> sequence, Object expected, String... expectedEmission) {
        try (TestHelper helper = new TestHelper(newContextBuilder())) {
            helper.enterContext();
            try {
                List<String> emission = new ArrayList<>();
                ParseResult.Expr expr = sequence.apply(expression(emission, "first", 11), expression(emission, "second", 22));
                BytecodeRootNodes<JSBytecodeRootNode> roots = JSBytecodeRootNodeGen.create(helper.getJSContext().getLanguage(), BytecodeConfig.DEFAULT, b -> {
                    b.beginRoot();
                    b.beginReturn();
                    expr.accept(b);
                    b.endReturn();
                    b.endRoot();
                });
                JSBytecodeRootNode root = roots.getNode(0);
                assertEquals(List.of(expectedEmission), emission);
                assertEquals(expected, root.getCallTarget().call());

                emission.clear();
                roots.update(BytecodeConfig.COMPLETE);
                assertSame(root, roots.getNode(0));
                assertEquals(List.of(expectedEmission), emission);
                assertEquals(expected, root.getCallTarget().call());
            } finally {
                helper.leaveContext();
            }
        }
    }

    private static ParseResult.Expr expression(List<String> emission, String name, int value) {
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                emission.add(name + ":value");
                b.emitLoadConstant(value);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                emission.add(name + ":void");
                b.emitLoadConstant(-value);
            }
        };
    }
}
