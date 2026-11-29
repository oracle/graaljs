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

import java.util.function.Supplier;

import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.bytecode.StackValue;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;

interface ScopedValue extends ParseResult.Expr {

    boolean USE_SCOPED_STACK_VALUES = Boolean.parseBoolean(System.getProperty("truffle.js.stackvalues", "true"));

    static ScopedValue create(String name) {
        return USE_SCOPED_STACK_VALUES ? new Stack() : new Local(name);
    }

    void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value);

    void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value, BytecodeLabel shortCircuitLabel);

    ParseResult.Expr emitWrite(ParseResult.Expr value);

    ParseResult.Expr emitWrite(ParseResult.Expr value, BytecodeLabel shortCircuitLabel);

    ParseResult.Void emitStore(ParseResult.Expr value);

    ParseResult.Void emitStore(ParseResult.Expr value, BytecodeLabel shortCircuitLabel);

    final class Stack implements ScopedValue {
        private StackValue stackValue;

        @Override
        public void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value) {
            b.beginBindStackValue();
            value.accept(b);
            stackValue = b.endBindStackValue();
        }

        @Override
        public void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            b.beginBindStackValue();
            value.accept(b, shortCircuitLabel);
            stackValue = b.endBindStackValue();
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr value) {
            return (b) -> {
                assert stackValue != null;
                b.beginBlock();
                b.beginStoreStackValue(stackValue);
                value.accept(b);
                b.endStoreStackValue();
                b.emitLoadStackValue(stackValue);
                b.endBlock();
            };
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            return (b) -> {
                assert stackValue != null;
                b.beginBlock();
                b.beginStoreStackValue(stackValue);
                value.accept(b, shortCircuitLabel);
                b.endStoreStackValue();
                b.emitLoadStackValue(stackValue);
                b.endBlock();
            };
        }

        @Override
        public ParseResult.Void emitStore(ParseResult.Expr value) {
            return (b) -> {
                assert stackValue != null;
                b.beginStoreStackValue(stackValue);
                value.accept(b);
                b.endStoreStackValue();
            };
        }

        @Override
        public ParseResult.Void emitStore(ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            return (b) -> {
                assert stackValue != null;
                b.beginStoreStackValue(stackValue);
                value.accept(b, shortCircuitLabel);
                b.endStoreStackValue();
            };
        }

        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            assert stackValue != null;
            b.emitLoadStackValue(stackValue);
        }
    }

    final class Local implements ScopedValue, Supplier<BytecodeLocal> {
        private final String name;
        private BytecodeLocal local;

        Local(String name) {
            this.name = name;
        }

        private void create(JSBytecodeRootNodeGen.Builder b) {
            local = b.createLocal(name, null);
        }

        @Override
        public BytecodeLocal get() {
            assert local != null;
            return local;
        }

        @Override
        public void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value) {
            create(b);
            b.beginStoreLocal(local);
            value.accept(b);
            b.endStoreLocal();
        }

        @Override
        public void bind(JSBytecodeRootNodeGen.Builder b, ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            create(b);
            b.beginStoreLocal(local);
            value.accept(b, shortCircuitLabel);
            b.endStoreLocal();
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr value) {
            return (b) -> {
                assert local != null;
                b.beginTeeLocal(local);
                value.accept(b);
                b.endTeeLocal();
            };
        }

        @Override
        public ParseResult.Expr emitWrite(ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            return (b) -> {
                assert local != null;
                b.beginTeeLocal(local);
                value.accept(b, shortCircuitLabel);
                b.endTeeLocal();
            };
        }

        @Override
        public ParseResult.Void emitStore(ParseResult.Expr value) {
            return (b) -> {
                assert local != null;
                b.beginStoreLocal(local);
                value.accept(b);
                b.endStoreLocal();
            };
        }

        @Override
        public ParseResult.Void emitStore(ParseResult.Expr value, BytecodeLabel shortCircuitLabel) {
            return (b) -> {
                assert local != null;
                b.beginStoreLocal(local);
                value.accept(b, shortCircuitLabel);
                b.endStoreLocal();
            };
        }

        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            assert local != null;
            b.emitLoadLocal(local);
        }
    }
}
