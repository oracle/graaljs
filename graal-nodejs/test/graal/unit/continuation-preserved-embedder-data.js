/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * The Universal Permissive License (UPL), Version 1.0
 *
 * Subject to the condition set forth below, permission is hereby granted to any
 * person obtaining a copy of this software, associated documentation and/or
 * data (collectively the "Software"), free of charge and under any and all
 * copyright rights in the Software, and any and all patent rights owned or
 * freely licensable by each licensor hereunder covering either (i) the
 * unmodified Software as contributed to or provided by such licensor, or (ii)
 * the Larger Works (as defined below), to deal in both
 *
 * (a) the Software, and
 *
 * (b) any piece of software and/or hardware listed in the lrgrwrks.txt file if
 * one is included with the Software each a "Larger Work" to which the Software
 * is contributed by such licensors),
 *
 * without restriction, including without limitation the rights to copy, create
 * derivative works of, display, perform, and distribute the Software and make,
 * use, sell, offer for sale, import, export, have made, and have sold the
 * Software and the Larger Work(s), and to sublicense the foregoing rights on
 * either these or other terms.
 *
 * This license is subject to the following condition:
 *
 * The above copyright notice and either this complete permission notice or at a
 * minimum a reference to the UPL must be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

const assert = require('node:assert/strict');
const { spawnSync } = require('node:child_process');

describe('ContinuationPreservedEmbedderData', function () {
    this.timeout(30000);

    it('preserves embedder data across promise jobs', function () {
        runInChild(checkEmbedderData);
    });

    it('preserves AsyncLocalStorage within each registry cleanup', function () {
        runInChild(checkFinalizationRegistry);
    });

    it.skipOnNode('preserves AsyncLocalStorage for synchronous cleanupSome', function () {
        runInChild(checkCleanupSome, { flags: ['--js.ecmascript-version=staging'] });
    });

    it('preserves embedder data for JavaScript microtasks', function () {
        runInChild(checkJavaScriptMicrotasks);
    });

    it('preserves embedder data for native microtasks', function () {
        runInChild(checkNativeMicrotasks, { args: [require.resolve('./_unit')] });
    });
});

function runInChild(check, { flags = [], args = [] } = {}) {
    const result = spawnSync(process.execPath, [
        ...process.execArgv,
        ...flags,
        '--expose-internals',
        '--expose-gc',
        '--unhandled-rejections=strict',
        '-e',
        `
            const timeout = setTimeout(() => {
                throw new Error('ContinuationPreservedEmbedderData checks did not finish');
            }, 10000);
            (${check})().then(() => clearTimeout(timeout));
        `,
        ...args,
    ], { encoding: 'utf8', timeout: 30000 });
    assert.ifError(result.error);
    assert.strictEqual(result.status, 0, result.stderr);
}

async function checkEmbedderData() {
    const assert = require('node:assert/strict');
    const { promiseHooks } = require('node:v8');
    const { internalBinding } = require('internal/test/binding');
    const {
        getContinuationPreservedEmbedderData: get,
        setContinuationPreservedEmbedderData: set,
    } = internalBinding('async_context_frame');
    const { runMicrotasks } = internalBinding('task_queue');

    const { promise: pendingFulfill, resolve } = Promise.withResolvers();
    const { promise: pendingReject, reject } = Promise.withResolvers();
    const { promise: pendingWithoutData, resolve: resolveWithoutData } = Promise.withResolvers();

    set(undefined);
    const withoutData = pendingWithoutData.then(get);
    set('reaction registration');
    const reactions = [
        pendingFulfill.then(get),
        pendingReject.catch(get),
        Promise.resolve().then(get),
        Promise.reject().catch(get),
    ];

    set('await');
    const awaited = (async () => {
        await 0;
        return get();
    })();

    set('resolution');
    resolve();
    reject();
    resolveWithoutData();
    const thenable = Promise.resolve({
        then(fulfill) {
            fulfill(get());
        },
    });

    set('checkpoint');
    runMicrotasks();
    assert.strictEqual(get(), 'checkpoint');
    assert.strictEqual(await withoutData, undefined);
    for (const reaction of reactions) {
        assert.strictEqual(await reaction, 'reaction registration');
    }
    assert.strictEqual(await awaited, 'await');
    assert.strictEqual(await thenable, 'resolution');

    function* generator() {
        const initial = get();
        set('generator update');
        yield initial;
        return get();
    }

    set('generator creation');
    const iterator = generator();
    set('generator resume');
    assert.strictEqual(iterator.next().value, 'generator resume');
    assert.strictEqual(get(), 'generator update');
    set('generator resume again');
    assert.strictEqual(iterator.next().value, 'generator resume again');

    set(undefined);
    const array = new Int32Array(new SharedArrayBuffer(Int32Array.BYTES_PER_ELEMENT));
    const { value: waiter } = Atomics.waitAsync(array, 0, 0);
    // Settling the waiter can change the current value before the reaction runs.
    const stop = promiseHooks.onSettled((promise) => {
        if (promise === waiter) set('waiter settlement');
    });
    try {
        const reaction = waiter.then(get);
        assert.strictEqual(Atomics.notify(array, 0), 1);
        runMicrotasks();
        assert.strictEqual(await reaction, undefined);
    } finally {
        stop();
    }

    async function* asyncGenerator() {
        yield get();
        await 0;
        return get();
    }

    set('async generator creation');
    const asyncIterator = asyncGenerator();
    set('async generator resume');
    assert.strictEqual((await asyncIterator.next()).value, 'async generator resume');
    set('async generator resume again');
    assert.strictEqual((await asyncIterator.next()).value, 'async generator resume again');
}

