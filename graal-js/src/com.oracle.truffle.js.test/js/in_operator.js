/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * The in operator converts property keys once and rejects non-object right operands.
 */

load('assert.js');

assertSame(true, 'x' in {x: 1});
assertSame(false, 'y' in {x: 1});
assertSame(true, 0 in ['a']);
assertThrows(() => 'x' in null, TypeError);

let keyEvaluations = 0;
const key = {
    [Symbol.toPrimitive](hint) {
        assertSame('string', hint);
        keyEvaluations++;
        return 'x';
    },
};
assertSame(true, key in {x: 1});
assertSame(1, keyEvaluations);
