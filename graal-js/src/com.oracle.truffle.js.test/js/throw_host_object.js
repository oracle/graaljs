/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Throwing a Java host object preserves its identity in the catch handler.
 */

load('assert.js');

const IntArray = Java.type('int[]');
const hostObject = new IntArray(2);

try {
    throw hostObject;
} catch (e) {
    assertSame(hostObject, e);
}
