/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Nested and computed method calls preserve their receivers.
 */

load('assert.js');

const obj = {
    outer: {
        name: 'outer',
        getName() {
            return this.name;
        },
        inner: {
            name: 'inner',
            getName() {
                return this.name;
            },
        },
    },
};

assertSame('outer', obj.outer.getName());
assertSame('outer', obj['outer'].getName());
assertSame('outer', obj.outer['getName']());
assertSame('outer', obj['outer']['getName']());

assertSame('inner', obj.outer.inner.getName());
assertSame('inner', obj.outer['inner'].getName());
assertSame('inner', obj.outer.inner['getName']());
assertSame('inner', obj['outer']['inner']['getName']());

const hasOwn = Function.prototype.call.bind(Object.prototype.hasOwnProperty);
assertSame(true, Object.prototype.hasOwnProperty.call({a: 1}, 'a'));
assertSame(false, Object.prototype.hasOwnProperty.call({a: 1}, 'b'));
assertSame(true, hasOwn({a: 1}, 'a'));
assertSame(false, hasOwn({a: 1}, 'b'));

const iterableHolder = {
    values: [11, 22],
};
assertSame(11, iterableHolder.values[Symbol.iterator]().next().value);
assertSame(11, iterableHolder['values'][Symbol.iterator]().next().value);
