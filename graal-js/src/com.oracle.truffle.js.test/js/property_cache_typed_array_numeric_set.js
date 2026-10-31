/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Typed-array writes to invalid canonical numeric indices must still coerce the value and propagate
 * conversion errors, in both strict and non-strict mode.
 */

load('assert.js');

function writeNaN(array, value) {
    array.NaN = value;
}
function writeInfinity(array, value) {
    return array.Infinity = value;
}
function writeNaNStrict(array, value) {
    'use strict';
    return array.NaN = value;
}
function writeInfinityStrict(array, value) {
    'use strict';
    array.Infinity = value;
}

for (const [ArrayType, converted, invalid] of [
    [Uint8Array, 42, 42n],
    [BigInt64Array, 42n, 42]
]) {
    for (const length of [0, 1]) {
        const array = new ArrayType(length);
        for (const write of [writeNaN, writeInfinity, writeNaNStrict, writeInfinityStrict]) {
            let conversions = 0;
            const value = {
                valueOf() {
                    conversions++;
                    return converted;
                }
            };
            for (let i = 0; i < 3; i++) {
                write(array, value);
                assertSame(i + 1, conversions);
            }
            assertThrows(() => write(array, Symbol('value')), TypeError);
            assertThrows(() => write(array, invalid), TypeError);
            assertThrows(() => write(array, {
                valueOf() {
                    throw new RangeError('conversion');
                }
            }), RangeError);
        }
        assertFalse(Object.hasOwn(array, 'NaN'));
        assertFalse(Object.hasOwn(array, 'Infinity'));
        if (length !== 0) {
            assertSame(ArrayType === Uint8Array ? 0 : 0n, array[0]);
        }
    }
}
