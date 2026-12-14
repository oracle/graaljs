/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

// Shared helpers for assembling small Wasm binaries in JavaScript tests.

const EMPTY_MODULE = new Uint8Array([0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00]);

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

function utf8(string) {
    const bytes = [];
    for (const character of string) {
        const codePoint = character.codePointAt(0);
        if (codePoint <= 0x7f) {
            bytes.push(codePoint);
        } else if (codePoint <= 0x7ff) {
            bytes.push(0xc0 | (codePoint >> 6), 0x80 | (codePoint & 0x3f));
        } else if (codePoint <= 0xffff) {
            bytes.push(0xe0 | (codePoint >> 12), 0x80 | ((codePoint >> 6) & 0x3f), 0x80 | (codePoint & 0x3f));
        } else {
            bytes.push(0xf0 | (codePoint >> 18), 0x80 | ((codePoint >> 12) & 0x3f),
                            0x80 | ((codePoint >> 6) & 0x3f), 0x80 | (codePoint & 0x3f));
        }
    }
    return bytes;
}

function wasmString(string) {
    const bytes = utf8(string);
    return [...u32(bytes.length), ...bytes];
}

function section(id, contents) {
    return [id, ...u32(contents.length), ...contents];
}

const wasmI32 = [0x7f];
const wasmExternref = [0x6f];
const wasmNonNullExternref = [0x64, 0x6f];

function functionType(params, results) {
    return [0x60, ...u32(params.length), ...params.flat(), ...u32(results.length), ...results.flat()];
}
