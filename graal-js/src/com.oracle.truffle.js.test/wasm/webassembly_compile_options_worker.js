/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * WebAssembly compile options survive a worker round trip.
 *
 * @option webassembly
 * @option worker
 */

load('../js/assert.js');
load('./fixtures/wasm_binary_helpers.js');
load('./fixtures/wasm_compile_options_modules.js');

// Round-trip modules through the worker serializer. Identical bytes compiled with
// different options must still resolve their imports differently after cloning.
const bytes = jsStringLengthModule();
const worker = new Worker('onmessage = event => postMessage(event.data);', {type: 'string'});
try {
    worker.postMessage([
        new WebAssembly.Module(bytes, {builtins: ['js-string']}),
        new WebAssembly.Module(bytes),
        new WebAssembly.Module(stringConstantModule('strings', 'hello'), {importedStringConstants: 'strings'}),
    ]);
    const [builtin, ordinary, constants] = worker.getMessage();
    assertSame(0, WebAssembly.Module.imports(builtin).length);
    assertSame(3, new WebAssembly.Instance(builtin, {}).exports.length('abc'));
    assertSame(1, WebAssembly.Module.imports(ordinary).length);
    assertThrows(() => new WebAssembly.Instance(ordinary, {}), TypeError);
    assertSame(0, WebAssembly.Module.imports(constants).length);
    assertSame('hello', new WebAssembly.Instance(constants, {}).exports.value.value);
} finally {
    worker.terminate();
}
