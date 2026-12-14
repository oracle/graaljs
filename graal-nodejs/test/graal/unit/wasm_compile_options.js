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

const assert = require('assert');

if (typeof WebAssembly !== 'undefined') {
    describe('WebAssembly compile options', function () {
        const emptyModule = [0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00];

        assert.strictEqual(WebAssembly.compileStreaming.length, 1);
        assert.strictEqual(WebAssembly.instantiateStreaming.length, 1);

        for (const name of ['compileStreaming', 'instantiateStreaming']) {
            it(`does not expose ${name} as a constructor`, function () {
                assert.strictEqual(Object.hasOwn(WebAssembly[name], 'prototype'), false);
                assert.throws(() => Reflect.construct(function () {}, [], WebAssembly[name]), TypeError);
            });
        }

        function u32(value) {
            const bytes = [];
            do {
                let byte = value & 0x7f;
                value >>>= 7;
                if (value !== 0) {
                    byte |= 0x80;
                }
                bytes.push(byte);
            } while (value !== 0);
            return bytes;
        }

        function wasmString(string) {
            const bytes = Array.from(Buffer.from(string, 'utf8'));
            return [...u32(bytes.length), ...bytes];
        }

        function section(id, contents) {
            return [id, ...u32(contents.length), ...contents];
        }

        function jsStringLengthModule() {
            const types = [0x01, 0x60, 0x01, 0x6f, 0x01, 0x7f];
            const imports = [0x01, ...wasmString('wasm:js-string'), ...wasmString('length'), 0x00, 0x00];
            const functions = [0x01, 0x00];
            const exports = [0x01, ...wasmString('length'), 0x00, 0x01];
            const body = [0x00, 0x20, 0x00, 0x10, 0x00, 0x0b];
            const code = [0x01, ...u32(body.length), ...body];
            return new Uint8Array([...emptyModule, ...section(1, types), ...section(2, imports),
                ...section(3, functions), ...section(7, exports), ...section(10, code)]);
        }

        function modulesForCloning() {
            // (import "strings" "hello" (global $hello externref)) (export "value" (global $hello))
            const imports = [1, ...wasmString('strings'), ...wasmString('hello'), 3, 0x6f, 0];
            const exports = [1, ...wasmString('value'), 3, 0];
            const constants = new Uint8Array([...emptyModule, ...section(2, imports), ...section(7, exports)]);
            const bytes = jsStringLengthModule();
            return [new WebAssembly.Module(bytes, {builtins: ['js-string']}), new WebAssembly.Module(bytes),
                new WebAssembly.Module(constants, {importedStringConstants: 'strings'})];
        }

        function checkClonedModules([builtin, ordinary, constants]) {
            assert.strictEqual(WebAssembly.Module.imports(builtin).length, 0);
            assert.strictEqual(new WebAssembly.Instance(builtin, {}).exports.length('abc'), 3);
            assert.strictEqual(WebAssembly.Module.imports(ordinary).length, 1);
            assert.throws(() => new WebAssembly.Instance(ordinary, {}), TypeError);
            assert.strictEqual(WebAssembly.Module.imports(constants).length, 0);
            assert.strictEqual(new WebAssembly.Instance(constants, {}).exports.value.value, 'hello');
        }

        it('preserves compile options through structuredClone', function () {
            checkClonedModules(structuredClone(modulesForCloning()));
        });

        it('preserves compile options across a worker round trip', async function () {
            this.timeout(20000);
            const { Worker } = require('node:worker_threads');
            const { once } = require('node:events');
            const worker = new Worker(`
                const { parentPort } = require('node:worker_threads');
                parentPort.once('message', modules => parentPort.postMessage(modules));
            `, {eval: true});
            try {
                const reply = once(worker, 'message');
                worker.postMessage(modulesForCloning());
                const [modules] = await reply;
                checkClonedModules(modules);
            } finally {
                await worker.terminate();
            }
        });

        function response(bytes) {
            return new Response(new Uint8Array(bytes), { headers: { 'Content-Type': 'application/wasm' } });
        }

        // Stock Node.js v26.13.0 accepts duplicate builtin names, including unknown names,
        // instead of rejecting compilation as required by "validate builtin set names".
        it.skipOnNode('forwards options through compileStreaming', async function () {
            const bytes = jsStringLengthModule();
            const module = await WebAssembly.compileStreaming(
                response(bytes), {builtins: ['unknown-before', 'js-string']});
            assert.strictEqual(WebAssembly.Module.imports(module).length, 0);
            assert.strictEqual(new WebAssembly.Instance(module).exports.length('A😂B'), 4);

            await assert.rejects(
                WebAssembly.compileStreaming(response(emptyModule), {builtins: ['unknown', 'unknown']}),
                WebAssembly.CompileError);
            await assert.rejects(
                WebAssembly.compileStreaming(response(emptyModule), {builtins: null}),
                TypeError);

            let resolveSource;
            const delayedSource = new Promise(resolve => {
                resolveSource = resolve;
            });
            let builtins = ['js-string'];
            let builtinsGets = 0;
            const delayedCompile = WebAssembly.compileStreaming(delayedSource, {
                get builtins() {
                    builtinsGets++;
                    return builtins;
                },
            });
            assert.strictEqual(builtinsGets, 1);
            builtins = null;

            const arrayIteratorPrototype = Object.getPrototypeOf([][Symbol.iterator]());
            const originalArrayIteratorNext = arrayIteratorPrototype.next;
            arrayIteratorPrototype.next = function() {
                const result = originalArrayIteratorNext.call(this);
                return result.value === 'js-string' ? {done: true} : result;
            };
            let delayedModule;
            try {
                resolveSource(response(bytes));
                delayedModule = await delayedCompile;
            } finally {
                arrayIteratorPrototype.next = originalArrayIteratorNext;
            }
            assert.strictEqual(WebAssembly.Module.imports(delayedModule).length, 0);
        });

        // Stock Node.js v26.13.0 accepts null and primitive-string builtin sequences;
        // WebIDL sequence<USVString> conversion requires an object. It also accepts duplicates.
        it.skipOnNode('requires object-valued builtin sequences in streaming APIs', async function () {
            for (const builtins of [null, '', 'abc', 'aa', false, 42, 1n, Symbol('builtins')]) {
                const options = {
                    builtins,
                    get importedStringConstants() {
                        throw new Error('must reject builtins before reading importedStringConstants');
                    },
                };
                await assert.rejects(WebAssembly.compileStreaming(response(emptyModule), options), TypeError);
                await assert.rejects(WebAssembly.instantiateStreaming(response(emptyModule), undefined, options), TypeError);
            }

            const iterableFunction = function() {};
            iterableFunction[Symbol.iterator] = function*() {
                yield 'unknown';
            };
            for (const builtins of [new String('abc'), iterableFunction]) {
                const module = await WebAssembly.compileStreaming(response(emptyModule), {builtins});
                assert(module instanceof WebAssembly.Module);
                const result = await WebAssembly.instantiateStreaming(response(emptyModule), undefined, {builtins});
                assert(result.instance instanceof WebAssembly.Instance);
            }
            await assert.rejects(WebAssembly.compileStreaming(response(emptyModule), {builtins: new String('aa')}), WebAssembly.CompileError);
            await assert.rejects(WebAssembly.instantiateStreaming(response(emptyModule), undefined, {builtins: new String('aa')}), WebAssembly.CompileError);
        });

        for (const name of ['compileStreaming', 'instantiateStreaming']) {
            const invoke = (source, options) => name === 'compileStreaming'
                ? WebAssembly.compileStreaming(source, options)
                : WebAssembly.instantiateStreaming(source, undefined, options);

            it(`ignores inherited array setters in ${name}`, async function () {
                const body = response(emptyModule);
                const options = {builtins: ['js-string']};
                const descriptor = Object.getOwnPropertyDescriptor(Array.prototype, '0');
                let setterCalls = 0;
                let result;
                Object.defineProperty(Array.prototype, '0', {
                    configurable: true,
                    set(value) {
                        setterCalls++;
                        Object.defineProperty(this, '0', {
                            value, writable: true, enumerable: true, configurable: true,
                        });
                    },
                });
                try {
                    result = invoke(body, options);
                } finally {
                    if (descriptor === undefined) {
                        delete Array.prototype[0];
                    } else {
                        Object.defineProperty(Array.prototype, '0', descriptor);
                    }
                }
                await result;
                assert.strictEqual(setterCalls, 0);
            });

            // Stock Node.js v24.24.0 reads Promise[Symbol.species] when attaching the streaming handlers.
            it.skipOnNode(`ignores Promise species for internal promises in ${name}`, async function () {
                for (const failOptions of [false, true]) {
                    const body = response(emptyModule);
                    const optionsError = new Error('options conversion');
                    const options = {
                        get builtins() {
                            if (failOptions) {
                                throw optionsError;
                            }
                            return [];
                        },
                    };
                    const descriptor = Object.getOwnPropertyDescriptor(Promise, Symbol.species);
                    let speciesGets = 0;
                    let result;
                    Object.defineProperty(Promise, Symbol.species, {
                        configurable: true,
                        get() {
                            speciesGets++;
                            return Promise;
                        },
                    });
                    try {
                        result = invoke(body, options);
                    } finally {
                        Object.defineProperty(Promise, Symbol.species, descriptor);
                    }
                    if (failOptions) {
                        await assert.rejects(result, error => error === optionsError);
                    } else {
                        await result;
                    }
                    assert.strictEqual(speciesGets, 0);
                }
            });

            // Stock Node.js v26.13.0 reads options before source.then. WebIDL converts the
            // Promise<Response> source argument first, even when it is already a native Promise.
            it.skipOnNode(`converts the source before options in ${name}`, async function () {
                for (const nativePromise of [false, true]) {
                    const events = [];
                    const body = response(emptyModule);
                    const source = nativePromise ? Promise.resolve(body) : {};
                    Object.defineProperty(source, 'then', {
                        configurable: true,
                        get() {
                            events.push('source.then');
                            return nativePromise ? Promise.prototype.then : resolve => resolve(body);
                        },
                    });
                    const result = invoke(source, {
                        get builtins() {
                            events.push('builtins');
                            Object.defineProperty(source, 'then', {
                                get() { throw new Error('source.then must not be read again'); },
                            });
                            return [];
                        },
                        get importedStringConstants() {
                            events.push('importedStringConstants');
                            return undefined;
                        },
                    });
                    assert.deepStrictEqual(events, ['source.then', 'builtins', 'importedStringConstants']);
                    await result;
                    assert.deepStrictEqual(events, ['source.then', 'builtins', 'importedStringConstants']);
                }

                const sourceError = new Error('source.then');
                const optionsError = new RangeError('options conversion');
                for (const failOptions of [false, true]) {
                    const events = [];
                    const result = invoke({
                        get then() {
                            events.push('source.then');
                            throw sourceError;
                        },
                    }, {
                        get builtins() {
                            events.push('builtins');
                            if (failOptions) {
                                throw optionsError;
                            }
                            return [];
                        },
                    });
                    assert.deepStrictEqual(events, ['source.then', 'builtins']);
                    await assert.rejects(result, error => error === (failOptions ? optionsError : sourceError));
                }
            });
        }

        // Stock Node.js v26.13.0 validates the import object before accessing source.then.
        it.skipOnNode('converts instantiateStreaming arguments in order', async function () {
            for (const importObject of [null, false, 42, 'imports', 1n, Symbol('imports')]) {
                const events = [];
                const result = WebAssembly.instantiateStreaming({
                    get then() {
                        events.push('source.then');
                        return resolve => resolve(response(emptyModule));
                    },
                }, importObject, {
                    get builtins() {
                        events.push('builtins');
                        throw new Error('options must not be read');
                    },
                });
                assert.deepStrictEqual(events, ['source.then']);
                await assert.rejects(result, TypeError);
            }
            const result = await WebAssembly.instantiateStreaming(response(emptyModule), function() {}, {});
            assert(result.instance instanceof WebAssembly.Instance);
        });

        // Stock Node.js v26.13.0 also accepts duplicate builtin names in instantiateStreaming.
        it.skipOnNode('forwards options through instantiateStreaming', async function () {
            const bytes = jsStringLengthModule();
            const result = await WebAssembly.instantiateStreaming(
                response(bytes), undefined, {builtins: ['js-string', 'unknown-after']});
            assert.strictEqual(WebAssembly.Module.imports(result.module).length, 0);
            assert.strictEqual(result.instance.exports.length('node'), 4);

            await assert.rejects(
                WebAssembly.instantiateStreaming(
                    response(emptyModule), undefined, {builtins: ['unknown', 'unknown']}),
                WebAssembly.CompileError);
        });
    });
}
