/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Computed super deletion and property writes preserve key conversion and evaluation order.
 */

load('assert.js');

var keyEvaluated = false;
var key = {
    toString() {
        keyEvaluated = true;
        return 'x';
    }
};

var obj = {
    method() {
        delete super[key];
    }
};

assertThrows(() => obj.method(), ReferenceError);
assertSame(false, keyEvaluated);

class Base {
    constructor() {
        throw new Error('base constructor should not be called');
    }
}

class Derived extends Base {
    constructor() {
        delete super[(super(), 0)];
    }
}

assertThrows(() => new Derived(), ReferenceError);

var setterThis;
var setterTarget = Object.create({
    set prop(value) {
        setterThis = this;
        this.setterValue = value;
    }
});
var setterBase = {setterTarget};
setterBase.setterTarget.prop = 41;
assertSame(setterTarget, setterThis);
assertSame(41, setterTarget.setterValue);
assertSame(undefined, setterBase.setterValue);

setterThis = undefined;
var setterKey = 'elementProp';
var setterElementTarget = Object.create({
    set elementProp(value) {
        setterThis = this;
        this.setterValue = value;
    }
});
var setterElementBase = {setterElementTarget};
setterElementBase.setterElementTarget[setterKey] = 42;
assertSame(setterElementTarget, setterThis);
assertSame(42, setterElementTarget.setterValue);
assertSame(undefined, setterElementBase.setterValue);

function testMegamorphicPropertyWriteReceiver(builtin) {
    class Sub1 extends builtin {
    }
    class Sub2 extends builtin {
    }

    Sub1.prototype.prop = 'A';
    Sub2.prototype.prop = 'B';

    assertSame('A', Object.getOwnPropertyDescriptor(Sub1.prototype, 'prop').value);
    assertSame('B', Object.getOwnPropertyDescriptor(Sub2.prototype, 'prop').value);

    var instance1 = new Sub1();
    var instance2 = new Sub2();
    assertSame('A', instance1.prop);
    assertSame('B', instance2.prop);
}

[
    Function,
    Object,
    Boolean,
    Error,
    EvalError,
    RangeError,
    ReferenceError,
    SyntaxError,
    TypeError,
    URIError,
    Number,
    Date,
    RegExp,
    Map,
].forEach(testMegamorphicPropertyWriteReceiver);
