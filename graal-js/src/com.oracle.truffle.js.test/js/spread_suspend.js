/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * @option unhandled-rejections=throw
 */

load("assert.js");

function* arrayLiteral(spread) {
    return [, ...spread(), yield "value", ...(yield "iterable"), ,];
}

function* plainCall(spread, callee) {
    return callee()(...spread(), yield "value", ...(yield "iterable"));
}

function* constructorCall(spread, callee) {
    return new (callee())(...spread(), yield "value", ...(yield "iterable"));
}

for (const evaluate of [arrayLiteral, plainCall, constructorCall]) {
    const events = [];
    const iterable = {
        *[Symbol.iterator]() {
            events.push("iterate");
            yield 1;
        },
    };
    const iterator = evaluate(() => {
        events.push("operand");
        return iterable;
    }, () => {
        events.push("callee");
        return function (...args) { return args; };
    });

    const expectedEvents = evaluate === arrayLiteral ? ["operand", "iterate"] : ["callee", "operand", "iterate"];
    assertSame("value", iterator.next().value);
    assertSameContent(expectedEvents, events);
    assertSame("iterable", iterator.next(2).value);
    const { done, value } = iterator.next([3, 4]);
    assertTrue(done);
    if (evaluate === arrayLiteral) {
        assertSame(6, value.length);
        assertFalse(Object.hasOwn(value, 0));
        assertFalse(Object.hasOwn(value, 5));
        assertSameContent([1, 2, 3, 4], value.slice(1, 5));
    } else {
        assertSameContent([1, 2, 3, 4], value);
    }
    assertSameContent(expectedEvents, events);
}

{
    function f() {}
    const values = {
        *[Symbol.iterator]() {
            throw new RangeError("iterator failed");
        },
    };
    function* call() {
        return f(...values, yield "unreachable");
    }
    function* construct() {
        return new f(...values, yield "unreachable");
    }

    assertThrows(() => call().next(), RangeError);
    assertThrows(() => construct().next(), RangeError);
}

async function testAwait() {
    const iterable = [1];
    let release;
    const pending = new Promise(resolve => { release = resolve; });
    function f(...args) { return args; }

    const result = (async () => f(...iterable, await pending))();
    iterable[0] = 3;
    release(2);
    assertSameContent([1, 2], await result);
}
testAwait();
