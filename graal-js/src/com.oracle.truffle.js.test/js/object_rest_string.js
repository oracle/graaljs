/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Object rest assignments and object spread copy the enumerable indices of string primitives.
 */

load('assert.js');

var rest;
var value = 'foo';
var result = {...rest} = value;

assertSame('f', rest['0']);
assertSame('o', rest['1']);
assertSame('o', rest['2']);
assertTrue(rest instanceof Object);
assertSame(value, result);

var spread = {...'bar'};
assertSame('b', spread['0']);
assertSame('a', spread['1']);
assertSame('r', spread['2']);
assertTrue(spread instanceof Object);