async function checkFinalizationRegistry() {
    const assert = require('node:assert/strict');
    const { AsyncLocalStorage } = require('node:async_hooks');
    const { setImmediate } = require('node:timers/promises');
    const { internalBinding } = require('internal/test/binding');
    const { runMicrotasks } = internalBinding('task_queue');

    const storage = new AsyncLocalStorage();
    const seenStores = [[], []];
    const token = {};
    // Sharing a target makes both cells of each registry eligible in the same GC.
    let target = {};
    const registries = seenStores.map((stores, store) => {
        const registry = new FinalizationRegistry((heldValue) => {
            stores.push(storage.getStore());
            storage.enterWith(heldValue);
        });
        registry.register(target, store, token);
        registry.register(target, store, token);
        return registry;
    });
    target = null;

    for (let i = 0; i < 20 && seenStores.some((stores) => stores.length < 2); i++) {
        storage.run('checkpoint', () => {
            global.gc();
            runMicrotasks();
            assert.strictEqual(storage.getStore(), 'checkpoint');
        });
        await setImmediate();
    }

    assert.deepStrictEqual(seenStores, [[undefined, 0], [undefined, 1]]);
    for (const registry of registries) {
        assert.strictEqual(registry.unregister(token), false);
    }
}

async function checkCleanupSome() {
    const assert = require('node:assert/strict');
    const { AsyncLocalStorage } = require('node:async_hooks');

    const storage = new AsyncLocalStorage();
    const registry = new FinalizationRegistry(() => assert.fail('Unexpected host finalization callback'));
    registry.register({}, 'cleanupSome update');

    const seenStores = [];
    storage.run('caller', () => {
        for (let i = 0; i < 20 && seenStores.length === 0; i++) {
            global.gc();
            registry.cleanupSome((heldValue) => {
                seenStores.push(storage.getStore());
                storage.enterWith(heldValue);
            });
        }
        assert.deepStrictEqual(seenStores, ['caller']);
        assert.strictEqual(storage.getStore(), 'cleanupSome update');
    });
}

async function checkJavaScriptMicrotasks() {
    const assert = require('node:assert/strict');
    const { AsyncLocalStorage } = require('node:async_hooks');
    const { internalBinding } = require('internal/test/binding');
    const {
        getContinuationPreservedEmbedderData: get,
        setContinuationPreservedEmbedderData: set,
    } = internalBinding('async_context_frame');
    const { enqueueMicrotask, runMicrotasks } = internalBinding('task_queue');

    const embedderData = [];
    set('JavaScript enqueue');
    enqueueMicrotask(() => {
        embedderData.push(get());
        set('JavaScript update');
    });
    set(undefined);
    enqueueMicrotask(() => embedderData.push(get()));
    set('checkpoint');
    runMicrotasks();
    assert.deepStrictEqual(embedderData, ['JavaScript enqueue', undefined]);
    assert.strictEqual(get(), 'checkpoint');

    set(undefined);
    const storage = new AsyncLocalStorage();
    const stores = [];
    queueMicrotask(() => {
        stores.push(storage.getStore());
        storage.enterWith('microtask update');
    });
    queueMicrotask(() => stores.push(storage.getStore()));
    storage.run('enqueue store', () => {
        queueMicrotask(() => stores.push(storage.getStore()));
    });
    storage.run('checkpoint store', () => {
        runMicrotasks();
        assert.strictEqual(storage.getStore(), 'checkpoint store');
    });
    assert.deepStrictEqual(stores, [undefined, undefined, 'enqueue store']);
}

async function checkNativeMicrotasks() {
    const assert = require('node:assert/strict');
    const { internalBinding } = require('internal/test/binding');
    const { Isolate_EnqueueNativeMicrotask: enqueueNativeMicrotask } = require(process.argv[1]);
    const {
        getContinuationPreservedEmbedderData: get,
        setContinuationPreservedEmbedderData: set,
    } = internalBinding('async_context_frame');
    const { runMicrotasks } = internalBinding('task_queue');

    const embedderData = [];
    set('native enqueue');
    enqueueNativeMicrotask((data) => {
        embedderData.push(data);
        set('native update');
    });
    set(undefined);
    enqueueNativeMicrotask((data) => embedderData.push(data));
    set('checkpoint');
    runMicrotasks();
    assert.deepStrictEqual(embedderData, ['native enqueue', undefined]);
    assert.strictEqual(get(), 'checkpoint');
}
