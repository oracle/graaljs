/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * WebAssembly JS String Builtins compile options.
 *
 * @option webassembly
 */

load('../js/assert.js');

load('./fixtures/wasm_binary_helpers.js');

function stringConstantModule(namespace, value) {
    const imports = [0x01, ...wasmString(namespace), ...wasmString(value), 0x03, 0x6f, 0x00];
    const exports = [0x01, ...wasmString('value'), 0x03, 0x00];
    return new Uint8Array([...EMPTY_MODULE, ...section(2, imports), ...section(7, exports)]);
}

function jsStringLengthModule() {
    const types = [0x01, ...functionType([wasmExternref], [wasmI32])];
    const imports = [0x01, ...wasmString('wasm:js-string'), ...wasmString('length'), 0x00, 0x00];
    const functions = [0x01, 0x00];
    const exports = [0x01, ...wasmString('length'), 0x00, 0x01];
    const body = [0x00, 0x20, 0x00, 0x10, 0x00, 0x0b];
    const code = [0x01, ...u32(body.length), ...body];
    return new Uint8Array([...EMPTY_MODULE, ...section(1, types), ...section(2, imports),
                    ...section(3, functions), ...section(7, exports), ...section(10, code)]);
}

function mismatchedJSStringBuiltinModule() {
    // length requires an externref parameter, which is deliberately missing here.
    const types = [0x01, ...functionType([], [wasmI32])];
    const imports = [0x01, ...wasmString('wasm:js-string'), ...wasmString('length'), 0x00, 0x00];
    return new Uint8Array([...EMPTY_MODULE, ...section(1, types), ...section(2, imports)]);
}

function assertThrowsSame(action, expected) {
    try {
        action();
    } catch (error) {
        assertSame(expected, error);
        return;
    }
    fail('error expected');
}

const asyncTests = [];
function expectRejected(promise, check) {
    asyncTests.push(promise.then(
        () => fail('promise rejection expected'),
        error => check(error)));
}

assertSame(1, WebAssembly.Module.length);
assertSame(1, WebAssembly.compile.length);
assertSame(1, WebAssembly.validate.length);
assertSame(1, WebAssembly.instantiate.length);

assertTrue(new WebAssembly.Module(EMPTY_MODULE, {}) instanceof WebAssembly.Module);
assertTrue(new WebAssembly.Module(EMPTY_MODULE, {builtins: ['unknown']}) instanceof WebAssembly.Module);
assertTrue(new WebAssembly.Module(EMPTY_MODULE, {builtins: new String('abc')}) instanceof WebAssembly.Module);
assertTrue(WebAssembly.validate(EMPTY_MODULE, {builtins: ['unknown']}));
for (const builtins of [null, '', 'abc', 'aa', false, 42, 1n, Symbol('builtins')]) {
    const options = {
        builtins,
        get importedStringConstants() {
            throw new Error('must reject builtins before reading importedStringConstants');
        },
    };
    assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, options), TypeError);
    assertThrows(() => WebAssembly.validate(EMPTY_MODULE, options), TypeError);
    expectRejected(WebAssembly.compile(EMPTY_MODULE, options), error => assertTrue(error instanceof TypeError));
    expectRejected(WebAssembly.instantiate(EMPTY_MODULE, undefined, options), error => assertTrue(error instanceof TypeError));
}

const originalStringIterator = Object.getOwnPropertyDescriptor(String.prototype, Symbol.iterator);
Object.defineProperty(String.prototype, Symbol.iterator, {
    get() {
        throw new Error('must reject primitive strings before reading their iterator');
    },
    configurable: true,
});
try {
    const options = {builtins: 'abc'};
    assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, options), TypeError);
    assertThrows(() => WebAssembly.validate(EMPTY_MODULE, options), TypeError);
    expectRejected(WebAssembly.compile(EMPTY_MODULE, options), error => assertTrue(error instanceof TypeError));
    expectRejected(WebAssembly.instantiate(EMPTY_MODULE, undefined, options), error => assertTrue(error instanceof TypeError));
} finally {
    Object.defineProperty(String.prototype, Symbol.iterator, originalStringIterator);
}

