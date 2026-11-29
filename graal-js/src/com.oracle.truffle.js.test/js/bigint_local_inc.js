/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Captured locals preserve prefix and postfix update results for BigInts and coerced values.
 */

load('assert.js');

function withCapturedBigInt(callback) {
    let n = 0n;
    callback(() => n++);
    assertSame(1n, n);
    callback(() => ++n);
    assertSame(2n, n);
    callback(() => n--);
    assertSame(1n, n);
    callback(() => --n);
    assertSame(0n, n);
}

withCapturedBigInt(function (f) { f(); });
withCapturedBigInt(function (f) { [0].forEach(f); });
withCapturedBigInt(function (f) { new BigInt64Array([0n]).forEach(f); });

let value = 0n;
let old = (function () { return value++; })();
assertSame(0n, old);
assertSame(1n, value);

function postfixCaptured(init) {
    let value = init;
    let oldValue = (function () { return value++; })();
    return [oldValue, value, typeof value];
}

assertSameContent([1, 2, 'number'], postfixCaptured('1'));
assertSameContent([1, 2, 'number'], postfixCaptured(true));
assertSameContent([0, 1, 'number'], postfixCaptured(null));
