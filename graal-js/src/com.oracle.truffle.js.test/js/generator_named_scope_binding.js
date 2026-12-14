/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * Named generator expressions retain their immutable name binding in parameters and the body.
 */

load('assert.js');

var g = 'outside';
var probeBefore = function() { return g; };
var setBefore = function() { g = null; };
var probeParams, setParams, probeBody, setBody;

var func = function* g(
  _ = (
    probeParams = function() { return g; },
    setParams = function() { g = null; }
  )
) {
  probeBody = function() { return g; };
  setBody = function() { g = null; };
};

func().next();

assertSame('outside', probeBefore());
setBefore();
assertSame(null, probeBefore());

assertSame(func, probeParams());
setParams();
assertSame(func, probeParams());

assertSame(func, probeBody());
setBody();
assertSame(func, probeBody());
