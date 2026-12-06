/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load('../assert.js');

import * as namespace from './module_namespace_indexed_properties.mjs';
export { exportedValue as '1' };

const array = Object.setPrototypeOf([], namespace);

// A numeric existence check must work before the export is initialized.
assertTrue(1 in namespace);
assertTrue(1 in array);
assertThrows(() => Object.hasOwn(namespace, 1), ReferenceError);

const exportedValue = 7;
assertTrue(Object.hasOwn(namespace, 1));
