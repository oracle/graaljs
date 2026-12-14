/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Nashorn missing-property and missing-method hooks also work for global and with bindings.
 *
 * @option nashorn-compat=true
 */

load('../assert.js');

__noSuchProperty__ = function(name) {
    return "property:" + name;
};
__noSuchMethod__ = function(name) {
    this[name] = function() {
        return "method:" + name;
    };
    return this[name];
};

assertSame("property:missingProperty", missingProperty);
assertSame("function", typeof missingMethod());
assertSame("method:missingMethod", missingMethod());

var withObject = {
    __noSuchProperty__: function(name) {
        return name.toUpperCase();
    }
};
with (withObject) {
    assertSame("FOO", foo);
    assertSame("BAR", bar);
}
