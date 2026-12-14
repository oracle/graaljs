/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Primitive prototype caches used by shared builtins must be invalidated when another Realm is created.
 *
 * @option v8-realm-builtin=true
 */

load('assert.js');

// Warm the shared Array.from builtin's primitive prototype cache before creating another Realm.
assertSameContent(['x'], Array.from('x'));

const realm = Realm.create();
Realm.eval(realm, `
    String.prototype[Symbol.iterator] = function* () {
        yield 'child';
    };
`);

for (let i = 0; i < 3; i++) {
    assertSameContent(['child'], Realm.eval(realm, "Array.from('x')"));
    assertSameContent(['x'], Array.from('x'));
}
