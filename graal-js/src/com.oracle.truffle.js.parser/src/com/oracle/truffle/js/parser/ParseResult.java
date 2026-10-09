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
package com.oracle.truffle.js.parser;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.runtime.objects.Undefined;

/**
 * Shared metadata for bytecode-emitting expressions and statements.
 */
@SuppressWarnings({"hiding", "unused"})
public interface ParseResult {

    /**
     * Translation-time representation of an ECMAScript reference. It intentionally does not
     * implement {@link ParseResult}: value contexts emit {@link #readWithReceiver(Expr)} directly, while
     * calls preserve {@link #receiver} as the {@code this} value. Named method reads may skip reading
     * foreign members; their call property key must then accompany the invocation. Other reads use
     * {@link Undefined#instance} as the call property key. A rooted optional reference also records
     * the value produced when its chain short-circuits.
     */
    record Reference(Expr receiver, UnaryOperator<Expr> readWithReceiverOperator, UnaryOperator<Expr> readForCallWithReceiverOperator, Object callPropertyKey,
                    boolean rootedOptional, Object shortCircuitResult) {
        public Reference(Expr receiver, UnaryOperator<Expr> readWithReceiverOperator) {
            this(receiver, readWithReceiverOperator, readWithReceiverOperator, Undefined.instance, false, null);
        }

        public Reference(Expr receiver, UnaryOperator<Expr> readWithReceiverOperator, UnaryOperator<Expr> readForCallWithReceiverOperator, Object callPropertyKey) {
            this(receiver, readWithReceiverOperator, readForCallWithReceiverOperator, callPropertyKey, false, null);
        }

        public Reference {
            Objects.requireNonNull(receiver);
            Objects.requireNonNull(readWithReceiverOperator);
            Objects.requireNonNull(readForCallWithReceiverOperator);
            Objects.requireNonNull(callPropertyKey);
        }

        public Expr read() {
            return readWithReceiver(receiver);
        }

        public Expr readWithReceiver(Expr newReceiver) {
            return readWithReceiverOperator.apply(newReceiver);
        }

        public Expr readForCallWithReceiver(Expr newReceiver) {
            return readForCallWithReceiverOperator.apply(newReceiver);
        }

        public Reference asRootedOptional(Object result) {
            return new Reference(receiver, readWithReceiverOperator, readForCallWithReceiverOperator, callPropertyKey, true, result);
        }
    }

    @FunctionalInterface
    interface Expr extends Void {

        void accept(JSBytecodeRootNodeGen.Builder b);

        @Override
        default ParseResult.Expr andThen(ParseResult.Expr after) {
            Objects.requireNonNull(after);
            if (this == undefined()) {
                return after;
            }
            Expr before = unwrap();
            return new ThenExpr(before, after);
        }

