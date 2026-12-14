/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Array spread preserves iterable values, including null and empty generator results.
 */

load('assert.js');

assertSameContent([1, 2, 3, 4], [1, ...[2, 3], 4]);
assertSameContent([null], [...[null]]);
assertSameContent([], [...(function* () {})()]);
assertSameContent([1, 2], [...(function* () { yield 1; yield 2; })()]);

// Exercise empty/nonempty spreads and list growth at the same array-literal sites.
function spreadValues(values) {
    return [...values];
}
function spreadWithHoles(first, second) {
    return [, ...first, , ...second, , ,];
}
const inputs = [[], [undefined], [null], [1, 2], Array.from({length: 257}, (_, i) => i)];
for (const first of inputs) {
    assertSameContent(first, spreadValues(first));
    for (const second of inputs) {
        const result = spreadWithHoles(first, second);
        const expected = new Array(first.length + second.length + 4);
        first.forEach((value, i) => { expected[1 + i] = value; });
        second.forEach((value, i) => { expected[2 + first.length + i] = value; });
        assertSameContent(expected, result);
        for (let i = 0; i < result.length; i++) {
            assertSame(i in expected, i in result);
        }
    }
}
