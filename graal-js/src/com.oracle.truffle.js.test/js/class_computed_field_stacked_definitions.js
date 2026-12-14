/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Computed and consecutive class field definitions retain their keys and initializers.
 */

load('assert.js');

let x = 'b';

let C = class {
  [x] = 42; [10] = 'meep'; ['not initialized']
  foo = 'foobar'
  bar = 'barbaz';
};

let c = new C();
assertSame('foobar', c.foo);
assertSame('barbaz', c.bar);
assertSame(42, c.b);
assertSame('meep', c[10]);
assertSame(undefined, c['not initialized']);
