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

async function* delegate(method, result) {
    return yield* {
        [Symbol.iterator]() {
            return this;
        },
        next() {
            return {value: 1, done: false};
        },
        [method]() {
            return result;
        }
    };
}

(async function () {
    const foreignResult = java.util.Map.of("done", true);

    for (const method of ["return", "throw"]) {
        const iterator = delegate(method, foreignResult);
        await iterator.next();
        const result = await iterator[method]();
        assertTrue(result.done);
        assertSame(undefined, result.value);

        for (const primitive of [null, undefined]) {
            const invalid = delegate(method, primitive);
            await invalid.next();
            await invalid[method]().then(() => fail(`Expected ${method}() to reject`), error => assertTrue(error instanceof TypeError));
        }
    }
})();
