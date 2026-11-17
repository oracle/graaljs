/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl.
 */

/**
 * Wasm concat must enforce the JS UTF-16 string-length limit and throw a catchable JS RangeError.
 * @option webassembly
 * @option string-length-limit=1024
 */

load('../js/assert.js');
load('./fixtures/js_string_concat_module.js');

const exports = instantiateConcat();
const limit = 1024;
const intrinsicConcat = String.prototype.concat;
const full = 'a'.repeat(limit);
const pairs = [
    ['', ''], ['', full], [full, ''],
    ['a'.repeat(511), 'b'.repeat(512)],
    ['a'.repeat(512), 'b'.repeat(512)],
    [full, 'b'], ['b', full], [full, full],
    ['\u{1f600}'.repeat(256), '\u{1f600}'.repeat(256)],
    ['\u{1f600}'.repeat(256), '\u{1f600}'.repeat(256) + 'x'],
    ['\ud800'.repeat(512), '\udfff'.repeat(512)],
];
for (const concat of [exports.direct, exports.call]) {
    for (const [left, right] of pairs) {
        if (left.length + right.length > limit) {
            assertThrows(() => intrinsicConcat.call(left, right), RangeError);
            assertThrows(() => concat(left, right), RangeError);
        } else {
            assertSame(intrinsicConcat.call(left, right), concat(left, right));
        }
    }
    let doubled = 'a';
    while (doubled.length < limit) {
        doubled = concat(doubled, doubled);
    }
    assertThrows(() => concat(doubled, doubled), RangeError);
    assertThrows(() => concat(full, {}), WebAssembly.RuntimeError);
    assertThrows(() => concat({}, full), WebAssembly.RuntimeError);
}

// The exception must already be a JS error inside Wasm, not translated at its JS boundary.
const error = exports.caught(full, 'x');
assertTrue(error instanceof RangeError);
assertSame(RangeError.prototype, Object.getPrototypeOf(error));
assertSame('string', typeof error.stack);
assertSame('ab', exports.caught('a', 'b'));

try {
    String.prototype.concat = () => { throw new Error('must not call a mutable property'); };
    assertSame('ab', exports.call('a', 'b'));
    assertThrows(() => exports.call(full, 'x'), RangeError);
} finally {
    String.prototype.concat = intrinsicConcat;
}
