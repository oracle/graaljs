/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/*
 * Tests that the resolve and reject element functions of Promise.allSettled
 * share one [[AlreadyCalled]] record, i.e., that only the first call to either
 * of them for a given element has an effect.
 *
 * @option unhandled-rejections=throw
 */

load('./assert.js');

// A promise whose "then" does not settle anything, but hands out the callbacks.
function createControlledPromise(value) {
    const promise = Promise.resolve(value);
    const controller = {};
    promise.then = function (onFulfilled, onRejected) {
        controller.resolve = onFulfilled;
        controller.reject = onRejected;
    };
    return {promise, controller};
}

async function flushJobs() {
    for (let i = 0; i < 5; i++) {
        await null;
    }
}

async function testSecondCallIgnored(firstCall, secondCall, expected) {
    const first = createControlledPromise(1);
    const second = createControlledPromise(2);
    let settled = false;
    const aggregate = Promise.allSettled([first.promise, second.promise]);
    aggregate.then(() => {
        settled = true;
    });

    firstCall(first.controller);
    secondCall(first.controller);
    await flushJobs();
    assertFalse(settled);

    second.controller.resolve(3);
    const result = await aggregate;
    assertSame(2, result.length);
    assertSame(JSON.stringify(expected), JSON.stringify(result));
}

(async function () {
    try {
        // reject first, then resolve
        await testSecondCallIgnored(c => c.reject('bad'), c => c.resolve('ignored'), [
            {status: 'rejected', reason: 'bad'},
            {status: 'fulfilled', value: 3},
        ]);
        // resolve first, then reject
        await testSecondCallIgnored(c => c.resolve('good'), c => c.reject('ignored'), [
            {status: 'fulfilled', value: 'good'},
            {status: 'fulfilled', value: 3},
        ]);
        // the same function called twice
        await testSecondCallIgnored(c => c.resolve('good'), c => c.resolve('ignored'), [
            {status: 'fulfilled', value: 'good'},
            {status: 'fulfilled', value: 3},
        ]);
        await testSecondCallIgnored(c => c.reject('bad'), c => c.reject('ignored'), [
            {status: 'rejected', reason: 'bad'},
            {status: 'fulfilled', value: 3},
        ]);
    } catch (error) {
        console.error(error.stack ?? error);
        throw error;
    }
})();
