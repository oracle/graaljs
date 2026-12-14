/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Call and construction TypeErrors name the callee expression, including after suspension.
 *
 * @option unhandled-rejections=throw
 */

load('assert.js');

function errorMessage(call) {
    try {
        call();
        fail("TypeError expected");
    } catch (e) {
        assertTrue(e instanceof TypeError);
        return e.message;
    }
}

var func;
var obj = {};

assertSame("func is not a function", errorMessage(function() { func(); }));
assertSame("obj.foo is not a function", errorMessage(function() { obj.foo(42); }));
assertSame("func is not a constructor", errorMessage(function() { new func(); }));

// Cover specialized argument counts, generic calls, and spread calls after cache initialization.
for (const call of [
    () => func(),
    () => func(1),
    () => func(1, 2),
    () => func(1, 2, 3),
    () => func(1, 2, 3, 4),
    () => func(1, 2, 3, 4, 5),
    () => func(...[1, 2]),
]) {
    for (let i = 0; i < 2; i++) {
        assertSame("func is not a function", errorMessage(call));
    }
}
for (const call of [
    () => new func(),
    () => new func(1),
    () => new func(1, 2),
    () => new func(1, 2, 3),
    () => new func(1, 2, 3, 4),
    () => new func(1, 2, 3, 4, 5),
    () => new func(...[1, 2]),
]) {
    for (let i = 0; i < 2; i++) {
        assertSame("func is not a constructor", errorMessage(call));
    }
}
for (const call of [
    () => obj.foo(),
    () => obj.foo(1),
    () => obj.foo(1, 2),
    () => obj.foo(1, 2, 3),
    () => obj.foo(1, 2, 3, 4),
    () => obj.foo(1, 2, 3, 4, 5),
    () => obj.foo(...[1, 2]),
]) {
    assertSame("obj.foo is not a function", errorMessage(call));
}
for (const call of [
    () => new obj.foo(),
    () => new obj.foo(1),
    () => new obj.foo(1, 2),
    () => new obj.foo(...[1, 2]),
]) {
    assertSame("obj.foo is not a constructor", errorMessage(call));
}
const key = "foo";
assertSame("obj[key] is not a function", errorMessage(() => obj[key](1)));
assertSame("obj[key] is not a constructor", errorMessage(() => new obj[key](1)));
for (func of [undefined, null, 0, true, "not callable", {}, Symbol(), 1n]) {
    assertSame("func is not a function", errorMessage(() => func()));
    assertSame("func is not a constructor", errorMessage(() => new func()));
}
func = undefined;

// A callable throwing its own TypeError must not have that error replaced or rewritten.
const originalError = new TypeError("original error");
obj.foo = function() { throw originalError; };
for (const call of [() => obj.foo(), () => new obj.foo()]) {
    try {
        call();
        fail("TypeError expected");
    } catch (e) {
        assertSame(originalError, e);
    }
}

// The top activation is a continuation when the failing call follows a yield or await.
function* generator(construct) {
    yield 0;
    if (construct) new func();
    else func();
}
for (const construct of [false, true]) {
    const iterator = generator(construct);
    iterator.next();
    assertSame(construct ? "func is not a constructor" : "func is not a function", errorMessage(() => iterator.next()));
}

async function asyncFunction(construct) {
    await 0;
    if (construct) new func();
    else func();
}
for (const construct of [false, true]) {
    asyncFunction(construct).then(() => fail("TypeError expected"), e => {
        assertTrue(e instanceof TypeError);
        assertSame(construct ? "func is not a constructor" : "func is not a function", e.message);
    });
}

async function* asyncGenerator(construct) {
    yield 0;
    if (construct) new func();
    else func();
}
for (const construct of [false, true]) {
    const asyncIterator = asyncGenerator(construct);
    asyncIterator.next().then(() => asyncIterator.next()).then(() => fail("TypeError expected"), e => {
        assertTrue(e instanceof TypeError);
        assertSame(construct ? "func is not a constructor" : "func is not a function", e.message);
    });
}
