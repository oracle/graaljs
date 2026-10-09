/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Async iterator closing awaits return results and preserves the correct abrupt completion.
 * @option unhandled-rejections=throw
 */

load('assert.js');

(async function () {
    async function assertRejected(promise, expected) {
        try {
            await promise;
        } catch (error) {
            assertSame(expected, error);
            return;
        }
        throw new Error('expected rejection');
    }

    function makeAsyncIterator(iterable, log, returnMode) {
        const iterator = iterable[Symbol.iterator]();
        iterator.return = function () {
            log.push('sync return');
            if (returnMode === 'reject') {
                return {
                    value: new Promise((resolve, reject) => Promise.resolve().then(() => reject('close rejection'))),
                    done: true
                };
            } else if (returnMode === 'resolve') {
                return {
                    value: new Promise(resolve => Promise.resolve().then(() => resolve('close ok'))),
                    done: true
                };
            }
            return { value: undefined, done: true };
        };
        return {
            [Symbol.asyncIterator]() {
                log.push('asyncIterator');
                return this;
            },
            next(value) {
                const result = iterator.next(value);
                return Promise.resolve(result.value).then(value => {
                    log.push('next ' + value);
                    return { value, done: result.done };
                });
            },
            return(value) {
                const result = iterator.return(value);
                return Promise.resolve(result.value).then(value => {
                    log.push('return resolved ' + value);
                    return { value, done: result.done };
                }, error => {
                    log.push('return rejected ' + error);
                    throw error;
                });
            }
        };
    }

    let log = [];
    async function breakWithRejectingClose() {
        for await (const value of makeAsyncIterator([1, 2], log, 'reject')) {
            if (value === 1) {
                break;
            }
        }
    }
    await assertRejected(breakWithRejectingClose(), 'close rejection');
    assertSameContent(['asyncIterator', 'next 1', 'sync return', 'return rejected close rejection'], log);

    log = [];
    async function returnWithClose() {
        for await (const value of makeAsyncIterator([1, 2], log, 'resolve')) {
            if (value === 1) {
                return 'body return';
            }
        }
    }
    assertSame('body return', await returnWithClose());
    assertSameContent(['asyncIterator', 'next 1', 'sync return', 'return resolved close ok'], log);

    log = [];
    async function throwWithRejectingClose() {
        for await (const value of makeAsyncIterator([1, 2], log, 'reject')) {
            if (value === 1) {
                throw 'body throw';
            }
        }
    }
    await assertRejected(throwWithRejectingClose(), 'body throw');
    assertSameContent(['asyncIterator', 'next 1', 'sync return', 'return rejected close rejection'], log);
})();
