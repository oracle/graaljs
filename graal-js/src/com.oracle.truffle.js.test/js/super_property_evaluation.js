/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Computed super accesses and deletion evaluate keys before reporting invalid-base errors.
 */

load('assert.js');

class Base {
}

class Derived extends Base {
    deleteSuper() {
        let evaluated = false;
        assertThrows(() => delete super[evaluated = true], ReferenceError);
        assertTrue(evaluated);
    }

    readSuper() {
        return super[Object.setPrototypeOf(Derived.prototype, null)];
    }
}

const derived = new Derived();
derived.deleteSuper();
assertThrows(() => derived.readSuper(), TypeError);
