/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Even when receiver shapes share a field location, public field initialization must reject
 * non-configurable properties and make configurable non-enumerable properties enumerable.
 */

load('./assert.js');

class Base {
    constructor(receiver) {
        return receiver;
    }
}

class RejectField extends Base {
    field = 5;
}

const sealed = Object.seal({a: 1, field: 0});
const extensible = Object.defineProperty({a: 1, field: 0}, 'field', {configurable: false});
for (const receiver of [sealed, extensible]) {
    assertThrows(() => new RejectField(receiver), TypeError);
    assertSame(0, receiver.field);
}

class RedefineField extends Base {
    field = 5;
}

// Different shapes, but the field has the same location and attributes.
for (const receiver of [{field: 0, a: 1}, {field: 0, b: 1}]) {
    Object.defineProperty(receiver, 'field', {enumerable: false});
    new RedefineField(receiver);
    const descriptor = Object.getOwnPropertyDescriptor(receiver, 'field');
    assertSame(5, descriptor.value);
    assertTrue(descriptor.enumerable);
    assertTrue(descriptor.writable);
    assertTrue(descriptor.configurable);
}
