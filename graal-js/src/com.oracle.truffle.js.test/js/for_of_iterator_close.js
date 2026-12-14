/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Iterator value errors avoid closing the iterator, while completed destructuring closes it.
 */

load('assert.js');

let iterationCount = 0;
let returnCount = 0;
const abruptIterable = {
    [Symbol.iterator]() {
        return {
            next() {
                return {
                    done: false,
                    get value() {
                        throw new Error('value');
                    }
                };
            },
            return() {
                returnCount++;
                return {};
            }
        };
    }
};

assertThrows(() => {
    for (const x of abruptIterable) {
        iterationCount++;
    }
}, Error, 'value');
assertSame(0, iterationCount);
assertSame(0, returnCount);

const getterObject = {
    get value() {
        throw new Error('getter');
    }
};
assertThrows(() => getterObject.value, Error, 'getter');

let closeCount = 0;
let first;
[first] = {
    [Symbol.iterator]() {
        let nextCount = 0;
        return {
            next() {
                nextCount++;
                return {done: false, value: nextCount};
            },
            return() {
                closeCount++;
                return {};
            }
        };
    }
};
assertSame(1, first);
assertSame(1, closeCount);
