/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Deferred imports preserve dependency evaluation order with a patched Promise.prototype.then.
 *
 * @option ecmascript-version=staging
 * @option unhandled-rejections=throw
 */

load('assert.js');

globalThis.importDeferThenLog = [];
try {
    const ns = await import.defer('./module/fixtures/import_defer_promise_prototype_then_monkey_patch_root.mjs');

    assertSame('Deferred Module', ns[Symbol.toStringTag]);
    assertSame(2, globalThis.importDeferThenLog.length);
    assertSame('dep start', globalThis.importDeferThenLog[0]);
    assertSame('dep end', globalThis.importDeferThenLog[1]);

    assertSame(42, ns.value);
    assertSame(3, globalThis.importDeferThenLog.length);
    assertSame('root', globalThis.importDeferThenLog[2]);
} finally {
    delete globalThis.importDeferThenLog;
}
