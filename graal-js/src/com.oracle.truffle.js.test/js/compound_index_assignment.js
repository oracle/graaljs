/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Computed assignments and updates evaluate the base and convert the property key only once.
 *
 * @option ecmascript-version=2021
 */

load('assert.js');

function createCountingKey(counter) {
    return {
        [Symbol.toPrimitive](hint) {
            assertSame('string', hint);
            counter.count++;
            return 'x';
        },
    };
}

(function testCompoundAssignment() {
    const baseCounter = {count: 0};
    const keyCounter = {count: 0};
    const obj = {x: 1};
    const key = createCountingKey(keyCounter);

    function base() {
        baseCounter.count++;
        return obj;
    }

    assertSame(3, base()[key] += 2);
    assertSame(3, obj.x);
    assertSame(1, baseCounter.count);
    assertSame(1, keyCounter.count);
})();

(function testPostfixUpdate() {
    const baseCounter = {count: 0};
    const keyCounter = {count: 0};
    const obj = {x: 1};
    const key = createCountingKey(keyCounter);

    function base() {
        baseCounter.count++;
        return obj;
    }

    assertSame(1, base()[key]++);
    assertSame(2, obj.x);
    assertSame(1, baseCounter.count);
    assertSame(1, keyCounter.count);
})();

(function testLogicalAssignment() {
    const baseCounter = {count: 0};
    const keyCounter = {count: 0};
    const obj = {x: 0};
    const key = createCountingKey(keyCounter);

    function base() {
        baseCounter.count++;
        return obj;
    }

    assertSame(42, base()[key] ||= 42);
    assertSame(42, obj.x);
    assertSame(1, baseCounter.count);
    assertSame(1, keyCounter.count);
})();

(function testRequireObjectCoercibleBeforeToPropertyKey() {
    const keyCounter = {count: 0};
    const key = createCountingKey(keyCounter);

    assertThrows(() => {
        let value = null;
        value[key] += 1;
    }, TypeError);
    assertSame(0, keyCounter.count);
})();