const iterableFunction = function() {};
iterableFunction[Symbol.iterator] = function*() {
    yield 'unknown';
};
for (const builtins of [new String('abc'), iterableFunction]) {
    const options = {builtins};
    assertTrue(WebAssembly.validate(EMPTY_MODULE, options));
    asyncTests.push(WebAssembly.compile(EMPTY_MODULE, options).then(module => assertTrue(module instanceof WebAssembly.Module)));
    asyncTests.push(WebAssembly.instantiate(EMPTY_MODULE, undefined, options).then(result => assertTrue(result.instance instanceof WebAssembly.Instance)));
}
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, 42), TypeError);
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, {importedStringConstants: Symbol()}), TypeError);
assertThrows(() => WebAssembly.validate(EMPTY_MODULE, {importedStringConstants: Symbol()}), TypeError);

// Duplicate detection happens after USVString normalization and includes unknown names.
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, {builtins: ['unknown', 'unknown']}), WebAssembly.CompileError);
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, {builtins: ['\ud800', '\udfff']}), WebAssembly.CompileError);
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, {builtins: new String('aa')}), WebAssembly.CompileError);
assertFalse(WebAssembly.validate(EMPTY_MODULE, {builtins: ['unknown', 'unknown']}));
assertFalse(WebAssembly.validate(EMPTY_MODULE, {builtins: ['\ud800', '\udfff']}));

// Dictionary getters, iteration, and element conversions happen once and in order. The whole
// dictionary is converted before duplicate names become a compilation failure.
const conversionLog = [];
let builtinsGets = 0;
let importedStringConstantsGets = 0;
let iteratorGets = 0;
const builtins = {
    get [Symbol.iterator]() {
        iteratorGets++;
        const values = [
            {toString() { conversionLog.push('first'); return 'duplicate'; }},
            {toString() { conversionLog.push('second'); return 'duplicate'; }},
        ];
        return function() {
            let index = 0;
            return {
                next() {
                    return index < values.length ? {value: values[index++], done: false} : {done: true};
                },
            };
        };
    },
};
const duplicateOptions = {
    get builtins() {
        builtinsGets++;
        return builtins;
    },
    get importedStringConstants() {
        importedStringConstantsGets++;
        return {toString() { conversionLog.push('namespace'); return 'unused'; }};
    },
};
assertThrows(() => new WebAssembly.Module(EMPTY_MODULE, duplicateOptions), WebAssembly.CompileError);
assertSame(1, builtinsGets);
assertSame(1, importedStringConstantsGets);
assertSame(1, iteratorGets);
assertSameContent(['first', 'second', 'namespace'], conversionLog);

const conversionError = new RangeError('conversion failed');
let iteratorClosed = 0;
const throwingIterable = {
    [Symbol.iterator]() {
        return {
            next() {
                return {done: false, value: {toString() { throw conversionError; }}};
            },
            return() {
                iteratorClosed++;
                return {};
            },
        };
    },
};
assertThrowsSame(() => new WebAssembly.Module(EMPTY_MODULE, {builtins: throwingIterable}), conversionError);
assertSame(1, iteratorClosed);
assertThrowsSame(() => WebAssembly.validate(EMPTY_MODULE, {builtins: throwingIterable}), conversionError);
assertSame(2, iteratorClosed);

