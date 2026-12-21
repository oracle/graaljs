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

{
    let baseCalls = 0;
    let propertyReads = 0;
    let target = { get c() { propertyReads++; return [10, 20]; } };
    function base() {
        baseCalls++;
        return target;
    }
    function* chain() {
        return base()?.c[yield "index"];
    }

    const iterator = chain();
    assertSame("index", iterator.next().value);
    assertSame(1, baseCalls);
    assertSame(1, propertyReads);
    target = null;
    const { done, value } = iterator.next(1);
    assertTrue(done);
    assertSame(20, value);
    assertSame(1, baseCalls);
    assertSame(1, propertyReads);

    const shortCircuit = chain().next();
    assertTrue(shortCircuit.done);
    assertSame(undefined, shortCircuit.value);
    assertSame(2, baseCalls);
}

{
    let target = [{ value: 42 }];
    function* chain() {
        return (target[yield "index"])?.value;
    }

    const iterator = chain();
    assertSame("index", iterator.next().value);
    target = [];
    const { done, value } = iterator.next(0);
    assertTrue(done);
    assertSame(42, value);
}

{
    const receiver = { m(value) { return [this, value]; } };
    function* chain() {
        return receiver?.[yield "method"]?.(yield "argument");
    }
    function* parenthesizedCall() {
        return (receiver?.[yield "method"])(42);
    }

    const parenthesized = parenthesizedCall();
    assertSame("method", parenthesized.next().value);
    assertSameContent([receiver, 42], parenthesized.next("m").value);

    const iterator = chain();
    assertSame("method", iterator.next().value);
    assertSame("argument", iterator.next("m").value);
    receiver.m = null;
    const { done, value } = iterator.next(42);
    assertTrue(done);
    assertSameContent([receiver, 42], value);

    const missingMethod = chain();
    assertSame("method", missingMethod.next().value);
    const shortCircuit = missingMethod.next("m");
    assertTrue(shortCircuit.done);
    assertSame(undefined, shortCircuit.value);
}

async function testAwait() {
    let target = { c: [10, 20] };
    let release;
    const pending = new Promise(resolve => { release = resolve; });

    const result = (async () => target?.c[await pending])();
    target = null;
    release(1);
    assertSame(20, await result);
}
testAwait();
