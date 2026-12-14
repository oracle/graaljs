/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Calls through super getters preserve the derived receiver for named and computed properties.
 */

load('assert.js');

for (const expression of [
    'super.foo(argument())',
    '(super.foo)(argument())',
    'super.foo?.(argument())',
    'super["foo"](argument())',
    'super[0](argument())',
    'super[0]?.(argument())',
    'super[key()](argument())',
    'super[key()]?.(argument())',
    'super.foo(...[argument()])',
]) {
    const events = [];
    let receiver;
    const prototype = {};
    function getter() {
        assertSame(receiver, this);
        events.push('get');
        return function(value) {
            assertSame(receiver, this);
            events.push('call');
            return this.marker + value;
        };
    }
    Object.defineProperty(prototype, 'foo', {get: getter});
    Object.defineProperty(prototype, '0', {get: getter});
    function argument() {
        events.push('argument');
        return 1;
    }
    function key() {
        events.push('key');
        return 0;
    }
    const object = eval('({ __proto__: prototype, marker: 10, run() { return ' + expression + '; } })');
    for (let i = 0; i < 6; i++) {
        receiver = i % 2 === 0 ? object : {marker: 20};
        events.length = 0;
        assertSame(receiver.marker + 1, Reflect.apply(object.run, receiver, []));
        assertSame(expression.includes('key()') ? 'key,get,argument,call' : 'get,argument,call', events.join(','));
    }
}

{
    let gets = 0;
    let argumentsEvaluated = 0;
    let receiver;
    const prototype = {
        get foo() {
            assertSame(receiver, this);
            gets++;
            return undefined;
        }
    };
    const object = {
        __proto__: prototype,
        run() { return super.foo?.(++argumentsEvaluated); }
    };
    for (let i = 0; i < 3; i++) {
        receiver = {};
        assertSame(undefined, Reflect.apply(object.run, receiver, []));
    }
    assertSame(3, gets);
    assertSame(0, argumentsEvaluated);
}

{
    let receiver;
    let useBuiltinApply = true;
    const prototype = {
        get apply() {
            assertSame(receiver, this);
            if (useBuiltinApply) {
                return Function.prototype.apply;
            }
            return function(thisArg, args) {
                assertSame(receiver, this);
                return this.marker + args[0];
            };
        }
    };
    const object = {
        __proto__: prototype,
        run() { return super.apply(null, arguments); }
    };
    for (let i = 0; i < 4; i++) {
        useBuiltinApply = i < 2;
        receiver = Object.assign(function(value) { return 20 + value; }, {marker: 20});
        assertSame(21, Reflect.apply(object.run, receiver, [1]));
    }
}

// Receiver-aware calls must not replace the evaluated key of optional delete expressions.
{
    const object = {foo: 1, '[object Object]': 2};
    assertThrows(() => (delete object?.foo)(), TypeError);
    assertFalse('foo' in object);
    assertSame(2, object['[object Object]']);
}
