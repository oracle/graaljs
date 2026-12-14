/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Strict writes to a Symbol must convert the computed key before reporting a failed write
 * and pass the primitive Symbol as `this` when an inherited setter handles the write.
 */

'use strict';

load('./assert.js');

const symbol = Symbol('receiver');
let conversions = 0;
const key = {
    toString() {
        conversions++;
        return 'missing';
    }
};
assertThrows(() => { symbol[key] = 1; }, TypeError);
assertSame(1, conversions);

const error = new Error('key conversion failed');
const throwingKey = { [Symbol.toPrimitive]() { throw error; } };
let caught;
try {
    symbol[throwingKey] = 1;
} catch (e) {
    caught = e;
}
assertSame(error, caught);

const index = 7;
let stored;
Object.defineProperty(Symbol.prototype, index, {
    configurable: true,
    set(value) {
        assertSame(symbol, this);
        stored = value;
    }
});
try {
    symbol[index] = 42;
    assertSame(42, stored);
} finally {
    delete Symbol.prototype[index];
}
