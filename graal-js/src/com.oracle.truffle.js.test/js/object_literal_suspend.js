/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

// @option unhandled-rejections=throw

load("assert.js");

{
    const log = [];
    const source = { get a() { log.push("spread"); return 1; } };
    const key = { toString() { log.push("key"); return "b"; } };
    function* literal() {
        return { __proto__: { c: 3 }, ...source, [yield "key"]: yield "value", m() { return super.c; } };
    }

    const iterator = literal();
    assertSame("key", iterator.next().value);
    assertSameContent(["spread"], log);
    Object.defineProperty(source, "a", { value: 10 });
    assertSame("value", iterator.next(key).value);
    assertSameContent(["spread", "key"], log);
    const { done, value: result } = iterator.next(2);
    assertTrue(done);
    assertSame(1, result.a);
    assertSame(2, result.b);
    assertSame(3, result.m());
    assertSameContent(["spread", "key"], log);
}

async function testAwait() {
    let release;
    const pending = new Promise(resolve => { release = resolve; });
    let spreadCount = 0;
    const source = { get a() { spreadCount++; return 1; } };

    const result = (async () => ({ ...source, b: await pending }))();
    assertSame(1, spreadCount);
    Object.defineProperty(source, "a", { value: 10 });
    release(2);
    const value = await result;
    assertSame(1, value.a);
    assertSame(2, value.b);
    assertSame(1, spreadCount);
}
testAwait();
