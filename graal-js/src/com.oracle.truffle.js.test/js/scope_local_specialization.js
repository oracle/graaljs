/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Captured locals retain values across type changes, numeric overflow, TDZ checks, and suspension.
 *
 * @option debug-builtin
 */

load('assert.js');

function createCell(initialValue) {
    let value = initialValue;
    return {
        read() {
            return value;
        },
        write(newValue) {
            return value = newValue;
        },
        writeVoid(newValue) {
            value = newValue;
        },
        postIncrement() {
            return value++;
        },
        preIncrement() {
            return ++value;
        }
    };
}

let cell = createCell(1);
assertSame(1, cell.read());
assertSame(2, cell.write(2));
assertSame(2, cell.read());
cell.writeVoid(2.5);
assertSame(2.5, cell.read());
assertSame('value', cell.write('value'));
assertSame('value', cell.read());
cell.writeVoid(3);
assertSame(3, cell.read());

function createOverflowCell() {
    let value = 2147483647;
    return {
        read() {
            return value;
        },
        postIncrement() {
            return value++;
        },
        preIncrement() {
            return ++value;
        }
    };
}

let overflowCell = createOverflowCell();
assertSame(2147483647, overflowCell.postIncrement());
assertSame(2147483648, overflowCell.read());
assertSame(2147483649, overflowCell.preIncrement());
assertSame(2147483649, overflowCell.read());

let bigIntCell = createCell(1n);
assertSame(1n, bigIntCell.postIncrement());
assertSame(2n, bigIntCell.read());
assertSame(3n, bigIntCell.preIncrement());
assertSame(3n, bigIntCell.read());

function createSafeIntegerCell() {
    let value = 0;
    return {
        read() {
            return value;
        },
        write(newValue) {
            value = newValue;
        },
        postIncrement() {
            return value++;
        }
    };
}

let safeIntegerCell = createSafeIntegerCell();
safeIntegerCell.write(Debug.createSafeInteger(9007199254740990));
assertSame(9007199254740990, safeIntegerCell.read());
assertSame(9007199254740990, safeIntegerCell.postIncrement());
assertSame(9007199254740991, safeIntegerCell.read());

function checkCapturedTDZ() {
    let read = () => value;
    assertThrows(read, ReferenceError);
    let value = 42;
    assertSame(42, read());
}
checkCapturedTDZ();

function* generator() {
    let value = 1;
    let read = () => value;
    yield read();
    value = 2;
    yield read();
}
assertSameContent([1, 2], Array.from(generator()));
