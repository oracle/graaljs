/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load('assert.js');

function write(base, key, getValue) {
    base[key] = getValue();
}

// Install the generic object-write specialization before passing a nullish target.
const object = {};
write(object, { [Symbol.toPrimitive]() { return 'field'; } }, () => 1);
assertSame(1, object.field);

const key = {
    [Symbol.toPrimitive]() {
        fail('Unexpected key coercion');
    }
};

for (const base of [null, undefined]) {
    let evaluated = false;
    assertThrows(() => write(base, key, () => (evaluated = true)), TypeError);
    assertTrue(evaluated);
}
