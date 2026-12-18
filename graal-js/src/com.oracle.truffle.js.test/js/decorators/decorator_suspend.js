/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

// @option ecmascript-version=staging

load("../assert.js");

const events = [];
class Base {}
const superclass = new Proxy(Base, {
    get(target, key, receiver) {
        if (key === "prototype") {
            events.push("get prototype");
        }
        return Reflect.get(target, key, receiver);
    },
});

function recordApplication(label, kind) {
    return (value, context) => {
        assertSame(kind, context.kind);
        events.push("apply " + label);
    };
}

function decorator(label, kind) {
    events.push("evaluate " + label);
    return recordApplication(label, kind);
}

function* defineClass() {
    @decorator("first class decorator", "class")
    @(yield "class decorator")
    class C extends (events.push("evaluate heritage"), yield "superclass") {
        @decorator("first method decorator", "method")
        @(yield "method decorator")
        [yield "method key"]() { return 41; }

        @decorator("static method decorator", "method")
        static [yield "static method key"]() { return 42; }
    }
    return C;
}

function assertYield(expected, result) {
    assertFalse(result.done);
    assertSame(expected, result.value);
}

const iterator = defineClass();
assertYield("class decorator", iterator.next());
assertSameContent(["evaluate first class decorator"], events);
assertYield("superclass", iterator.next(recordApplication("second class decorator", "class")));
assertSameContent(["evaluate first class decorator", "evaluate heritage"], events);
assertYield("method decorator", iterator.next(superclass));
assertYield("method key", iterator.next(recordApplication("second method decorator", "method")));
assertYield("static method key", iterator.next("method"));
const result = iterator.next("staticMethod");
assertTrue(result.done);
assertSameContent([
    "evaluate first class decorator",
    "evaluate heritage",
    "get prototype",
    "evaluate first method decorator",
    "evaluate static method decorator",
    "apply static method decorator",
    "apply second method decorator",
    "apply first method decorator",
    "apply second class decorator",
    "apply first class decorator",
], events);
const C = result.value;
assertSame(Base.prototype, Object.getPrototypeOf(C.prototype));
assertSame(41, new C().method());
assertSame(42, C.staticMethod());
