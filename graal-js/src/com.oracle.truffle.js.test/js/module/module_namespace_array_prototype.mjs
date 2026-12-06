/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load('../assert.js');

import * as namespace from './module_namespace_array_prototype.mjs';
export { exportedValue as '1' };

const array = Object.setPrototypeOf([42], namespace);

function assertWriteRejected(array, index) {
    assertFalse(Reflect.set(array, index, 99));
    assertThrows(() => { array[index] = 99; }, TypeError);
    assertFalse(Object.hasOwn(array, index));
}

assertWriteRejected(array, 2);
assertWriteRejected(array, 1);
const exportedValue = 7;
assertWriteRejected(array, 1);
assertSame(7, array[1]);

array[0] = 8;
assertSame(8, array[0]);
assertSame(1, array.length);

for (const result of [[], [42], /(a)/.exec('a'), /(a)/d.exec('a').indices]) {
    const length = result.length;
    Object.setPrototypeOf(result, namespace);
    for (const index of [0x7fffffff, 0x80000000, 0xfffffffe]) {
        assertWriteRejected(result, index);
    }
    assertSame(length, result.length);
}

const largeArray = Object.setPrototypeOf(new Array(0x80000000), namespace);
assertWriteRejected(largeArray, 2);
assertSame(0x80000000, largeArray.length);
