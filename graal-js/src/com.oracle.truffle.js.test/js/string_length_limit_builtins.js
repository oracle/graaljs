/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests that string built-ins which can grow their input enforce the string length limit.
 *
 * @option string-length-limit=100
 */

load("./assert.js");

assertSame('y'.repeat(100), 'xx'.replaceAll('x', 'y'.repeat(50)));
assertThrows(() => 'xx'.replaceAll('x', 'y'.repeat(51)), RangeError);

assertSame(98, 'xx'.replaceAll('', 'y'.repeat(32)).length);
assertThrows(() => 'xx'.replaceAll('', 'y'.repeat(33)), RangeError);

assertSame('y'.repeat(100), 'xx'.replaceAll('x', () => 'y'.repeat(50)));
assertThrows(() => 'xx'.replaceAll('x', () => 'y'.repeat(51)), RangeError);

assertSame('x'.repeat(100), 'x'.repeat(50).replace('x'.repeat(50), '$&$&'));
assertThrows(() => 'x'.repeat(51).replace('x'.repeat(51), '$&$&'), RangeError);
assertThrows(() => 'x'.repeat(51).replaceAll('x'.repeat(51), '$&$&'), RangeError);

// Each 'é' is encoded as '%C3%A9', 6 code units.
for (const encode of [encodeURI, encodeURIComponent]) {
    assertSame('%C3%A9'.repeat(16) + 'abcd', encode('é'.repeat(16) + 'abcd'));
    assertThrows(() => encode('é'.repeat(16) + 'abcde'), RangeError);
    assertThrows(() => encode('é'.repeat(17)), RangeError);

    // 3-byte UTF-8 sequence: 9 code units.
    assertSame('%E4%B8%AD'.repeat(11) + 'a', encode('\u4E2D'.repeat(11) + 'a'));
    assertThrows(() => encode('\u4E2D'.repeat(11) + 'ab'), RangeError);

    // Surrogate pair, 4-byte UTF-8 sequence: 12 code units.
    assertSame('%F0%9F%98%80'.repeat(8) + 'abcd', encode('\uD83D\uDE00'.repeat(8) + 'abcd'));
    assertThrows(() => encode('\uD83D\uDE00'.repeat(8) + 'abcde'), RangeError);
}

assertSame('%E9'.repeat(33), escape('é'.repeat(33)));
assertThrows(() => escape('é'.repeat(34)), RangeError);
assertSame('%u0100'.repeat(16) + 'abcd', escape('Ā'.repeat(16) + 'abcd'));
assertThrows(() => escape('Ā'.repeat(16) + 'abcde'), RangeError);
// A surrogate pair is escaped as two %uXXXX, 12 code units.
assertSame('%uD83D%uDE00'.repeat(8) + 'abcd', escape('\uD83D\uDE00'.repeat(8) + 'abcd'));
assertThrows(() => escape('\uD83D\uDE00'.repeat(8) + 'abcde'), RangeError);
