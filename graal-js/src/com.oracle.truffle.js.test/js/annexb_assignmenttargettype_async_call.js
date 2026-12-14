/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Assignments to calls named async produce runtime ReferenceErrors in non-strict code.
 */

load('assert.js');

function async() {}

assertThrows(() => {
    async() = 1;
}, ReferenceError, 'Invalid left-hand side');

assertThrows(() => {
    async() += 1;
}, ReferenceError, 'Invalid left-hand side');

assertThrows(() => {
    async()++;
}, ReferenceError, 'Invalid left-hand side');

assertThrows(() => {
    ++async();
}, ReferenceError, 'Invalid left-hand side');

assertThrows(() => {
    for (async() in [1]) {}
}, ReferenceError, 'Invalid left-hand side');

assertThrows(() => {
    for (async() of [1]) {}
}, ReferenceError, 'Invalid left-hand side');
