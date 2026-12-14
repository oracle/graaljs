/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * RegExp literals preserve flags and named capture groups and reject invalid flags.
 */

load('assert.js');

const regex = /a+/g;
assertSame('object', typeof regex);
assertSame(true, regex.test('caaad'));
assertSame(false, regex.test('ccc'));

const match = /(?<x>a)/.exec('a');
assertSame('a', match[0]);
assertSame('a', match.groups.x);

assertThrows(() => {
    eval('/./uuv');
}, SyntaxError);
