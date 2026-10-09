/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Nested functions can read import.meta, while optional calls still reject non-callable values.
 */

function assertSame(expected, actual) {
    if (!Object.is(expected, actual)) {
        throw new Error(`Expected ${expected} but got ${actual}`);
    }
}

function assertThrowsTypeError(fn) {
    try {
        fn();
    } catch (e) {
        if (e instanceof TypeError) {
            return;
        }
        throw e;
    }
    throw new Error('Expected TypeError');
}

function readImportMeta() {
    return import.meta.url;
}

function optionalCallImportMeta() {
    return import.meta?.();
}

function optionalCallImportMetaProperty() {
    return import.meta?.missing();
}

assertSame(import.meta.url, readImportMeta());
assertThrowsTypeError(optionalCallImportMeta);
assertThrowsTypeError(optionalCallImportMetaProperty);
