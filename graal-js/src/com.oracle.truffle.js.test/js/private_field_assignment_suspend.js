/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * @option unhandled-rejections=throw
 */

load("assert.js");

class Counter {
    #value = 1;

    get value() {
        return this.#value;
    }

    static *assign(base) {
        return base().#value = yield "value";
    }

    static *add(base) {
        return base().#value += yield "value";
    }

    static async assignAsync(base, value) {
        return base().#value = await value;
    }
}

for (const [assign, expected] of [[Counter.assign, 42], [Counter.add, 43]]) {
    const original = new Counter();
    const replacement = new Counter();
    let target = original;
    let baseCalls = 0;
    const iterator = assign(() => {
        baseCalls++;
        return target;
    });

    assertSame("value", iterator.next().value);
    assertSame(1, baseCalls);
    assertSame(1, original.value);
    target = replacement;
    const { done, value } = iterator.next(42);
    assertTrue(done);
    assertSame(expected, value);
    assertSame(1, baseCalls);
    assertSame(expected, original.value);
    assertSame(1, replacement.value);
}

{
    class ReturnObject {
        constructor(object) {
            return object;
        }
    }

    class Stamp extends ReturnObject {
        set #x(value) {
            this.value = value;
        }

        static *assign(object) {
            return object.#x = yield "value";
        }

        static assignSync(object, rhs) {
            return object.#x = rhs();
        }
    }

    const object = {};
    const iterator = Stamp.assign(object);
    assertSame("value", iterator.next().value);
    new Stamp(object);
    const { done, value } = iterator.next(42);
    assertTrue(done);
    assertSame(42, value);
    assertSame(42, object.value);

    const syncObject = {};
    assertSame(43, Stamp.assignSync(syncObject, () => {
        new Stamp(syncObject);
        return 43;
    }));
    assertSame(43, syncObject.value);
}

async function testAwait() {
    const original = new Counter();
    let target = original;
    let release;
    const pending = new Promise(resolve => { release = resolve; });

    const result = Counter.assignAsync(() => target, pending);
    target = null;
    release(42);
    assertSame(42, await result);
    assertSame(42, original.value);
}
testAwait();
