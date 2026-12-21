/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

load("assert.js");

{
    let count = 0;
    function* withStatement() {
        with ((yield "object", { x: ++count })) {
            yield () => x;
            return x;
        }
    }
    const iterator = withStatement();
    assertSame("object", iterator.next().value);
    const readX = iterator.next().value;
    assertSame(1, readX());
    assertSame(1, iterator.next().value);
    assertSame(1, readX());
    assertSame(1, count);
}
