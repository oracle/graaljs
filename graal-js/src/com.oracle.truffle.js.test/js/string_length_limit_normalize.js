/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests that String.prototype.normalize enforces the string length limit.
 *
 * @option string-length-limit=100
 */

load("./assert.js");

// U+FDFA decomposes to 18 code units under NFKD.
assertSame(90, 'ﷺ'.repeat(5).normalize('NFKD').length);
assertThrows(() => 'ﷺ'.repeat(6).normalize('NFKD'), RangeError);
assertSame('ﷺ'.repeat(6), 'ﷺ'.repeat(6).normalize('NFC'));

// U+0344 decomposes to two combining marks.
assertSame('̈́'.repeat(50), '̈́'.repeat(50).normalize('NFD'));
assertThrows(() => '̈́'.repeat(51).normalize('NFD'), RangeError);

// A Hangul syllable decomposes to 3 jamo under NFD.
assertSame(99, '\uD55C'.repeat(33).normalize('NFD').length);
assertThrows(() => '\uD55C'.repeat(34).normalize('NFD'), RangeError);
