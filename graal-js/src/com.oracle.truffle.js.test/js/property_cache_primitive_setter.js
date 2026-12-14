/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Cached writes to missing primitive properties must observe setters subsequently added to the
 * prototype chain, in both strict and non-strict mode.
 */

load('assert.js');

for (const [prototype, primitive] of [
    [Number.prototype, 1],
    [String.prototype, 'text'],
    [Boolean.prototype, true],
    [BigInt.prototype, 1n],
    [Symbol.prototype, Symbol('test')]
]) {
    function write(value) {
        value.cacheMissSetter = 42;
    }
    function writeStrict(value) {
        'use strict';
        value.cacheMissSetter = 43;
    }

    // Cache a missing property before installing the inherited setter.
    write(primitive);
    assertThrows(() => writeStrict(primitive), TypeError);

    const calls = [];
    Object.defineProperty(prototype, 'cacheMissSetter', {
        configurable: true,
        set(value) {
            'use strict';
            assertSame(primitive, this);
            calls.push(value);
        }
    });
    try {
        for (let i = 0; i < 3; i++) {
            write(primitive);
            writeStrict(primitive);
        }
        assertSameContent([42, 43, 42, 43, 42, 43], calls);
    } finally {
        delete prototype.cacheMissSetter;
    }
}
