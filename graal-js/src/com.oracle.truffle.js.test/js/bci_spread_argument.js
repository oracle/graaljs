/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Bytecode spread calls enforce the user-argument limit without counting internal call slots.
 *
 * @option bci=true
 * @option function-arguments-limit=3
 */

load('assert.js');

function sum3(a, b, c = 0) {
    return a + b + c;
}

assertSame(70, sum3(...[10, 20, 40]));
assertSame(30, sum3(...[10, 20]));
assertSame(43, sum3(1, ...[2, 40]));
assertThrows(() => sum3(...[1, 2, 3, 4]), RangeError);
assertThrows(() => new sum3(...[1, 2, 3, 4]), RangeError);

let sideEffects = 0;
const iterable = {
    [Symbol.iterator]() {
        sideEffects++;
        return [7, 8][Symbol.iterator]();
    },
};
assertSame(15, sum3(...iterable));
assertSame(1, sideEffects);
