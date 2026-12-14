/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tests the quoting of strings by JSON.stringify (QuoteJSONString).
 */

load("assert.js");

function hex(code, digits) {
    return code.toString(16).padStart(digits, "0");
}

// QuoteJSONString, one code unit at a time.
function quote(string) {
    let result = '"';
    for (let i = 0; i < string.length; i++) {
        const code = string.charCodeAt(i);
        if (code === 0x08) {
            result += "\\b";
        } else if (code === 0x09) {
            result += "\\t";
        } else if (code === 0x0a) {
            result += "\\n";
        } else if (code === 0x0c) {
            result += "\\f";
        } else if (code === 0x0d) {
            result += "\\r";
        } else if (code === 0x22) {
            result += '\\"';
        } else if (code === 0x5c) {
            result += "\\\\";
        } else if (code < 0x20) {
            result += "\\u" + hex(code, 4);
        } else if (code >= 0xd800 && code <= 0xdbff) {
            const next = i + 1 < string.length ? string.charCodeAt(i + 1) : 0;
            if (next >= 0xdc00 && next <= 0xdfff) {
                result += string[i] + string[i + 1];
                i++;
            } else {
                result += "\\u" + hex(code, 4);
            }
        } else if (code >= 0xdc00 && code <= 0xdfff) {
            result += "\\u" + hex(code, 4);
        } else {
            result += string[i];
        }
    }
    return result + '"';
}

function check(string) {
    const expected = quote(string);
    assertSame(expected, JSON.stringify(string));
    assertSame("[" + expected + "]", JSON.stringify([string]));
    assertSame("{" + expected + ":" + expected + "}", JSON.stringify({[string]: string}));
    assertSame(string, JSON.parse(JSON.stringify([string]))[0]);
}

function repeat(string, length) {
    let result = "";
    while (result.length < length) {
        result += string;
    }
    return result.substring(0, length);
}

const special = [];
for (let code = 0; code <= 0x20; code++) {
    special.push(String.fromCharCode(code));
}
special.push('"', "\\", "/", "\x7f", "\x80", "\xff", "\u0100", "\u20ac", "\u2028", "\u2029", "\ufffd", "\uffff",
                "\ud83d\ude00", "\ud83d", "\ude00", "\ude00\ud83d", "\udbff\udfff");

// each of the characters alone, and at each position of strings of several lengths and contents
for (const char of special) {
    check(char);
    check(char + char);
    for (const filler of ["a", "ab\u20ac", "x\ud83d\ude00"]) {
        for (const length of [1, 2, 3, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 200]) {
            const text = repeat(filler, length);
            check(text);
            check(char + text);
            check(text + char);
            check(text + char + text);
            check(char + text + char + char + text + char);
            for (const position of [1, Math.floor(length / 2), length - 1]) {
                check(text.substring(0, position) + char + text.substring(position));
            }
        }
    }
}

// all pairs of the characters
for (const first of special) {
    for (const second of special) {
        check(first + second);
        check("ab" + first + "cd" + second + "ef");
    }
}

// several escaped characters in a long text, and parts of a longer string
{
    let text = "";
    for (let i = 0; i < 100; i++) {
        text += "line " + i + ' says "hello"\n\tand C:\\path' + (i % 10 === 0 ? "\u20ac" : "") + "\r\n";
    }
    check(text);
    for (const [start, end] of [[0, 1], [5, 9], [7, 40], [11, 300], [300, text.length]]) {
        check(text.substring(start, end));
        check(text.slice(start, end) + text.slice(start, end));
    }
}

// escaped characters close together, then far apart, and back: the runs of characters between them
// on both sides of the length after which the next escaped character is searched for
for (const escaped of ['"', "\\", "\n", "\x01"]) {
    for (const filler of ["a", "ab\u20ac", "x\ud83d\ude00"]) {
        for (let gap = 0; gap <= 20; gap++) {
            const run = repeat(filler, gap);
            check(repeat(run + escaped, (gap + 1) * 40));
            check(escaped + run + escaped + repeat(filler, 50) + escaped + run + escaped + run);
            let mixed = "";
            for (let i = 0; i < 30; i++) {
                mixed += repeat(filler, i % 3 === 0 ? 40 : gap) + escaped;
            }
            check(mixed);
        }
    }
}

check("");
