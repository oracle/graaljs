/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * Licensed under the Universal Permissive License v 1.0 as shown at http://oss.oracle.com/licenses/upl.
 */

/**
 * @option temporal=true
 * @option timezone=Asia/Calcutta
 */

load('../assert.js');

assertSame('Asia/Kolkata', Temporal.Now.timeZoneId());
assertSame('Asia/Kolkata', Temporal.Now.zonedDateTimeISO().timeZoneId);
