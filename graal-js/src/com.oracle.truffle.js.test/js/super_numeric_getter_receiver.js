/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests getter receiver preservation on repeated numeric-index reads.
 */

load('assert.js');

// Repeated reads exercise the cached numeric-index path.
{
    const prototype = {get 0() { return this.value; }};
    const object = {
        __proto__: prototype,
        read() { return super[0]; },
        add() { return super[0] + 1; }
    };
    for (const value of [41, 41, 1.5, 1.5, 'value']) {
        const receiver = {value};
        assertSame(value, Reflect.apply(object.read, receiver, []));
        assertSame(value + 1, Reflect.apply(object.add, receiver, []));
    }
}
