/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Returning or throwing into an unstarted generator does not execute its body.
 * @option unhandled-rejections=throw
 */

load('assert.js');

let started = 0;
function* gen() {
    started++;
    yield 1;
}

let iter = gen();
let result = iter.return(42);
assertSame(0, started);
assertSame(true, result.done);
assertSame(42, result.value);

iter = gen();
try {
    iter.throw('boom');
    fail('throw should have thrown');
} catch (e) {
    assertSame('boom', e);
}
assertSame(0, started);

let threw = 0;
function* throwingGen() {
    threw++;
    throw 'kapow';
}
iter = throwingGen();
try {
    iter.next();
    fail('first next should have thrown');
} catch (e) {
    assertSame('kapow', e);
}
assertSame(1, threw);
const completed = iter.next();
assertSame(true, completed.done);
assertSame(undefined, completed.value);
assertSame(1, threw);

async function testEmptyArrayBinding() {
    let iterations = 0;
    const source = function* () {
        iterations += 1;
    }();
    let callCount = 0;
    async function* f([]) {
        assertSame(0, iterations);
        callCount++;
    }
    await f(source).next();
    assertSame(1, callCount);
    assertSame(0, iterations);
}

testEmptyArrayBinding();
