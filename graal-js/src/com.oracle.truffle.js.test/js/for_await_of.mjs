/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * For-await-of consumes sync iterables and closes async and destructuring iterators correctly.
 */

function assertSame(expected, actual, message = `Expected ${expected} but got ${actual}`) {
    if (!Object.is(expected, actual)) {
        throw new Error(message);
    }
}

let sum = 0;
for await (const x of [42, 211]) {
    sum += x;
}
assertSame(253, sum, 'for-await-of should consume synchronous iterables');

let returnGets = 0;
const asyncIterable = {
    [Symbol.asyncIterator]() {
        let done = false;
        return {
            next() {
                if (done) {
                    return {done: true};
                }
                done = true;
                return {done: false, value: 1};
            },
            get return() {
                returnGets++;
                return null;
            },
        };
    },
};

let iterationSum = 0;
for await (const x of asyncIterable) {
    iterationSum += x;
    break;
}
assertSame(1, iterationSum, 'loop body should execute before break');
assertSame(1, returnGets, 'AsyncIteratorClose should consult return exactly once on break');

const inner = (function* () {
    yield 1;
    yield 2;
})();

for await (const [,] of [inner]) {
    break;
}
assertSame(true, inner.next().done, 'destructuring should close the inner iterator');
