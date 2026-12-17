/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

// @option ecmascript-version=staging

load("assert.js");

const symbol = Symbol("class");
let keyConversions = 0;
const key = {
    [Symbol.toPrimitive]() {
        keyConversions++;
        return symbol;
    },
};

function* defineClass() {
    return {
        [key]: class extends (yield "base") {
            [yield "method"]() { return 42; }
            static inferredName = this.name;
            static name = "renamed";
        },
    }[symbol];
}

const iterator = defineClass();
assertSame("base", iterator.next().value);
assertSame("method", iterator.next(Object).value);
const result = iterator.next("m");
assertTrue(result.done);
assertSame("[class]", result.value.inferredName);
assertSame("renamed", result.value.name);
assertSame(42, new result.value().m());
assertSame(1, keyConversions);

function* defineDecoratedClass() {
    return {
        ["C"]: @(yield "decorator") class {
            static #value = 42;
            static getValue() { return this.#value; }
            static inferredName = this.name;
            [yield "method"]() {}
        },
    }.C;
}

let decoratorCalls = 0;
function observeName(value) {
    assertSame("C", value.name);
    decoratorCalls++;
}

const decoratedIterator = defineDecoratedClass();
assertSame("decorator", decoratedIterator.next().value);
assertSame("method", decoratedIterator.next(observeName).value);
const decoratedResult = decoratedIterator.next("m");
assertTrue(decoratedResult.done);
assertSame("C", decoratedResult.value.inferredName);
assertSame(42, decoratedResult.value.getValue());
assertSame(1, decoratorCalls);