// Errors while advancing the iterator or reading its result must not look up iterator.return.
// Only conversion of an already retrieved element closes the iterator (tested above).
for (const failure of ['next', 'done', 'value']) {
    const iterationError = new RangeError(`iterator ${failure} failed`);
    let returnGets = 0;
    const iterable = {
        [Symbol.iterator]() {
            return {
                next() {
                    if (failure === 'next') {
                        throw iterationError;
                    }
                    return {
                        get done() {
                            if (failure === 'done') {
                                throw iterationError;
                            }
                            return false;
                        },
                        get value() {
                            if (failure === 'value') {
                                throw iterationError;
                            }
                            return 'unknown';
                        },
                    };
                },
                get return() {
                    returnGets++;
                    return () => ({});
                },
            };
        },
    };
    const options = {builtins: iterable};
    assertThrowsSame(() => new WebAssembly.Module(EMPTY_MODULE, options), iterationError);
    assertSame(0, returnGets);
    assertThrowsSame(() => WebAssembly.validate(EMPTY_MODULE, options), iterationError);
    assertSame(0, returnGets);
    expectRejected(WebAssembly.compile(EMPTY_MODULE, options), error => assertSame(iterationError, error));
    assertSame(0, returnGets);
    expectRejected(WebAssembly.instantiate(EMPTY_MODULE, undefined, options), error => assertSame(iterationError, error));
    assertSame(0, returnGets);
}

// importedStringConstants distinguishes absence from the empty string and uses ToString+USVString.
for (const absent of [undefined, null]) {
    const module = new WebAssembly.Module(stringConstantModule('', 'plain'), {importedStringConstants: absent});
    assertSame(1, WebAssembly.Module.imports(module).length);
}
for (const namespace of ['', '常量😂']) {
    let toStringCount = 0;
    const namespaceValue = {toString() { toStringCount++; return namespace; }};
    const module = new WebAssembly.Module(stringConstantModule(namespace, 'hé😂'), {
        importedStringConstants: namespaceValue,
    });
    assertSame(1, toStringCount);
    assertSame(0, WebAssembly.Module.imports(module).length);
    assertEqual('hé😂', new WebAssembly.Instance(module).exports.value);
}
const replacementModule = new WebAssembly.Module(stringConstantModule('\ufffd', 'normalized'), {
    importedStringConstants: '\ud800',
});
assertEqual('normalized', new WebAssembly.Instance(replacementModule).exports.value);

// Unknown sets are ignored downstream, and recognized sets are enabled independently of user order.
for (const builtinSets of [['unknown-before', 'js-string'], ['js-string', 'unknown-after']]) {
    const lengthModule = new WebAssembly.Module(jsStringLengthModule(), {builtins: builtinSets});
    assertSame(0, WebAssembly.Module.imports(lengthModule).length);
    const length = new WebAssembly.Instance(lengthModule).exports.length;
    assertSame(4, length('A😂B'));
    assertThrows(() => length(new String('boxed')), WebAssembly.RuntimeError);
}

const mismatched = mismatchedJSStringBuiltinModule();
assertTrue(new WebAssembly.Module(mismatched) instanceof WebAssembly.Module);
assertThrows(() => new WebAssembly.Module(mismatched, {builtins: ['js-string']}), WebAssembly.CompileError);
assertFalse(WebAssembly.validate(mismatched, {builtins: ['js-string']}));

const malformed = new Uint8Array([0x00]);
assertThrows(() => new WebAssembly.Module(malformed, {builtins: ['unknown']}), WebAssembly.CompileError);
assertFalse(WebAssembly.validate(malformed, {builtins: ['unknown']}));

// Web IDL converts options after validating the BufferSource but before taking its stable copy.
const mutatedBytes = EMPTY_MODULE.slice();
assertThrows(() => new WebAssembly.Module(mutatedBytes, {
    get builtins() {
        mutatedBytes[0] = 1;
        return [];
    },
}), WebAssembly.CompileError);
let invalidSourceOptionsGets = 0;
assertThrows(() => new WebAssembly.Module({}, {
    get builtins() {
        invalidSourceOptionsGets++;
        return [];
    },
}), TypeError);
assertSame(0, invalidSourceOptionsGets);
const optionsBeforeCopyError = new RangeError('options before stable copy');
assertThrowsSame(() => new WebAssembly.Module(new Uint8Array(), {
    get builtins() {
        throw optionsBeforeCopyError;
    },
}), optionsBeforeCopyError);

