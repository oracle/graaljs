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

{
    let eval = globalThis.eval;
    function* evaluate() {
        const local = 42;
        return eval(yield "source");
    }

    const iterator = evaluate();
    assertSame("source", iterator.next().value);
    eval = () => "replacement";
    const { done, value } = iterator.next("local");
    assertTrue(done);
    assertSame(42, value);
}

{
    const events = [];
    const scope = {
        get eval() {
            events.push("get");
            return function (...args) {
                assertSame(scope, this);
                events.push("call");
                return args;
            };
        },
        [Symbol.unscopables]: { eval: false },
    };
    const values = {
        *[Symbol.iterator]() {
            events.push("spread");
            yield 2;
            yield 3;
        },
    };

    function* evaluate() {
        with (scope) {
            return eval((events.push("first"), 1), ...(yield "iterable"), yield "last");
        }
    }

    const iterator = evaluate();
    assertSame("iterable", iterator.next().value);
    assertSameContent(["get", "first"], events);
    scope[Symbol.unscopables].eval = true;
    assertSame("last", iterator.next(values).value);
    assertSameContent(["get", "first", "spread"], events);
    const { done, value } = iterator.next(4);
    assertTrue(done);
    assertSameContent([1, 2, 3, 4], value);
    assertSameContent(["get", "first", "spread", "call"], events);
}

async function testAwait() {
    const local = 42;
    let sourceCalls = 0;
    let release;
    const pending = new Promise(resolve => { release = resolve; });
    function source() {
        sourceCalls++;
        return "local";
    }

    const result = (async () => eval(source(), await pending))();
    assertSame(1, sourceCalls);
    release();
    assertSame(42, await result);
    assertSame(1, sourceCalls);
}
testAwait();
