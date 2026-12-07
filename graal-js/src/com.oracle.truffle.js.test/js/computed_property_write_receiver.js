/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

'use strict';

load('assert.js');

for (const base of [[1], new Uint8Array([1])]) {
    const receiver = {
        __proto__: base,
        setIndex(index, value) {
            super[index] = value;
        }
    };

    receiver.setIndex(0, 256);
    assertSame(1, base[0]);
    assertTrue(Object.hasOwn(receiver, 0));
    assertSame(256, receiver[0]);

    let conversions = 0;
    const key = {
        [Symbol.toPrimitive]() {
            conversions++;
            return '0';
        }
    };
    const value = {valueOf() { fail('Unexpected value coercion'); }};
    receiver.setIndex(key, value);
    assertSame(1, conversions);
    assertSame(1, base[0]);
    assertSame(value, receiver[0]);

    receiver.setIndex(1, value);
    assertSame(1, base.length);
    if (Array.isArray(base)) {
        assertSame(value, receiver[1]);
    } else {
        assertFalse(Object.hasOwn(receiver, 1));
    }
}
