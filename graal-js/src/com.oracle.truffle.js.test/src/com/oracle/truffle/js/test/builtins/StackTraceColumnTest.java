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
package com.oracle.truffle.js.test.builtins;

import static org.junit.Assert.assertEquals;

import java.io.IOException;
import java.nio.ByteBuffer;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Value;
import org.junit.Test;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.parser.BytecodeSnapshot;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

public class StackTraceColumnTest extends JSTest {
    private static final String PREPARE_STACK = """
                    Error.prepareStackTrace = (_, frames) => frames.map(f => ({
                        name: f.getFunctionName(),
                        line: f.getLineNumber(),
                        column: f.getColumnNumber()
                    }));
                    """;

    @Test
    public void testComputedCallColumns() {
        long callerLine = PREPARE_STACK.lines().count() + 3;
        try (Context context = newContextBuilder().option(JSContextOptions.STACK_TRACE_API_NAME, "true").build()) {
            for (String call : new String[]{
                            "obj[\"(\"].m()",
                            "obj[\"[\"].m()",
                            "obj[\"x.y\"].m()",
                            "(obj[\"(\"]).m()",
                            "obj[/* ) */ \"(\"].m()",
                            "obj[\"(\"]?.m()",
                            "obj[\"(\"]\n  .m()"}) {
                for (String arguments : new String[]{
                                "",
                                "1",
                                "1, 2",
                                "1, 2, 3",
                                "1, 2, 3, 4",
                                "1, 2, 3, 4, 5",
                                "...[1, 2]"}) {
                    String invocation = call.substring(0, call.length() - 2) + "(" + arguments + ")";
                    String caller = "function caller() { return " + invocation + "; }";
                    String source = PREPARE_STACK + """
                                    (function () {
                                    const obj = Object.fromEntries(['(', '[', 'x.y'].map(key => [key, {m() { return new Error().stack; }}]));
                                    %s
                                    return caller().find(f => f.name === 'caller');
                                    })()
                                    """.formatted(caller);
                    Value frame = context.eval("js", source);
                    int target = call.contains("?.") ? caller.indexOf("obj") : caller.lastIndexOf(".m") + 1;
                    int newline = caller.lastIndexOf('\n', target);
                    assertEquals(call, newline < 0 ? callerLine : callerLine + 1, frame.getMember("line").asInt());
                    assertEquals(call, target - newline, frame.getMember("column").asInt());
                }
            }
        }
    }

    @Test
    public void testBytecodeSnapshotAndReparse() throws IOException {
        // Snapshot and source-update coverage is specific to the bytecode implementation.
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "default").option(JSContextOptions.STACK_TRACE_API_NAME, "true"))) {
            helper.enterContext();
            try {
                String caller = "function caller() { return obj['('].m(); }";
                String code = PREPARE_STACK + """
                                var obj = {'(': {m() { return new Error().stack; }}};
                                %s
                                caller().find(f => f.name === 'caller').column;
                                """.formatted(caller);
                Source source = Source.newBuilder("js", code, "stack-columns.js").build();
                ScriptNode original = helper.parse(code);
                ScriptNode restored = BytecodeSnapshot.deserialize(helper.getJSContext(), source, ByteBuffer.wrap(BytecodeSnapshot.serialize(original, source)));
                for (ScriptNode script : new ScriptNode[]{original, restored}) {
                    assertEquals(caller.lastIndexOf(".m") + 2, script.run(helper.getRealm()));
                    ((JSBytecodeRootNode) script.getRootNode()).getRootNodes().update(BytecodeConfig.COMPLETE);
                    assertEquals(caller.lastIndexOf(".m") + 2, script.run(helper.getRealm()));
                }
            } finally {
                helper.leaveContext();
            }
        }
    }
}
