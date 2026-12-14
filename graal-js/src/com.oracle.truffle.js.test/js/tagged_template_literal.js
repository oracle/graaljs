/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Tagged templates preserve site identity, raw strings, receivers, and substitution evaluation order.
 */

load('assert.js');

function capture(strings, ...values) {
    return {strings, values};
}

function sameSite(value) {
    return capture`left${value}right`;
}

const first = sameSite(41);
const second = sameSite(42);
assertSame(first.strings, second.strings);
assertSameContent(['left', 'right'], first.strings);
assertSameContent(['left', 'right'], first.strings.raw);
assertTrue(Object.isFrozen(first.strings));
assertTrue(Object.isFrozen(first.strings.raw));

const rawDesc = Object.getOwnPropertyDescriptor(first.strings, 'raw');
assertFalse(rawDesc.enumerable);
assertFalse(rawDesc.writable);
assertFalse(rawDesc.configurable);
assertSame(first.strings.raw, rawDesc.value);

assertSame(41, first.values[0]);
assertSame(42, second.values[0]);

const sameContents = capture`left${43}right`;
assertFalse(first.strings === sameContents.strings);

const other = capture`left${43}middle`;
assertFalse(first.strings === other.strings);
assertSameContent(['left', 'middle'], other.strings);
assertSameContent(['left', 'middle'], other.strings.raw);

const receiver = {
    marker: 17,
    tag(strings, value) {
        return [this, strings, value];
    },
};
const memberCall = receiver.tag`x${99}y`;
assertSame(receiver, memberCall[0]);
assertSameContent(['x', 'y'], memberCall[1]);
assertSameContent(['x', 'y'], memberCall[1].raw);
assertSame(99, memberCall[2]);

const invalidEscape = capture`\u{10FFFFF}${'inner'}right`;
assertSame(undefined, invalidEscape.strings[0]);
assertSame('\\u{10FFFFF}', invalidEscape.strings.raw[0]);
assertSame('right', invalidEscape.strings[1]);
assertSame('right', invalidEscape.strings.raw[1]);
assertSame('inner', invalidEscape.values[0]);

const order = [];
const orderedReceiver = {
    get tag() {
        order.push('get');
        return function(strings, first, second) {
            order.push('call');
            assertSame(orderedReceiver, this);
            assertSame(1, first);
            assertSame(2, second);
            return strings;
        };
    },
};
function substitution(value) {
    order.push(value);
    return value;
}
function orderedTemplate() {
    return orderedReceiver.tag`a${substitution(1)}b${substitution(2)}c`;
}
assertSame(orderedTemplate(), orderedTemplate());
assertSameContent(['get', 1, 2, 'call', 'get', 1, 2, 'call'], order);
