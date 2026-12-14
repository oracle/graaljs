/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Destructuring skips the value getter for elisions and closes only an unfinished iterator.
 */

load('assert.js');

function check(failAt, doneAt, expected) {
    const log = [];
    const sentinel = new Error();
    let step = 0;
    function record(name) {
        const entry = name + step;
        log.push(entry);
        if (entry === failAt) throw sentinel;
    }
    const iterable = {
        [Symbol.iterator]() { return this; },
        next() {
            step++;
            record('next');
            return {
                get done() { record('done'); return step === doneAt; },
                get value() { record('value'); return 42; }
            };
        },
        return() { log.push('close'); return {}; }
    };
    let caught;
    try {
        const [, value] = iterable;
        assertSame(doneAt ? undefined : 42, value);
    } catch (e) { caught = e; }
    assertSame(failAt ? sentinel : undefined, caught);
    assertSameContent(expected, log);
}
check(null, 0, ['next1', 'done1', 'next2', 'done2', 'value2', 'close']);
check(null, 1, ['next1', 'done1']);
check(null, 2, ['next1', 'done1', 'next2', 'done2']);
check('next1', 0, ['next1']);
check('done1', 0, ['next1', 'done1']);
check('value2', 0, ['next1', 'done1', 'next2', 'done2', 'value2']);
