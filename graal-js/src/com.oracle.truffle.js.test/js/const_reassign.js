/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Updates to const bindings throw after performing the required value conversions.
 */

load('assert.js');

assertThrows(() => {
    const i = 4;
    i++;
}, TypeError);

assertThrows(() => {
    for (const i = 0; i < 1; i++) {
    }
}, TypeError);

let sideEffects = 0;
assertThrows(() => {
    const value = {
        [Symbol.toPrimitive]() {
            sideEffects++;
            return 41;
        }
    };
    value += 1;
}, TypeError);
assertSame(1, sideEffects);
