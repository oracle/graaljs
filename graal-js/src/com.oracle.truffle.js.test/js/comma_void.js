/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/** Comma and void preserve evaluation order and abrupt completions, including across yield. */

load('assert.js');

const log = [];
function mark(value) {
    log.push(value);
    return value;
}
function stop() { throw new RangeError('stop'); }

for (const value of [42, 1.25, {}, undefined]) {
    assertSame(value, (mark('left'), mark(value)));
    assertSame(undefined, void mark('void'));
    assertSameContent(['left', value, 'void'], log);
    log.length = 0;
}
assertThrows(() => (void stop(), mark('unreachable')), RangeError);
assertSame(0, log.length);

function* suspended() {
    return (void (yield 'left'), yield 'right');
}
const gen = suspended();
assertSame('left', gen.next().value);
assertSame('right', gen.next(1).value);
const result = gen.next(2);
assertTrue(result.done);
assertSame(2, result.value);
