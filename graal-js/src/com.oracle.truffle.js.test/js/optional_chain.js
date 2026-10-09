/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Optional property accesses and calls short-circuit without evaluating skipped operands.
 */

load('assert.js');

assertThrows(() => ({})?.i(), TypeError);
assertSame(undefined, ({})?.i?.());

assertThrows(() => ({})?.a['b'], TypeError);
assertSame(undefined, ({})?.a?.['b']);
assertSame(undefined, null?.a['b']().c);

assertSame(true, delete undefined?.foo);
assertSame(true, delete null?.['foo']);

let object = {x: 1};
assertSame(true, delete object?.x);
assertSame(undefined, object.x);

assertThrows(() => delete ({a: {b: undefined}}).a?.b.b.c, TypeError);
assertSame(true, delete ({a: {b: undefined}}).a?.['b']?.['b']);
