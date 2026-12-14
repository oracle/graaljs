/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Local updates preserve numeric conversions, BigInt results, and values beyond the int range.
 */

load('assert.js');

function postfixIncrement(value) {
    let oldValue = value++;
    return [oldValue, value];
}

function prefixIncrement(value) {
    let newValue = ++value;
    return [newValue, value];
}

function postfixDecrement(value) {
    let oldValue = value--;
    return [oldValue, value];
}

function prefixDecrement(value) {
    let newValue = --value;
    return [newValue, value];
}

assertSameContent([1, 2], postfixIncrement(1));
assertSameContent([1.5, 2.5], postfixIncrement(1.5));
assertSameContent([1, 2], postfixIncrement(true));
assertSameContent([1, 2], postfixIncrement('1'));
assertSameContent([1n, 2n], postfixIncrement(1n));
assertSameContent([2147483647, 2147483648], postfixIncrement(2147483647));

assertSameContent([2, 2], prefixIncrement(1));
assertSameContent([2n, 2n], prefixIncrement(1n));
assertSameContent([2147483648, 2147483648], prefixIncrement(2147483647));

assertSameContent([1, 0], postfixDecrement(1));
assertSameContent([1n, 0n], postfixDecrement(1n));
assertSameContent([-2147483648, -2147483649], postfixDecrement(-2147483648));

assertSameContent([0, 0], prefixDecrement(1));
assertSameContent([0n, 0n], prefixDecrement(1n));
assertSameContent([-2147483649, -2147483649], prefixDecrement(-2147483648));

let conversionCount = 0;
let converted = {
    valueOf() {
        conversionCount++;
        return 41;
    }
};
assertSameContent([41, 42], postfixIncrement(converted));
assertSame(1, conversionCount);
