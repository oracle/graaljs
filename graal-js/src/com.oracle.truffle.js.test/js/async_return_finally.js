/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Async finally blocks override or preserve pending return values across await.
 * @option unhandled-rejections=throw
 */

load('assert.js');

async function returnThenFinallyReturn() {
    try {
        return 'early-return';
    } finally {
        return 'override';
    }
}

async function returnThenFinallyAwaitReturn() {
    try {
        return 'early-return';
    } finally {
        return await Promise.resolve('awaited-override');
    }
}

async function returnThenFinallyNoReturn() {
    try {
        return 'kept';
    } finally {
        await Promise.resolve();
    }
}

Promise.all([
    returnThenFinallyReturn(),
    returnThenFinallyAwaitReturn(),
    returnThenFinallyNoReturn(),
]).then(values => {
    assertSame('override', values[0]);
    assertSame('awaited-override', values[1]);
    assertSame('kept', values[2]);
});
