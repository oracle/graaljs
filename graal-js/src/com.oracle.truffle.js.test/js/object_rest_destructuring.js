/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Async generator rest parameters copy getters once and omit explicitly destructured properties.
 * @option unhandled-rejections=throw
 */

load('assert.js');

let getterCount = 0;
async function* getterRest({...x}) {
    assertSame(1, getterCount);
    assertSame(2, x.v);
}

getterRest({ get v() { getterCount++; return 2; } }).next().then(result => {
    assertSame(true, result.done);
    assertSame(undefined, result.value);
});

async function* excludedRest({a, b, ...rest}) {
    assertSame(undefined, rest.a);
    assertSame(undefined, rest.b);
    assertSame(1, rest.x);
    assertSame(2, rest.y);
}

excludedRest({x: 1, y: 2, a: 5, b: 3}).next().then(result => {
    assertSame(true, result.done);
    assertSame(undefined, result.value);
});
