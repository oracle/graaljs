/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.
 */

/**
 * JS values passed to the Wasm string builtins must not be coerced to strings.
 * @option webassembly
 */

load('../js/assert.js');

load('./fixtures/wasm_binary_helpers.js');

const signatures = [
    ['cast', [wasmExternref], [wasmNonNullExternref]],
    ['test', [wasmExternref], [wasmI32]],
    ['length', [wasmExternref], [wasmI32]],
    ['charCodeAt', [wasmExternref, wasmI32], [wasmI32]],
    ['codePointAt', [wasmExternref, wasmI32], [wasmI32]],
    ['substring', [wasmExternref, wasmI32, wasmI32], [wasmNonNullExternref]],
    ['concat', [wasmExternref, wasmExternref], [wasmNonNullExternref]],
    ['equals', [wasmExternref, wasmExternref], [wasmI32]],
    ['compare', [wasmExternref, wasmExternref], [wasmI32]],
];
const types = [...u32(signatures.length)];
const imports = [...u32(signatures.length)];
const exports = [...u32(signatures.length)];
for (let index = 0; index < signatures.length; index++) {
    const [name, params, results] = signatures[index];
    types.push(...functionType(params, results));
    imports.push(...wasmString('wasm:js-string'), ...wasmString(name), 0, ...u32(index));
    exports.push(...wasmString(name), 0, ...u32(index));
}
const bytes = new Uint8Array([
    ...EMPTY_MODULE,
    ...section(1, types), ...section(2, imports), ...section(7, exports),
]);
const builtins = new WebAssembly.Instance(new WebAssembly.Module(bytes, {builtins: ['js-string']})).exports;

for (const string of ['', 'abc', '\0\uffff', '\ud83d\ude00', '\ud800', '\udfff']) {
    assertSame(string, builtins.cast(string));
    assertSame(1, builtins.test(string));
    assertSame(string.length, builtins.length(string));
    for (let index = 0; index < string.length; index++) {
        assertSame(string.charCodeAt(index), builtins.charCodeAt(string, index));
        assertSame(string.codePointAt(index), builtins.codePointAt(string, index));
    }
}

let coercions = 0;
const coercible = {
    get [Symbol.toPrimitive]() {
        coercions++;
        return () => 'string';
    },
    toString() {
        coercions++;
        return 'string';
    },
};
for (const value of [undefined, null, 0, true, Symbol('string'), {}, [], new String('string'), coercible]) {
    assertSame(0, builtins.test(value));
    assertThrows(() => builtins.cast(value), WebAssembly.RuntimeError);
    assertThrows(() => builtins.length(value), WebAssembly.RuntimeError);
    assertThrows(() => builtins.charCodeAt(value, 0), WebAssembly.RuntimeError);
    assertThrows(() => builtins.codePointAt(value, 0), WebAssembly.RuntimeError);
    assertThrows(() => builtins.substring(value, 0, 0), WebAssembly.RuntimeError);
    for (const name of ['concat', 'compare']) {
        assertThrows(() => builtins[name](value, ''), WebAssembly.RuntimeError);
        assertThrows(() => builtins[name]('', value), WebAssembly.RuntimeError);
    }
    if (value !== null) {
        for (const other of [null, '', value]) {
            assertThrows(() => builtins.equals(value, other), WebAssembly.RuntimeError);
            assertThrows(() => builtins.equals(other, value), WebAssembly.RuntimeError);
        }
    }
}
assertSame(0, coercions);
assertSame(1, builtins.equals(null, null));
assertSame(0, builtins.equals(null, ''));
assertSame(0, builtins.equals('', null));
assertSame(1, builtins.equals('abc', 'abc'));
assertSame(0, builtins.equals('abc', 'def'));