        default ParseResult.Expr comma(ParseResult.Expr after) {
            Objects.requireNonNull(after);
            if (this == undefined()) {
                return after;
            }
            Expr before = this instanceof DiscardExpr discard ? discard.expr : this;
            return new Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginBlock();
                    before.accept(b);
                    after.accept(b);
                    b.endBlock();
                }

                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                    b.beginBlock();
                    before.accept(b);
                    after.accept(b, shortCircuitLabel);
                    b.endBlock();
                }
            };
        }

        @Override
        default void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
            accept(b);
        }

        @Override
        default ParseResult.Expr discard() {
            if (isAlwaysUndefined()) {
                return this;
            }
            return new DiscardExpr(this);
        }

        default void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
            accept(b);
        }

        private Expr unwrap() {
            Expr before = this;
            do {
                if (before instanceof ThenExpr sequence && sequence.after == undefined() && sequence.before instanceof Expr prefix) {
                    before = prefix;
                } else if (before instanceof DiscardExpr b) {
                    before = b.expr;
                } else {
                    break;
                }
            } while (true);
            return before;
        }

        static ParseResult.Expr of(Expr[] array) {
            return of(List.of(array));
        }

        static ParseResult.Expr of(Expr[] array, int from, int to) {
            return of(List.of(array).subList(from, to));
        }

        static ParseResult.Expr of(List<Expr> list) {
            if (list.isEmpty()) {
                return undefined();
            } else if (list.size() == 1) {
                return list.get(0);
            }
            return new ExprSequence(unwrapDiscarded(list));
        }

        private static List<Expr> unwrapDiscarded(List<Expr> list) {
            List<Expr> newList = null;
            for (int i = 0; i < list.size(); i++) {
                Expr expr = list.get(i);
                Expr newExpr;
                if (i == list.size() - 1) {
                    newExpr = expr;
                } else {
                    newExpr = expr.isUndefined() ? null : expr.unwrap();
                    if (newList == null && newExpr != expr) {
                        newList = new ArrayList<>(list.subList(0, i));
                    }
                    if (newExpr == null) {
                        continue;
                    }
                }
                if (newList != null) {
                    newList.add(newExpr);
                }
            }
            if (newList == null) {
                newList = list;
            }
            return newList;
        }

        record ExprSequence(List<Expr> expressions) implements Expr {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                acceptPrefix(b);
                expressions.get(expressions.size() - 1).accept(b);
                b.endBlock();
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                acceptPrefix(b);
                expressions.get(expressions.size() - 1).accept(b, shortCircuitLabel);
                b.endBlock();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                for (Expr expression : expressions) {
                    expression.acceptVoid(b);
                }
                b.endBlock();
            }

            private void acceptPrefix(JSBytecodeRootNodeGen.Builder b) {
                for (int i = 0; i < expressions.size() - 1; i++) {
                    expressions.get(i).acceptVoid(b);
                }
            }

            @Override
            public boolean isAlwaysUndefined() {
                return expressions.get(expressions.size() - 1).isAlwaysUndefined();
            }
        }

        record DiscardExpr(Expr expr) implements Expr {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                expr.accept(b);
                undefined().accept(b);
                b.endBlock();
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                expr.accept(b, shortCircuitLabel);
                undefined().accept(b);
                b.endBlock();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                expr.acceptVoid(b);
            }

            @Override
            public boolean isAlwaysUndefined() {
                return true;
            }
        }

        record ThenExpr(Void before, Expr after) implements Expr {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                before.acceptVoid(b);
                after.accept(b);
                b.endBlock();
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                before.acceptVoid(b);
                after.accept(b, shortCircuitLabel);
                b.endBlock();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                before.acceptVoid(b);
                after.acceptVoid(b);
                b.endBlock();
            }

            @Override
            public boolean isAlwaysUndefined() {
                return after.isAlwaysUndefined();
            }
        }

        record Const(Expr expr, Object constantValue) implements Expr {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                expr.accept(b);
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                expr.accept(b, shortCircuitLabel);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                expr.acceptVoid(b);
            }

            @Override
            public Expr andThen(Expr after) {
                return expr.andThen(after);
            }

            @Override
            public boolean isConstant() {
                return true;
            }
        }

        static Expr ofConstant(Expr expr, Object constantValue) {
            Objects.requireNonNull(expr);
            return new Const(expr, constantValue);
        }

        default Expr stripTags() {
            return this;
        }
    }

    @FunctionalInterface
    interface Void extends ParseResult {
        void acceptVoid(JSBytecodeRootNodeGen.Builder b);

        default ParseResult.Void andThen(ParseResult.Void after) {
            Objects.requireNonNull(after);
            if (this == empty()) {
                return after;
            } else if (after == empty()) {
                return this;
            }
            return new VoidConcat(this, after);
        }

        default ParseResult.Expr andThen(ParseResult.Expr after) {
            Objects.requireNonNull(after);
            if (this == empty()) {
                return after;
            }
            return new Expr.ThenExpr(this, after);
        }

        record VoidConcat(Void before, Void after) implements Void {
            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                acceptFlattened(before, b);
                acceptFlattened(after, b);
                b.endBlock();
            }
        }

        record VoidSequence(List<? extends Void> statements) implements Void {
            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginBlock();
                for (Void statement : statements) {
                    acceptFlattened(statement, b);
                }
                b.endBlock();
            }
        }

        private static void acceptFlattened(Void statement, JSBytecodeRootNodeGen.Builder b) {
            if (statement instanceof VoidConcat concat) {
                acceptFlattened(concat.before, b);
                acceptFlattened(concat.after, b);
            } else if (statement instanceof VoidSequence sequence) {
                for (Void nestedStatement : sequence.statements) {
                    acceptFlattened(nestedStatement, b);
                }
            } else if (statement instanceof Expr.ThenExpr concat) {
                acceptFlattened(concat.before, b);
                acceptFlattened(concat.after, b);
            } else if (statement instanceof Expr.DiscardExpr discard) {
                acceptFlattened(discard.expr, b);
            } else if (statement instanceof Expr.Const constant) {
                acceptFlattened(constant.expr, b);
            } else if (statement instanceof MakeExpr expression) {
                acceptFlattened(expression.stmt, b);
            } else {
                statement.acceptVoid(b);
            }
        }

        static ParseResult.Void of(Void[] array) {
            return of(List.of(array));
        }

        static ParseResult.Void of(List<? extends Void> list) {
            if (list.isEmpty()) {
                return empty();
            } else if (list.size() == 1) {
                return list.get(0);
            }
            return new VoidSequence(list);
        }

        default ParseResult.Expr asUndefinedExpr() {
            return new MakeExpr(this);
        }

        default ParseResult.Void discard() {
            return this;
        }

        record MakeExpr(Void stmt) implements Expr {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                stmt.andThen(undefined()).accept(b);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                stmt.acceptVoid(b);
            }

            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b, BytecodeLabel shortCircuitLabel) {
                b.beginBlock();
                stmt.acceptVoid(b);
                undefined().accept(b, shortCircuitLabel);
                b.endBlock();
            }

            @Override
            public Expr andThen(Expr after) {
                Objects.requireNonNull(after);
                return stmt.andThen(after);
            }

            @Override
            public boolean isAlwaysUndefined() {
                return true;
            }
        }
    }

    @FunctionalInterface
    interface Bool extends Expr {
        @Override
        default boolean isBoolean() {
            return true;
        }

        record FromExpr(Expr expr) implements Bool {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                expr.accept(b);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                expr.acceptVoid(b);
            }

            @Override
            public boolean isConstant() {
                return expr.isConstant();
            }

            @Override
            public Object constantValue() {
                return expr.constantValue();
            }

            @Override
            public Expr stripTags() {
                return expr.stripTags();
            }
        }
    }

    /**
     * An expression that can be repeated without side effects before intervening guest execution.
     * Its value need not remain stable across guest code.
     */
    @FunctionalInterface
    interface RepeatableExpr extends Expr {
        @Override
        default boolean isRepeatable() {
            return true;
        }
    }

    default boolean hasSourceSection() {
        return false;
    }

    static ParseResult.Void empty() {
        return (b) -> {
            b.beginBlock();
            b.endBlock();
        };
    }

    static ParseResult.Expr undefined() {
        return b -> {
            b.emitLoadConstant(Undefined.instance);
        };
    }

    static ParseResult.Expr expr(Expr result) {
        return result;
    }

    static ParseResult.Bool bool(Bool result) {
        return result;
    }

    static ParseResult.Bool bool(Expr result) {
        if (result instanceof Bool bool) {
            return bool;
        }
        return new Bool.FromExpr(result);
    }

    default boolean isEmpty() {
        return this == empty();
    }

    default boolean isUndefined() {
        return this == undefined();
    }

    default boolean isAlwaysUndefined() {
        return this == undefined();
    }

    default boolean isBoolean() {
        return false;
    }

    default boolean isConstant() {
        return false;
    }

    default boolean isRepeatable() {
        return isConstant();
    }

    default Object constantValue() {
        return null;
    }

    default boolean hasTag(Class<?> tagClass) {
        return false;
    }

    default boolean isInstrumentable() {
        return false;
    }
}
