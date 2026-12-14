/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Closures capture the correct per-iteration bindings in loop initializers, tests, and updates.
 */

load('assert.js');

let closures = [];
for (let i = 0, f = function() { return i; }; i < 5; ++i) {
    closures.push(f);
}
for (let k = 0; k < closures.length; ++k) {
    assertSame(0, closures[k]());
}

var probeBefore, probeTest, probeIncr, probeBody;
var run = true;

for (let x = 'outside', _ = probeBefore = function() { return x; };
                run && (x = 'inside', probeTest = function() { return x; });
                probeIncr = function() { return x; }) {
    probeBody = function() { return x; };
    run = false;
}

assertSame('outside', probeBefore());
assertSame('inside', probeTest());
assertSame('inside', probeBody());
assertSame('inside', probeIncr());
