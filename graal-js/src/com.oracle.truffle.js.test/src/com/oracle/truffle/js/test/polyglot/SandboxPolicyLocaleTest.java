/*
 * Copyright (c) 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.test.polyglot;

import static org.junit.Assert.assertEquals;

import java.io.OutputStream;
import java.time.ZoneId;
import java.util.EnumSet;
import java.util.Locale;
import java.util.TimeZone;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Engine;
import org.graalvm.polyglot.SandboxPolicy;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;

import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.JSLanguageOptions;
import com.oracle.truffle.js.test.TestHelper;

@RunWith(Parameterized.class)
public class SandboxPolicyLocaleTest {

    @Parameterized.Parameter public SandboxPolicy policy;

    @Parameterized.Parameters(name = "{0}")
    public static EnumSet<SandboxPolicy> parameters() {
        return EnumSet.allOf(SandboxPolicy.class);
    }

    @Test
    public void testLocaleOptions() {
        for (String locale : new String[]{null, "", "fr-FR"}) {
            Context.Builder builder = Context.newBuilder("js");
            if (locale != null) {
                builder.option(JSContextOptions.LOCALE_NAME, locale);
            }
            try (TestHelper helper = new TestHelper(builder)) {
                helper.enterContext();
                try {
                    var options = helper.getRealm().getEnv().getOptions();
                    String expected = locale == null || locale.isEmpty() ? (policy == SandboxPolicy.TRUSTED ? "" : "en-US") : locale;
                    assertEquals(expected, JSContextOptions.fromOptionValues(policy, options).getLocale());
                    assertEquals(expected, JSLanguageOptions.fromOptionValues(policy, options).locale());
                } finally {
                    helper.leaveContext();
                }
            }
        }
    }

    @Test
    public void testDefaultsAndOverrides() {
        Assume.assumeFalse("Isolated policies require a native isolate library", policy.isStricterOrEqual(SandboxPolicy.ISOLATED));
        Locale previousLocale = Locale.getDefault();
        Locale previousDisplayLocale = Locale.getDefault(Locale.Category.DISPLAY);
        Locale previousFormatLocale = Locale.getDefault(Locale.Category.FORMAT);
        TimeZone previousTimeZone = TimeZone.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("de-AT"));
            TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Chatham"));
            for (boolean sharedEngine : new boolean[]{false, true}) {
                try (Engine engine = sharedEngine ? Engine.newBuilder("js").sandbox(policy).out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream()).build() : null) {
                    String defaultLocale = policy == SandboxPolicy.TRUSTED ? "de-AT" : "en-US";
                    String defaultTimeZone = policy == SandboxPolicy.TRUSTED ? "Pacific/Chatham" : "UTC";
                    int defaultOffset = policy == SandboxPolicy.TRUSTED ? -765 : 0;
                    assertLocaleAndTimeZone(newContextBuilder(engine), defaultLocale, defaultTimeZone, defaultOffset);
                    assertLocaleAndTimeZone(newContextBuilder(engine).option(JSContextOptions.LOCALE_NAME, "").timeZone(null), defaultLocale, defaultTimeZone, defaultOffset);
                    assertLocaleAndTimeZone(newContextBuilder(engine).option(JSContextOptions.LOCALE_NAME, "fr-FR"), "fr-FR", defaultTimeZone, defaultOffset);
                    assertLocaleAndTimeZone(newContextBuilder(engine).timeZone(ZoneId.of("Asia/Tokyo")), defaultLocale, "Asia/Tokyo", -540);
                    assertLocaleAndTimeZone(newContextBuilder(engine).option(JSContextOptions.LOCALE_NAME, "fr-FR").timeZone(ZoneId.of("Asia/Tokyo")), "fr-FR", "Asia/Tokyo", -540);
                    assertLocaleAndTimeZone(newContextBuilder(engine), defaultLocale, defaultTimeZone, defaultOffset);
                }
            }
        } finally {
            Locale.setDefault(previousLocale);
            Locale.setDefault(Locale.Category.DISPLAY, previousDisplayLocale);
            Locale.setDefault(Locale.Category.FORMAT, previousFormatLocale);
            TimeZone.setDefault(previousTimeZone);
        }
    }

    private Context.Builder newContextBuilder(Engine engine) {
        Context.Builder builder = Context.newBuilder("js").sandbox(policy).out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream());
        if (engine != null) {
            builder.engine(engine);
        }
        return builder;
    }

    private static void assertLocaleAndTimeZone(Context.Builder builder, String locale, String timeZone, int offset) {
        try (Context context = builder.option(JSContextOptions.ECMASCRIPT_VERSION_NAME, Integer.toString(JSConfig.ECMAScript2027)).build()) {
            assertEquals(locale, context.eval("js", "new Intl.NumberFormat().resolvedOptions().locale").asString());
            assertEquals(locale, context.eval("js", "new Intl.DateTimeFormat().resolvedOptions().locale").asString());
            String actualTimeZone = context.eval("js", "new Intl.DateTimeFormat().resolvedOptions().timeZone").asString();
            assertEquals(ZoneId.of(timeZone).normalized(), ZoneId.of(actualTimeZone).normalized());
            assertEquals(offset, context.eval("js", "new Date(0).getTimezoneOffset()").asInt());
            assertEquals(timeZone, context.eval("js", "Temporal.Now.timeZoneId()").asString());
            assertEquals(timeZone, context.eval("js", "Temporal.Instant.fromEpochMilliseconds(0).toZonedDateTimeISO(Temporal.Now.timeZoneId()).timeZoneId").asString());
        }
    }
}
