/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Sync and async generators preserve object properties across suspension inside object spreads.
 * @option unhandled-rejections=throw
 */

load('assert.js');

function* gen() {
  yield {
    ...yield,
    y: 1,
    ...yield yield,
  };
}

let iter = gen();
iter.next();
iter.next({ x: 42 });
iter.next({ x: 'lol' });
let item = iter.next({ y: 39 });
assertSame(false, item.done);
assertSame(42, item.value.x);
assertSame(39, item.value.y);
assertSame(2, Object.keys(item.value).length);

(async function () {
  class C {
    static async *gen() {
      yield {
        ...yield,
        y: 1,
        ...yield yield,
      };
    }
  }

  let iter = C.gen();
  iter.next();
  iter.next({ x: 42 });
  iter.next({ x: 'lol' });
  let item = await iter.next({ y: 39 });
  assertSame(false, item.done);
  assertSame(42, item.value.x);
  assertSame(39, item.value.y);
  assertSame(2, Object.keys(item.value).length);
})();
