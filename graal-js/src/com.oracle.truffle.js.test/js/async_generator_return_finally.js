/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * A return from finally overrides a pending return in an async generator.
 *
 * @option unhandled-rejections=throw
 */

load('assert.js');

async function* gen() {
    try {
        return 1;
    } finally {
        return 2;
    }
}

gen().next().then(result => {
    assertSame(true, result.done);
    assertSame(2, result.value);
});
