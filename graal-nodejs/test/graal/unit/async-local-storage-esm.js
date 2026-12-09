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
const { AsyncLocalStorage } = require('node:async_hooks');
const { mkdtempSync, rmSync, writeFileSync } = require('node:fs');
const { tmpdir } = require('node:os');
const { join } = require('node:path');
const { pathToFileURL } = require('node:url');

describe('AsyncLocalStorage in ES modules', function () {
    it('preserves the store when importing or requiring an ES module', async function () {
        const directory = mkdtempSync(join(tmpdir(), 'async-local-storage-esm-'));
        const asyncModule = join(directory, 'async-module.mjs');
        const syncModule = join(directory, 'sync-module.mjs');
        const storage = new AsyncLocalStorage();
        globalThis.asyncLocalStorage = storage;
        try {
            writeFileSync(asyncModule, `
                export const beforeAwait = globalThis.asyncLocalStorage.getStore();
                await Promise.resolve();
                export const afterAwait = globalThis.asyncLocalStorage.getStore();
            `);
            writeFileSync(syncModule, `
                export const store = globalThis.asyncLocalStorage.getStore();
                globalThis.asyncLocalStorage.enterWith('required module');
            `);

            await storage.run('importer', async () => {
                const { beforeAwait, afterAwait } = await import(pathToFileURL(asyncModule));
                assert.strictEqual(beforeAwait, 'importer');
                assert.strictEqual(afterAwait, 'importer');
                assert.strictEqual(storage.getStore(), 'importer');
            });

            storage.run('requirer', () => {
                assert.strictEqual(require(syncModule).store, 'requirer');
                assert.strictEqual(storage.getStore(), 'required module');
            });
            assert.strictEqual(storage.getStore(), undefined);
        } finally {
            delete globalThis.asyncLocalStorage;
            rmSync(directory, { recursive: true, force: true });
        }
    });
});
