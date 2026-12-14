/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Local initialization preserves the result of a deeply nested conditional expression.
 */

function test(flag) {
    let value = 1 && (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? (flag ? 1 : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0) : 0);
    if (value !== 1) {
        throw new Error(`expected 1, got ${value}`);
    }
}

test(true);
