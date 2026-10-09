/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * TDZ writes preserve RHS values and completion order, including across suspension.
 */

load('assert.js');

for (const value of [42, 1.25, true, 'text', undefined, null, {}, 42n]) {
    for (const body of [
        'return target = rhs(); let target;',
        'target = rhs(); let target;',
        'function write() { return target = rhs(); } return write(); let target;',
        'function write() { target = rhs(); } return write(); let target;'
    ]) {
        let calls = 0;
        const write = Function('rhs', body);
        assertThrows(() => write(() => { calls++; return value; }), ReferenceError);
        assertSame(1, calls);
    }
}

function* localWrite() { return target = yield 'rhs'; let target; }
function* localVoidWrite() { target = yield 'rhs'; let target; }
function capturedWrite() {
    return write();
    let target;
    function* write() { return target = yield 'rhs'; }
}
function capturedVoidWrite() {
    return write();
    let target;
    function* write() { target = yield 'rhs'; }
}
function initializedWrite() {
    let target;
    return (function* () { return target = yield 'rhs'; })();
}
function initializedVoidWrite() {
    let target;
    return (function* () { target = yield 'rhs'; return target; })();
}

for (const value of [42, 1.25, true, 'text', undefined, null, {}, 42n]) {
    for (const make of [localWrite, localVoidWrite, capturedWrite, capturedVoidWrite]) {
        const iterator = make();
        assertSame('rhs', iterator.next().value);
        assertThrows(() => iterator.next(value), ReferenceError);

        const throwing = make();
        throwing.next();
        const sentinel = new RangeError('rhs');
        let caught;
        try { throwing.throw(sentinel); } catch (error) { caught = error; }
        assertSame(sentinel, caught);

        const returning = make();
        returning.next();
        const result = returning.return(value);
        assertSame(true, result.done);
        assertSame(value, result.value);
    }
    for (const make of [initializedWrite, initializedVoidWrite]) {
        const iterator = make();
        assertSame('rhs', iterator.next().value);
        const result = iterator.next(value);
        assertSame(true, result.done);
        assertSame(value, result.value);
    }
}
