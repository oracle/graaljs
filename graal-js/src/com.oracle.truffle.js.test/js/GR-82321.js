/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load("./assert.js");

function call(fn) {
    return fn();
}

function readPrototype(fn) {
    return fn.prototype;
}

function populateCallCache() {
    const payload = new java.awt.Point(42, 0);
    const ref = new java.lang.ref.WeakReference(payload);
    assertSame(42, call(() => payload.x));
    return ref;
}

function populatePrototypeCache() {
    const payload = new java.awt.Point(42, 0);
    const ref = new java.lang.ref.WeakReference(payload);
    function constructor() {
        return payload;
    }
    assertSame("object", typeof readPrototype(constructor));
    return ref;
}

const callRef = populateCallCache();
const prototypeRef = populatePrototypeCache();
java.lang.System.gc();
assertSame(null, callRef.get());
assertSame(null, prototypeRef.get());

// Exercise the same cache sites again after their original closures are gone.
populateCallCache();
populatePrototypeCache();
