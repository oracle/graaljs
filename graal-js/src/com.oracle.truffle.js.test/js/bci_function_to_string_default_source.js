/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Function.toString preserves original source with the default bytecode configuration.
 *
 * @option bci=default
 */

load('assert.js');

function source(/* parameter */ value) {
    return value + 1;
}

assertSame('function source(/* parameter */ value) {\n    return value + 1;\n}', source.toString().replace(/\r\n/g, '\n'));

const dynamicSource = Function('value', 'return value + 1;');
assertSame('function anonymous(value\n) {\nreturn value + 1;\n}', dynamicSource.toString());
