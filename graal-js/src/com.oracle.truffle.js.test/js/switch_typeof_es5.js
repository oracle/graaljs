/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * ES5 switch discriminants preserve typeof behavior for unresolved names and evaluate operands once.
 *
 * @option ecmascript-version=5
 */

load('assert.js');

// ES5 keeps typeof as the switch discriminant instead of introducing a lexical temporary.
function unresolvedIdentifier() {
    switch (typeof missing) {
        case 'undefined': return 'missing';
        default: return 'unexpected';
    }
}

function strictUnresolvedIdentifier() {
    'use strict';
    switch (typeof missing) {
        case 'undefined': return 'missing';
        default: return 'unexpected';
    }
}

function resolvedIdentifier(value) {
    switch (typeof value) {
        case 'undefined': return 'undefined';
        case 'number': return 'number';
        case 'object': return 'object';
        default: return 'other';
    }
}

function withIdentifier(scope) {
    with (scope) {
        switch (typeof missing) {
            case 'undefined': return 'missing';
            case 'number': return 'number';
            default: return 'unexpected';
        }
    }
}

for (var i = 0; i < 3; i++) {
    assertSame('missing', unresolvedIdentifier());
    assertSame('missing', strictUnresolvedIdentifier());
    assertSame('undefined', resolvedIdentifier(undefined));
    assertSame('number', resolvedIdentifier(42));
    assertSame('object', resolvedIdentifier(null));
    assertSame('other', resolvedIdentifier('text'));
    assertSame('missing', withIdentifier({}));
    assertSame('number', withIdentifier({missing: 42}));
}

var reads = 0;
var object = {get value() { reads++; return 42; }};
switch (typeof object.value) {
    case 'number': break;
    default: fail('wrong type');
}
assertSame(1, reads);

// Only an unresolved identifier is exempt from throwing, not arbitrary typeof operands.
assertThrows(function () {
    switch (typeof missing.value) {
        case 'undefined': break;
    }
}, ReferenceError);
assertThrows(function () {
    switch (typeof null.value) {
        case 'undefined': break;
    }
}, TypeError);
