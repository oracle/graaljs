/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Nested blocks, closures, abrupt exits, and generators keep lexical bindings independent.
 */

load('assert.js');

function siblingBlocks() {
    let result = [];
    {
        let value = 42;
        result.push(value);
    }
    {
        let value = 3.5;
        result.push(value);
    }
    {
        let value = 'value';
        result.push(value);
    }
    return result;
}
assertSameContent([42, 3.5, 'value'], siblingBlocks());

function nestedBlocks() {
    let value = 'outer';
    let result = [];
    {
        let value = 'middle';
        result.push(value);
        {
            let value = 'inner';
            result.push(value);
        }
        result.push(value);
    }
    result.push(value);
    return result;
}
assertSameContent(['middle', 'inner', 'middle', 'outer'], nestedBlocks());

function mixedReifiedAndVirtualScope() {
    let readCaptured;
    let result;
    {
        let captured = 40;
        let virtual = 2;
        readCaptured = () => captured;
        result = readCaptured() + virtual;
    }
    return [result, readCaptured()];
}
assertSameContent([42, 40], mixedReifiedAndVirtualScope());

function abruptExits() {
    let result = [];
    for (let i = 0; i < 4; i++) {
        {
            let value = i;
            if (i === 1) {
                continue;
            }
            if (i === 3) {
                break;
            }
            result.push(value);
        }
    }
    try {
        {
            let value = 'throw';
            throw value;
        }
    } catch (error) {
        result.push(error);
    }
    return result;
}
assertSameContent([0, 2, 'throw'], abruptExits());

function* generator() {
    {
        let value = 1;
        yield value;
        value = 2;
        yield value;
    }
    {
        let value = 'done';
        yield value;
    }
}
assertSameContent([1, 2, 'done'], Array.from(generator()));
