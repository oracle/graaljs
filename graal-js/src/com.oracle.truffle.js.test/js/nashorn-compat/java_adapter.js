/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Nashorn implicitly creates host adapters for Java interfaces and abstract classes.
 *
 * @option nashorn-compat=true
 */

load('../assert.js');

var runnableCalls = 0;
var runnable = new java.lang.Runnable({
    run: function() {
        runnableCalls++;
    }
});
runnable.run();
assertSame(1, runnableCalls);

var functionCalls = 0;
var functionRunnable = new java.lang.Runnable(function() {
    functionCalls++;
});
functionRunnable.run();
assertSame(1, functionCalls);

var timerTaskCalls = 0;
var timerTask = new java.util.TimerTask({
    run: function() {
        timerTaskCalls++;
    }
});
timerTask.run();
assertSame(1, timerTaskCalls);
