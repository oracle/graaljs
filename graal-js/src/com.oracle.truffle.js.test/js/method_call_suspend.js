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
    const log = [];
    const args = [1];
    const receiver = {
        get m() {
            log.push("method");
            return function (a, b) { return [this, a, b]; };
        }
    };
    let target = receiver;
    function base() {
        log.push("base");
        return target;
    }
    function* call() {
        return base()[yield "key"](...args, yield "argument");
    }

    const iterator = call();
    assertSame("key", iterator.next().value);
    assertSameContent(["base"], log);
    target = {};
    assertSame("argument", iterator.next("m").value);
    assertSameContent(["base", "method"], log);
    Object.defineProperty(receiver, "m", { value() { throw new Error("replacement"); } });
    args[0] = 10;
    const { done, value } = iterator.next(2);
    assertTrue(done);
    assertSameContent([receiver, 1, 2], value);
    assertSameContent(["base", "method"], log);
}

{
    const log = [];
    const receiver = { m(a, b, c, d) { return [this, a, b, c, d]; } };
    function record(value) {
        log.push(value);
        return value;
    }
    function* call(suspend) {
        return receiver.m(record(1), suspend ? yield 2 : 2, record(3), suspend ? yield 4 : 4);
    }

    const iterator = call(true);
    assertSame(2, iterator.next().value);
    assertSameContent([1], log);
    assertSame(4, iterator.next(20).value);
    assertSameContent([1, 3], log);
    const { done, value } = iterator.next(40);
    assertTrue(done);
    assertSameContent([receiver, 1, 20, 3, 40], value);
    assertSameContent([1, 3], log);

    log.length = 0;
    const uninterrupted = call(false).next();
    assertTrue(uninterrupted.done);
    assertSameContent([receiver, 1, 2, 3, 4], uninterrupted.value);
    assertSameContent([1, 3], log);
}

{
    function target(a, b) {
        return [this, a, b];
    }
    function* callApply() {
        return target.apply(yield "receiver", arguments);
    }

    const receiver = {};
    const iterator = callApply(1, 2);
    assertSame("receiver", iterator.next().value);
    target.apply = () => { throw new Error("replacement"); };
    const { done, value } = iterator.next(receiver);
    assertTrue(done);
    assertSameContent([receiver, 1, 2], value);

    target.apply = function (thisArg, args) {
        assertSame(target, this);
        assertSame("[object Arguments]", Object.prototype.toString.call(args));
        return [thisArg, args[0], args[1]];
    };
    const customCall = callApply(3, 4);
    assertSame("receiver", customCall.next().value);
    assertSameContent([receiver, 3, 4], customCall.next(receiver).value);
}

async function testAwait() {
    let release;
    const pending = new Promise(resolve => { release = resolve; });
    let methodReads = 0;
    const receiver = {
        get m() {
            methodReads++;
            return function (value) { return [this, value]; };
        }
    };

    const result = (async () => receiver.m(await pending))();
    assertSame(1, methodReads);
    Object.defineProperty(receiver, "m", { value: null });
    release(2);
    assertSameContent([receiver, 2], await result);
    assertSame(1, methodReads);
}
testAwait();
