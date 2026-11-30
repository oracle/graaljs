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

(async function () {
    for (const method of ["throw", "return"]) {
        const log = [];
        const error = new Error(method);
        const syncIterator = {
            [Symbol.iterator]() {
                return this;
            },
            next() {
                return {value: 1, done: false};
            },
            get [method]() {
                // This job must run before yield* resumes from awaiting the rejected promise.
                Promise.resolve().then(() => log.push("lookup job"));
                throw error;
            }
        };

        async function* generate() {
            try {
                yield* syncIterator;
            } finally {
                log.push("finally");
            }
        }

        const iterator = generate();
        await iterator.next();
        const result = iterator[method]("caller value");
        log.push("returned");
        await result.then(() => fail(`Expected ${method}() to reject`), reason => assertSame(error, reason));
        assertSameContent(["returned", "lookup job", "finally"], log);
    }
})();
