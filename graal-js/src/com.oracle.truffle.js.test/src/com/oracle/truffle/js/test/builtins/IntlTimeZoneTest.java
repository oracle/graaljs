/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
 * DO NOT ALTER OR REMOVE COPYRIGHT NOTICES OR THIS FILE HEADER.
 *
 * The Universal Permissive License (UPL), Version 1.0
 *
 * Subject to the condition set forth below, permission is hereby granted to any
 * person obtaining a copy of this software, associated documentation and/or
 * data (collectively the "Software"), free of charge and under any and all
 * copyright rights in the Software, and any and all patent rights owned or
 * freely licensable by each licensor hereunder covering either (i) the
 * unmodified Software as contributed to or provided by such licensor, or (ii)
 * the Larger Works (as defined below), to deal in both
 *
 * (a) the Software, and
 *
 * (b) any piece of software and/or hardware listed in the lrgrwrks.txt file if
 * one is included with the Software each a "Larger Work" to which the Software
 * is contributed by such licensors),
 *
 * without restriction, including without limitation the rights to copy, create
 * derivative works of, display, perform, and distribute the Software and make,
 * use, sell, offer for sale, import, export, have made, and have sold the
 * Software and the Larger Work(s), and to sublicense the foregoing rights on
 * either these or other terms.
 *
 * This license is subject to the following condition:
 *
 * The above copyright notice and either this complete permission notice or at a
 * minimum a reference to the UPL must be included in all copies or substantial
 * portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
package com.oracle.truffle.js.test.builtins;

import static com.oracle.truffle.js.lang.JavaScriptLanguage.ID;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZoneId;

import org.graalvm.polyglot.Context;
import org.junit.Test;

import com.oracle.truffle.js.test.JSTest;

public class IntlTimeZoneTest extends JSTest {

    @Test
    public void testDefaultDateTimeFormatTimeZone() {
        String[][] zones = {
                        {"Z", "UTC"},
                        {"UT", "UTC"},
                        {"Etc/UTC", "UTC"},
                        {"GMT", "UTC"},
                        {"US/Eastern", "America/New_York"},
                        {"Asia/Calcutta", "Asia/Kolkata"},
                        {"Etc/GMT+5", "Etc/GMT+5"},
                        {"UTC+05:30", "+05:30"},
                        {"GMT+05:30", "+05:30"},
                        {"+05:30", "+05:30"},
                        {"+05:30:45", "+05:31"}
        };
        for (String[] zone : zones) {
            try (Context context = newContextBuilder(ID).timeZone(ZoneId.of(zone[0])).build()) {
                assertEquals(zone[0], zone[1], context.eval(ID, "new Intl.DateTimeFormat().resolvedOptions().timeZone").asString());
            }
        }
    }

    @Test
    public void testSupportedTimeZonesUsePrimaryIdentifiers() {
        try (Context context = newContextBuilder(ID).build()) {
            context.eval(ID, "const timeZones = Intl.supportedValuesOf('timeZone');");
            assertTrue(context.eval(ID, "timeZones.includes('Asia/Kolkata')").asBoolean());
            assertFalse(context.eval(ID, "timeZones.includes('Asia/Calcutta')").asBoolean());
        }
    }
}
