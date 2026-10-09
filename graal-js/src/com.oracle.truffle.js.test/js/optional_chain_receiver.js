/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Optional method calls preserve receivers through grouping and computed accesses.
 */

load('assert.js');

assertSame('Symbol(Symbol.iterator)', ((...args) => args[1]?.toString())(0, Symbol.iterator, 2));

const object = {
    array: [{
        method() {
            return this;
        },
    }],
};
assertSame(object.array[0], object.array[0]?.method());

let sideEffects = 0;
const index = {
    toString() {
        sideEffects++;
        return '0';
    },
};
assertSame(object.array[0], object.array[index]?.method());
assertSame(1, sideEffects);
