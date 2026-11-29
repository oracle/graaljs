/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Computed methods, accessors, and public and private auto-accessors initialize and call correctly.
 *
 * @option ecmascript-version=staging
 */

load('assert.js');

let setterCalls = 0;
class C {
    ['m']() {
        return 'M';
    }
    get ['a']() {
        return 'A';
    }
    set ['a'](value) {
        setterCalls++;
        this._value = value;
    }
    static ['s']() {
        return 'S';
    }
}

const c = new C();
assertSame('M', c.m());
assertSame('A', c.a);
c.a = 42;
assertSame(1, setterCalls);
assertSame(42, c._value);
assertSame('S', C.s());

let privateStaticProbe;
class D {
    static #value = 'private';
    static #wrap(value) {
        this.#value = value;
        return this.#value;
    }
    static {
        privateStaticProbe = D.#value;
    }
    static update() {
        return this.#wrap('updated');
    }
}
assertSame('private', privateStaticProbe);
assertSame('updated', D.update());

class E {
    accessor x = 1;
}
const e = new E();
assertSame(1, e.x);
e.x = 5;
assertSame(5, e.x);

class F {
    set #m(v) {
        this._v = v;
    }
    method() {
        const self = this;
        function inner() {
            self.#m = 'ok';
        }
        inner();
    }
}
const f = new F();
f.method();
assertSame('ok', f._v);

const publicAutoAccessorKey = Symbol('public-auto-accessor');
class PublicAutoAccessors {
    accessor [publicAutoAccessorKey] = 1;
    static accessor computed = 2;
}
const publicAutoAccessors = new PublicAutoAccessors();
assertSame(1, publicAutoAccessors[publicAutoAccessorKey]);
publicAutoAccessors[publicAutoAccessorKey] = 3;
assertSame(3, publicAutoAccessors[publicAutoAccessorKey]);
assertSame(2, PublicAutoAccessors.computed);
PublicAutoAccessors.computed = 4;
assertSame(4, PublicAutoAccessors.computed);

class AutoAccessorBase {
    get instanceValue() {
        return 5;
    }

    static get staticValue() {
        return 6;
    }
}
class AutoAccessorDerived extends AutoAccessorBase {
    accessor instance = super.instanceValue;
    static accessor stat = super.staticValue;
}
const autoAccessorDerived = new AutoAccessorDerived();
assertSame(5, autoAccessorDerived.instance);
assertSame(6, AutoAccessorDerived.stat);
