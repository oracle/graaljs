/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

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