// Match Node.js and browser behavior rather than following Web IDL overload resolution rules:
// Module-based instantiate ignores compile options without reading their properties,
// even when additional arguments are supplied.
const ordinaryModule = new WebAssembly.Module(EMPTY_MODULE);
let ignoredOptionsGets = 0;
const unreadOptions = {
    get builtins() {
        ignoredOptionsGets++;
        throw new Error('must not be read');
    },
    get importedStringConstants() {
        ignoredOptionsGets++;
        throw new Error('must not be read');
    },
};
for (const args of [
    [],
    [undefined],
    [{}],
    [undefined, undefined],
    [{}, {}],
    [{}, null],
    [{}, 42],
    [{}, unreadOptions],
    [{}, undefined, unreadOptions],
]) {
    asyncTests.push(WebAssembly.instantiate(ordinaryModule, ...args).then(instance => {
        assertTrue(instance instanceof WebAssembly.Instance);
        assertSame(0, ignoredOptionsGets);
    }));
}
expectRejected(WebAssembly.instantiate(ordinaryModule, null, unreadOptions), error => {
    assertTrue(error instanceof TypeError);
    assertSame(0, ignoredOptionsGets);
});
for (const args of [[], [{}], [{}, undefined], [{}, {}, unreadOptions]]) {
    asyncTests.push(WebAssembly.instantiate(EMPTY_MODULE, ...args).then(result => {
        assertTrue(result.module instanceof WebAssembly.Module);
        assertTrue(result.instance instanceof WebAssembly.Instance);
        assertSame(0, ignoredOptionsGets);
    }));
}
expectRejected(WebAssembly.instantiate(EMPTY_MODULE, undefined, {builtins: null}), error => assertTrue(error instanceof TypeError));

asyncTests.push(WebAssembly.compile(EMPTY_MODULE, {builtins: ['unknown']}).then(module => {
    assertTrue(module instanceof WebAssembly.Module);
}));
expectRejected(WebAssembly.compile(EMPTY_MODULE, {builtins: ['unknown', 'unknown']}),
                error => assertTrue(error instanceof WebAssembly.CompileError));
expectRejected(WebAssembly.compile(EMPTY_MODULE, {builtins: throwingIterable}), error => assertSame(conversionError, error));
expectRejected(WebAssembly.instantiate(EMPTY_MODULE, undefined, {builtins: ['unknown', 'unknown']}),
                error => assertTrue(error instanceof WebAssembly.CompileError));
expectRejected(WebAssembly.compile(malformed, {builtins: ['unknown']}),
                error => assertTrue(error instanceof WebAssembly.CompileError));
expectRejected(WebAssembly.instantiate(malformed, undefined, {builtins: ['unknown']}),
                error => assertTrue(error instanceof WebAssembly.CompileError));
expectRejected(WebAssembly.compile(new Uint8Array(), {
    get builtins() {
        throw optionsBeforeCopyError;
    },
}), error => assertSame(optionsBeforeCopyError, error));

// SyntaxErrors from user code must not be mistaken for Wasm decoding failures.
for (const invoke of [
    options => WebAssembly.compile(EMPTY_MODULE, options),
    options => WebAssembly.instantiate(EMPTY_MODULE, {}, options),
]) {
    for (const property of ['builtins', 'importedStringConstants']) {
        const expected = new SyntaxError(`${property} getter`);
        expectRejected(invoke({get [property]() { throw expected; }}), error => assertSame(expected, error));
    }
    const expected = new SyntaxError('builtin string conversion');
    expectRejected(invoke({builtins: [{toString() { throw expected; }}]}), error => assertSame(expected, error));
}

Promise.all(asyncTests).catch(error => {
    throw error;
});
