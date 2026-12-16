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
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.OutputStream;
import java.util.List;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.ResourceLimits;
import org.graalvm.polyglot.SandboxPolicy;
import org.graalvm.polyglot.Source;
import org.junit.Test;

import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.test.SourceURLTest;
import com.oracle.truffle.js.test.TestHelper;

public class SandboxPolicySourceURLTest {

    @Test
    public void testSourceURLDoesNotMakeSourceInternal() {
        SourceURLTest.checkSourceURLInternal(SandboxPolicy.CONSTRAINED);
    }

    @Test
    public void testSourceURLWithoutEnteredContext() {
        for (SandboxPolicy policy : List.of(SandboxPolicy.TRUSTED, SandboxPolicy.CONSTRAINED)) {
            var builder = Context.newBuilder(JavaScriptLanguage.ID).sandbox(policy).out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream());
            try (TestHelper helper = new TestHelper(builder)) {
                var script = helper.parse("42; //# sourceURL=internal:test.js");
                assertEquals(policy == SandboxPolicy.TRUSTED, script.getRootNode().getSourceSection().getSource().isInternal());
            }
        }
    }

    @Test
    public void testSourceURLPreservesInternalSource() {
        testSourceURLPreservesInternalSource(SandboxPolicy.TRUSTED);
        testSourceURLPreservesInternalSource(SandboxPolicy.CONSTRAINED);
    }

    private static void testSourceURLPreservesInternalSource(SandboxPolicy policy) {
        try (Context context = Context.newBuilder(JavaScriptLanguage.ID).sandbox(policy).out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream()).build()) {
            context.eval(Source.newBuilder(JavaScriptLanguage.ID, "function dumpStack() { return new Error().stack; } function throwError() { throw new Error(); }", "common.js").buildLiteral());
            for (String sourceURL : List.of("renamed.js", "internal:renamed.js")) {
                Source source = Source.newBuilder(JavaScriptLanguage.ID, "dumpStack(); //# sourceURL=" + sourceURL, "original.js").internal(true).buildLiteral();
                String stack = context.eval(source).asString();
                assertFalse(stack, stack.contains(sourceURL));
                assertFalse(stack, stack.contains("original.js"));

                Source throwingSource = Source.newBuilder(JavaScriptLanguage.ID, "throwError(); //# sourceURL=" + sourceURL, "original.js").internal(true).buildLiteral();
                PolyglotException exception = assertThrows(PolyglotException.class, () -> context.eval(throwingSource));
                assertTrue(exception.isGuestException());
                SourceURLTest.verifyGuestFrames(exception, List.of("common.js"));
            }
        }
    }

    @Test
    public void testSourceURLStatementLimit() {
        String loop = "var n = 0; for (var i = 0; i < 10000; i++) { n++; } n;";
        for (SandboxPolicy policy : List.of(SandboxPolicy.TRUSTED, SandboxPolicy.CONSTRAINED)) {
            for (String directive : List.of("", "\n//# sourceURL=ordinary.js", "\n//# sourceURL=internal:limit.js")) {
                String script = loop + directive;
                String quotedScript = "'" + script.replace("\n", "\\n") + "'";
                for (String code : List.of(script,
                                "eval(" + quotedScript + ")",
                                "(0, eval)(" + quotedScript + ")",
                                "Function(" + quotedScript + ")()",
                                "(function*() {}).constructor(" + quotedScript + ")().next()",
                                "(async function() {}).constructor(" + quotedScript + ")()",
                                "(async function*() {}).constructor(" + quotedScript + ")().next()")) {
                    for (String sourceName : List.of("original.js", "internal:limit.js")) {
                        ResourceLimits limits = ResourceLimits.newBuilder().statementLimit(1000, source -> !source.isInternal()).build();
                        Context context = Context.newBuilder(JavaScriptLanguage.ID).sandbox(policy).//
                                        out(OutputStream.nullOutputStream()).err(OutputStream.nullOutputStream()).//
                                        resourceLimits(limits).build();
                        try {
                            Source source = Source.newBuilder(JavaScriptLanguage.ID, code, sourceName).buildLiteral();
                            if (policy == SandboxPolicy.TRUSTED && directive.contains("sourceURL=internal:")) {
                                context.eval(source);
                            } else {
                                PolyglotException exception = assertThrows(policy + ": " + code, PolyglotException.class, () -> context.eval(source));
                                assertTrue(exception.isResourceExhausted());
                                assertTrue(exception.isCancelled());
                            }
                        } finally {
                            context.close(true);
                        }
                    }
                }
            }
        }
    }
}
