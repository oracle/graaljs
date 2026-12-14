/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

// OSR must not expose the parent frame as a missing parameter, rest element, or forwarded argument.
const iterations = 32768;
const marker = {};

function hotParameters(first, second = marker, ...rest) {
    for (let i = 0; i < iterations; i++) {
        if (first !== 1 || second !== marker || rest.length !== 0) throw new Error('parameters');
    }
}

function hotRest(first, ...rest) {
    for (let i = 0; i < iterations; i++) {
        if (first !== 1 || rest.length !== 2 || rest[0] !== undefined || rest[1] !== marker) throw new Error('rest');
    }
}

function checkForwarded() {
    if (arguments.length !== 2 || arguments[0] !== undefined || arguments[1] !== marker) throw new Error('forwarded arguments');
}

// No formal parameters: this makes the lazy f.apply(_, arguments) lowering applicable.
function hotForward() {
    for (let i = 0; i < iterations; i++) checkForwarded.apply(null, arguments);
}

function hotFallback() {
    'use strict';
    for (let i = 0; i < iterations; i++) {}
    return checkForwarded.apply(null, arguments);
}

hotParameters(1);
hotRest(1, undefined, marker);
hotForward(undefined, marker);
checkForwarded.apply = (_, args) => args;
const args = hotFallback();
if (Object.prototype.toString.call(args) !== '[object Arguments]' || args.length !== 0) throw new Error('materialized arguments');
print('OSR arguments OK');
