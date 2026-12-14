/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Instance and static private auto-accessors initialize, read, and update their stored values.
 *
 * @option ecmascript-version=staging
 */

load('assert.js');

class C {
    accessor #x;
    accessor #y = 5;
    static accessor #z = 7;

    getX() {
        return this.#x;
    }

    setX(value) {
        this.#x = value;
    }

    getY() {
        return this.#y;
    }

    setY(value) {
        this.#y = value;
    }

    static getZ() {
        return this.#z;
    }

    static setZ(value) {
        this.#z = value;
    }
}

let c = new C();
assertSame(undefined, c.getX());
c.setX(42);
assertSame(42, c.getX());
assertSame(5, c.getY());
c.setY(43);
assertSame(43, c.getY());
assertSame(7, C.getZ());
C.setZ(44);
assertSame(44, C.getZ());
