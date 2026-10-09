/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests that class heritage and computed property names are evaluated in strict mode,
 * including in classes with private fields.
 */

load('assert.js');

assertThrows(() => {
    class C extends (Object.preventExtensions({}).property = 42) {
    }
}, TypeError);

assertThrows(() => {
    class C {
        [Object.preventExtensions({}).property = 42]() {
        }
    }
}, TypeError);

assertThrows(() => {
    class C {
        #privateField;

        [Object.preventExtensions({}).property = 42]() {
        }
    }
}, TypeError);

// Exercise the valid and invalid prototype branches at the same heritage site.
function derive(parent) {
    return class extends parent {};
}
function Parent() {}
assertSame(Parent.prototype, Object.getPrototypeOf(derive(Parent).prototype));
for (const invalid of [42, undefined, true, 'prototype']) {
    Parent.prototype = invalid;
    assertThrows(() => derive(Parent), TypeError);
}
Parent.prototype = null;
assertSame(null, Object.getPrototypeOf(derive(Parent).prototype));
Parent.prototype = {};
assertSame(Parent.prototype, Object.getPrototypeOf(derive(Parent).prototype));
