/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * @option unhandled-rejections=throw
 */

load("assert.js");

function* deleteComputed(base) {
    return delete base()[yield "key"];
}

function* deleteOptionalComputed(base) {
    return delete base()?.[yield "key"];
}

for (const deleteProperty of [deleteComputed, deleteOptionalComputed]) {
    const original = { p: 1 };
    const replacement = { p: 2 };
    let target = original;
    let baseCalls = 0;
    const iterator = deleteProperty(() => {
        baseCalls++;
        return target;
    });

    assertSame("key", iterator.next().value);
    assertSame(1, baseCalls);
    target = replacement;
    const { done, value } = iterator.next("p");
    assertTrue(done);
    assertTrue(value);
    assertSame(1, baseCalls);
    assertFalse(Object.hasOwn(original, "p"));
    assertSame(2, replacement.p);
}

const shortCircuit = deleteOptionalComputed(() => null).next();
assertTrue(shortCircuit.done);
assertTrue(shortCircuit.value);

async function testAwait() {
    const original = { p: 1 };
    let target = original;
    let release;
    const pending = new Promise(resolve => { release = resolve; });

    const result = (async () => delete target?.[await pending])();
    target = null;
    release("p");
    assertTrue(await result);
    assertFalse(Object.hasOwn(original, "p"));
}
testAwait();
