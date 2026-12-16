/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Private undefined declarations and first assignments must preserve field semantics.
 * @option ecmascript-version=2024
 */
load('assert.js');

(function initializationOrder() {
    const events = [];
    class C {
        #x;
        before = (() => {
            assertTrue(#x in this);
            assertFalse(#y in this);
            assertSame(undefined, this.#x);
            assertThrows(() => this.#y, TypeError);
            this.#x = 42;
            events.push(this.#x);
            return 'before';
        })();
        #y = undefined;
        after = (() => { assertTrue(#y in this); return 'after'; })();
        get values() { return [this.#x, this.#y]; }
    }
    const object = new C();
    assertSame('42,', object.values.join(','));
    assertSame('42', events.join(','));
    assertSame('before,after', Reflect.ownKeys(object).join(','));
    assertSame('{"before":"before","after":"after"}', JSON.stringify(object));
})();

(function inheritanceAndValues() {
    class Base {
        #x;
        set base(value) { this.#x = value; }
        get base() { return this.#x; }
    }
    class Derived extends Base {
        #x;
        constructor(value) { super(); this.#x = value; this.base = value; }
        set value(value) { this.#x = value; }
        get value() { return this.#x; }
    }
    const values = [undefined, 1000, 0.5, -0, NaN, Infinity, -Infinity, 2**40, null, {}, 'text', true, 1n, Symbol('value')];
    const retained = [];
    for (let r = 0; r < 100; r++) {
        for (const value of values) {
            const object = new Derived(value);
            assertSame(value, object.base);
            assertSame(value, object.value);
            retained.push([object, value]);
        }
    }
    for (const [object, value] of retained) {
        assertSame(value, object.base);
        assertSame(value, object.value);
        object.value = undefined;
        assertSame(undefined, object.value);
        assertSame(value, object.base);
    }
    const instance = new Derived(undefined);
    for (const value of values) { instance.value = value; assertSame(value, instance.value); }
    assertThrows(() => Object.getOwnPropertyDescriptor(Derived.prototype, 'value').get.call({}), TypeError);
    assertThrows(() => Object.getOwnPropertyDescriptor(Derived.prototype, 'value').set.call({}, 42), TypeError);
})();

(function stampingAndNonExtensibleObjects() {
    class Return { constructor(object) { return object; } }
    class Stamp extends Return {
        #x;
        static has(object) { return #x in object; }
        static get(object) { return object.#x; }
        static set(object, value) { object.#x = value; }
    }
    for (const freeze of [Object.preventExtensions, Object.seal, Object.freeze]) {
        const before = {};
        new Stamp(before);
        freeze(before);
        Stamp.set(before, 1000);
        assertTrue(Stamp.has(before));
        assertSame(1000, Stamp.get(before));
        assertThrows(() => new Stamp(before), TypeError);
        assertSame(1000, Stamp.get(before));

        const after = freeze({});
        new Stamp(after);
        assertTrue(Stamp.has(after));
        assertSame(undefined, Stamp.get(after));
        Stamp.set(after, 0.5);
        assertSame(0.5, Stamp.get(after));
    }
    let traps = 0;
    const proxy = new Proxy({}, {
        get() { traps++; }, set() { traps++; }, defineProperty() { traps++; },
        deleteProperty() { traps++; }, isExtensible() { traps++; }
    });
    new Stamp(proxy);
    assertSame(undefined, Stamp.get(proxy));
    Stamp.set(proxy, 42);
    assertSame(42, Stamp.get(proxy));
    assertThrows(() => new Stamp(proxy), TypeError);
    assertSame(0, traps);

    class Partial extends Return {
        #first;
        #second = (() => { throw new Error('initializer'); })();
        static first(object) { return #first in object; }
        static second(object) { return #second in object; }
    }
    const partial = {};
    assertThrows(() => new Partial(partial), Error);
    assertTrue(Partial.first(partial));
    assertFalse(Partial.second(partial));
    assertThrows(() => new Partial(partial), TypeError);
})();

(function staticFieldsAndFactories() {
    class Static {
        static #x;
        static get value() { return this.#x; }
        static set value(value) { this.#x = value; }
    }
    assertSame(undefined, Static.value);
    for (const value of [1000, 0.5, -0, undefined, {}, NaN]) { Static.value = value; assertSame(value, Static.value); }
    class Derived extends Static {}
    assertThrows(() => Derived.value, TypeError);
    assertThrows(() => { Derived.value = 42; }, TypeError);
    const factory = () => class {
        #x;
        constructor(value) { this.#x = value; }
        get value() { return this.#x; }
        static has(object) { return #x in object; }
    };
    const classes = Array.from({length: 30}, factory);
    const instances = classes.map((C, i) => new C(i + 0.5));
    for (let i = 0; i < classes.length; i++) {
        assertSame(i + 0.5, instances[i].value);
        for (let j = 0; j < classes.length; j++) assertSame(i === j, classes[i].has(instances[j]));
    }
})();
