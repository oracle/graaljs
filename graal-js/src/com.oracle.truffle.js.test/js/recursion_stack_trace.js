/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Stack overflows through recursive calls and generator iteration propagate as RangeError.
 */

// Ensure generator classes are initialized before triggering stack overflow.
function* initGen() {
    yield -1;
}
for (let _ of initGen()) {
}

function* initThrowingGen() {
    throw new RangeError();
}
try {
    for (let _ of initThrowingGen()) {
    }
} catch (_) {
}

function recursiveEval() {
    recursiveEval();
}

try {
    recursiveEval();
} catch (e) {
    if (!(e instanceof RangeError)) {
        throw e;
    }
}

function* generator() {
    recurseThroughGenerator();
    yield 1;
}

function recurseThroughGenerator() {
    function runGenerator() {
        for (var value of generator()) {
            value;
        }
    }
    runGenerator();
}

// Unwind the recursive generator calls before handling the error.
try {
    recurseThroughGenerator();
} catch (e) {
    if (!(e instanceof RangeError)) {
        throw e;
    }
}
