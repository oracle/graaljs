/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * JSAdapter construction preserves arguments, receivers, handler results, and evaluation order.
 *
 * @option nashorn-compat=true
 * @option ecmascript-version=2015
 */

load('../assert.js');

const shapes = [
    [target => new target(), []],
    [target => new target(1), [1]],
    [target => new target(1, 2), [1, 2]],
    [target => new target(1, 2, 3), [1, 2, 3]],
    [target => new target(...[]), []],
    [target => new target(...[1]), [1]],
    [target => new target(...[1, 2, 3]), [1, 2, 3]],
    [target => new target(1, ...[2], 3), [1, 2, 3]],
];

for (const [construct, expectedArgs] of shapes) {
    const adaptee = {};
    const adapter = new JSAdapter(adaptee);
    let result;
    let calls = 0;
    adaptee.__new__ = function(...args) {
        assertSame(adapter, this);
        assertSameContent(expectedArgs, args);
        calls++;
        return result;
    };

    function Ordinary(...args) {
        this.args = args;
    }

    assertThrows(() => construct({}), TypeError);
    for (const value of [undefined, null, 42, 'value', adapter, {}]) {
        result = value;
        assertSame(value, construct(adapter));
        assertSameContent(expectedArgs, construct(Ordinary).args);
        assertSameContent(expectedArgs, construct(new Proxy(Ordinary, {})).args);
    }
    assertSame(6, calls);

    for (const handler of [undefined, null, 42, new Proxy(function() { fail(); }, {})]) {
        adaptee.__new__ = handler;
        assertSame(undefined, construct(adapter));
    }

    const error = new Error('handler');
    adaptee.__new__ = function() { throw error; };
    try {
        construct(adapter);
        fail('Expected the handler to throw');
    } catch (caught) {
        assertSame(error, caught);
    }
}

for (const spread of [false, true]) {
    const log = [];
    let handler;
    const adapter = new JSAdapter({
        get __new__() {
            log.push('get');
            return handler;
        }
    });
    function target() {
        log.push('target');
        return adapter;
    }
    function argument() {
        log.push('argument');
        handler = function(value) {
            log.push('call');
            assertSame(adapter, this);
            return value;
        };
        return 42;
    }
    const result = spread ? new (target())(...[argument()]) : new (target())(argument());
    assertSame(42, result);
    assertSameContent(['target', 'argument', 'get', 'call'], log);

    assertThrows(() => Reflect.construct(adapter, []), TypeError);
    assertThrows(() => Reflect.construct(function() {}, [], adapter), TypeError);
    assertThrows(() => new (new Proxy(adapter, {}))(), TypeError);
}
