/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * @option temporal=true
 * @option timezone=Antarctica/South_Pole
 */

load('../assert.js');

assertSame('Antarctica/McMurdo', Temporal.Now.timeZoneId());
assertTrue(Intl.supportedValuesOf('timeZone').includes('Antarctica/McMurdo'));
