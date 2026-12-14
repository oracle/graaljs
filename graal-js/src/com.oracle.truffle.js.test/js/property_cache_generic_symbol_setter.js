/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Generic strict-mode writes to Symbols must invoke inherited setters with the primitive receiver,
 * while writes to missing or getter-only properties must still throw.
 *
 * @option property-cache-limit=0
 */

'use strict';

load('assert.js');

const symbol = Symbol('receiver');
const object = {};
const calls = [];
Object.defineProperty(Symbol.prototype, 'genericSetter', {
    configurable: true,
    set(value) {
        assertSame(symbol, this);
        calls.push(value);
    }
});
try {
    for (let i = 0; i < 3; i++) {
        symbol.genericSetter = 42;
        symbol.genericSetter = 4.5;
        symbol.genericSetter = true;
        symbol.genericSetter = object;
    }
    assertSameContent([42, 4.5, true, object, 42, 4.5, true, object, 42, 4.5, true, object], calls);
} finally {
    delete Symbol.prototype.genericSetter;
}

// Failed writes must still throw in strict mode.
assertThrows(() => { symbol.genericSetter = 42; }, TypeError);
assertThrows(() => { symbol.description = 'description'; }, TypeError);
