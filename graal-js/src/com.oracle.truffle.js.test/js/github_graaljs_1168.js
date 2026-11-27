/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load("assert.js");

const symbol = Symbol("kind");

for (const ArrayConstructor of [Array, Uint8Array]) {
    class Base extends ArrayConstructor {
        get kind() { return "base"; }
        set [symbol](value) { fail("Inherited setter called: " + value); }
    }

    class Derived extends Base {
        kind = "derived";
        [symbol] = "derived";
    }

    const instance = new Derived();
    for (const key of ["kind", symbol]) {
        const descriptor = Object.getOwnPropertyDescriptor(instance, key);
        assertSame("derived", descriptor.value);
        assertTrue(descriptor.writable);
        assertTrue(descriptor.enumerable);
        assertTrue(descriptor.configurable);
    }
}

class WithLength extends Array {
    length = 5;
}
assertThrows(() => new WithLength(), TypeError);

class Base {
    constructor(array) {
        return array;
    }
}

class WithIndex extends Base {
    0 = "field";
}

const sealed = Object.seal([1]);
assertThrows(() => new WithIndex(sealed), TypeError);
assertSame(1, sealed[0]);

sealed[0] = "assignment";
assertSame("assignment", sealed[0]);
