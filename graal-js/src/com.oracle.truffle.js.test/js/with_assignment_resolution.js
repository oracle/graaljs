/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Assignments in with scopes resolve bindings before right-hand-side side effects.
 */

load('assert.js');

for (const useResult of [false, true]) {
    (function testDeletedOuterBinding() {
        let value = 0;
        const events = [];
        const outerTarget = {value: 1};
        const outerScope = new Proxy(outerTarget, {
            has(target, key) {
                if (key === 'value') {
                    events.push('outer has');
                }
                return Reflect.has(target, key);
            },
            set(target, key, newValue, receiver) {
                if (key === 'value') {
                    events.push('outer set');
                }
                return Reflect.set(target, key, newValue, receiver);
            }
        });
        const innerScope = new Proxy({}, {
            has(target, key) {
                if (key === 'value') {
                    events.push('inner has');
                }
                return Reflect.has(target, key);
            }
        });
        with (outerScope) {
            with (innerScope) {
                if (useResult) {
                    assertSame(2, value = (events.push('rhs'), delete outerTarget.value, 2));
                } else {
                    value = (events.push('rhs'), delete outerTarget.value, 2);
                }
            }
        }
        assertSame(0, value);
        assertSame(2, outerTarget.value);
        assertSameContent(['inner has', 'outer has', 'rhs', 'outer has', 'outer set'], events);
    })();

    (function testCompoundAssignment() {
        let value = 0;
        const outerScope = {value: 1};
        with (outerScope) {
            with ({}) {
                if (useResult) {
                    assertSame(3, value += (delete outerScope.value, 2));
                } else {
                    value += (delete outerScope.value, 2);
                }
            }
        }
        assertSame(0, value);
        assertSame(3, outerScope.value);
    })();

    (function testAddedOuterBinding() {
        let value = 0;
        const outerScope = {};
        with (outerScope) {
            with ({}) {
                if (useResult) {
                    assertSame(2, value = (outerScope.value = 1, 2));
                } else {
                    value = (outerScope.value = 1, 2);
                }
            }
        }
        assertSame(2, value);
        assertSame(1, outerScope.value);
    })();

    (function testChangedUnscopables() {
        let value = 0;
        const outerScope = {value: 1, [Symbol.unscopables]: {}};
        with (outerScope) {
            with ({}) {
                if (useResult) {
                    assertSame(2, value = (outerScope[Symbol.unscopables].value = true, 2));
                } else {
                    value = (outerScope[Symbol.unscopables].value = true, 2);
                }
            }
        }
        assertSame(0, value);
        assertSame(2, outerScope.value);
    })();
}

var bciWithAssignmentEval = 0;
(function testEvalIntroducedBinding() {
    with ({}) {
        bciWithAssignmentEval = eval('var bciWithAssignmentEval = 1; 2');
    }
    assertSame(1, bciWithAssignmentEval);
})();
assertSame(2, bciWithAssignmentEval);
