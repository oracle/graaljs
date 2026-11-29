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
package com.oracle.truffle.js.test.tools;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Map;

import org.junit.Assert;
import org.junit.Test;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.nodes.function.EvalNode;
import com.oracle.truffle.js.parser.BytecodeSnapshot;
import com.oracle.truffle.js.parser.JavaScriptTranslator;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.interop.JSONStringifyInteropTest.InvocableMemberObject;
import com.oracle.truffle.js.test.TestHelper;

public class BytecodeSnapshotTest extends JSTest {

    @Override
    public void setup() {
        testHelper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"));
        testHelper.enterContext();
    }

    @Override
    public void close() {
        testHelper.leaveContext();
        super.close();
    }

    @Test
    public void testFunctionRootMetadataAcrossSnapshotAndReparse() throws IOException {
        JSContext context = testHelper.getJSContext();
        String code = "async function a() { await 0; } function* g() { yield 0; } " +
                        "function outer() { return function inner() { return 42; }; } outer()();";
        Source source = Source.newBuilder(JavaScriptLanguage.ID, code, "metadata-snapshot.js").build();
        ScriptNode original = JavaScriptTranslator.translateScript(NodeFactory.getInstance(context), context, source, false, "", "");
        byte[] snapshot = BytecodeSnapshot.serialize(original, source);
        Source restoredSource = Source.newBuilder(JavaScriptLanguage.ID, code, "restored-metadata-snapshot.js").build();
        ScriptNode restored = BytecodeSnapshot.deserialize(context, restoredSource, ByteBuffer.wrap(snapshot));
        JSBytecodeRootNode entry = (JSBytecodeRootNode) restored.getRootNode();
        var scriptOrModule = entry.getActiveScriptOrModule();
        assertNotNull(scriptOrModule);
        assertSame(restoredSource, scriptOrModule.getSource());
        assertEquals(42, restored.run(testHelper.getRealm()));

        for (int pass = 0; pass < 2; pass++) {
            for (var bytecodeRoot : entry.getRootNodes().getNodes()) {
                JSBytecodeRootNode root = (JSBytecodeRootNode) bytecodeRoot;
                assertSame(scriptOrModule, root.getActiveScriptOrModule());
                assertSame(scriptOrModule, EvalNode.findActiveScriptOrModule(root));
            }
            if (pass == 0) {
                entry.getRootNodes().update(BytecodeConfig.COMPLETE);
            }
        }
        assertEquals(42, restored.run(testHelper.getRealm()));
    }

    @Test
    public void testNamedForeignCallsAcrossSnapshotAndReparse() throws IOException {
        JSContext context = testHelper.getJSContext();
        testHelper.getPolyglotContext().getBindings(JavaScriptLanguage.ID).putMember("foreign", new InvocableMemberObject(Map.of("foo", 42, "bar", 43)));
        String code = """
                        function receiver() { return foreign; }
                        function failArgs() { throw new Error('Arguments must not be evaluated'); }
                        function call(obj) {
                            if (obj?.bar?.(failArgs()) !== undefined || obj.foo?.(...failArgs()) !== undefined) {
                                throw new Error('Optional calls must short-circuit for unreadable members');
                            }
                            return obj.foo() + obj.bar(1) + obj.foo(1, 2) + obj.bar(1, 2, 3) + obj.foo(1, 2, 3, 4) + obj.bar(1, 2, 3, 4, 5) + obj.foo(...[1, 2]) +
                                receiver().foo() + receiver().bar(1) + receiver().foo(1, 2) + receiver().bar(1, 2, 3) + receiver().foo(1, 2, 3, 4) +
                                receiver().bar(1, 2, 3, 4, 5) + receiver().foo(...[1, 2]) + (receiver()?.foo)() + obj?.bar(1);
                        }
                        call(foreign);
                        """;
        Source source = Source.newBuilder(JavaScriptLanguage.ID, code, "named-calls-snapshot.js").build();
        ScriptNode original = JavaScriptTranslator.translateScript(NodeFactory.getInstance(context), context, source, false, "", "");
        byte[] snapshot = BytecodeSnapshot.serialize(original, source);
        ScriptNode restored = BytecodeSnapshot.deserialize(context, source, ByteBuffer.wrap(snapshot));
        JSBytecodeRootNode entry = (JSBytecodeRootNode) restored.getRootNode();
        for (int pass = 0; pass < 2; pass++) {
            assertEquals(679, restored.run(testHelper.getRealm()));
            assertEquals(679, restored.run(testHelper.getRealm()));
            entry.getRootNodes().update(BytecodeConfig.COMPLETE);
        }
    }

    @Test
    public void testReservedConstants() throws IOException {
        Object[] reserved = {Strings.THIS, ScopeFrameNode.PARENT_SCOPE_IDENTIFIER,
                        JSFunction.CLASS_ELEMENTS_ID, JSFunction.CLASS_INITIALIZERS_ID, JSFunction.PRIVATE_BRAND_ID, JSFunction.DEBUG_SCOPE_ID};
        Object[] constants = {reserved, "ordinary", Strings.fromJavaString("ordinary"), JSFunction.PRIVATE_BRAND_ID, JSFunction.PRIVATE_BRAND_ID};
        Snapshot snapshot = createConstantSnapshot(constants);
        ScriptNode restored = BytecodeSnapshot.deserialize(testHelper.getJSContext(), snapshot.source, ByteBuffer.wrap(snapshot.bytes));
        JSBytecodeRootNode root = (JSBytecodeRootNode) restored.getRootNode();
        for (int pass = 0; pass < 2; pass++) {
            Object[] result = getArrayConstant(root);
            Object[] restoredReserved = (Object[]) result[0];
            assertEquals(reserved.length, restoredReserved.length);
            for (int i = 0; i < reserved.length; i++) {
                assertSame(reserved[i], restoredReserved[i]);
            }
            assertEquals("ordinary", result[1]);
            assertEquals("ordinary", Strings.toJavaString((TruffleString) result[2]));
            assertSame(JSFunction.PRIVATE_BRAND_ID, result[3]);
            assertSame(result[3], result[4]);
            root.getRootNodes().update(BytecodeConfig.COMPLETE);
        }
    }

    @Test
    public void testLongStringsAcrossSnapshotAndReparse() throws IOException {
        String name = "f".repeat(65_536);
        String text = "\u0000\ud800x\udfff\u20ac\ud83d\ude00".repeat(16_384);
        BigInt bigInt = BigInt.valueOf("9".repeat(65_536));
        Snapshot snapshot = createConstantSnapshot(new Object[]{text, Strings.fromJavaString(text), bigInt}, Strings.fromJavaString(name));
        ScriptNode restored = BytecodeSnapshot.deserialize(testHelper.getJSContext(), snapshot.source, ByteBuffer.wrap(snapshot.bytes));
        JSBytecodeRootNode root = (JSBytecodeRootNode) restored.getRootNode();
        for (int pass = 0; pass < 2; pass++) {
            assertEquals(name, Strings.toJavaString(root.getFunctionData().getName()));
            Object[] constants = getArrayConstant(root);
            assertEquals(text, constants[0]);
            assertEquals(text, Strings.toJavaString((TruffleString) constants[1]));
            assertEquals(bigInt, constants[2]);
            root.getRootNodes().update(BytecodeConfig.COMPLETE);
        }
    }

    @Test
    public void testTypedConstantArrayLiterals() throws IOException {
        JSContext context = testHelper.getJSContext();
        Source source = Source.newBuilder(JavaScriptLanguage.ID, """
                        function arrays() { return [[1, 2], [128, 257], [1.25, 2.5], ['x', 'y']]; }
                        var first = arrays();
                        for (var array of first) array[0] = 'changed';
                        var second = arrays();
                        second[0][0] === 1 && second[1][0] === 128 && second[2][0] === 1.25 && second[3][0] === 'x';
                        """, "typed-array-literals.js").build();
        ScriptNode original = JavaScriptTranslator.translateScript(NodeFactory.getInstance(context), context, source, false, "", "");
        for (Class<?> operation : new Class<?>[]{JSBytecodeRootNode.ConstantByteArrayLiteral.class, JSBytecodeRootNode.ConstantIntArrayLiteral.class,
                        JSBytecodeRootNode.ConstantDoubleArrayLiteral.class, JSBytecodeRootNode.ConstantObjectArrayLiteral.class}) {
            boolean found = false;
            for (var root : ((JSBytecodeRootNode) original.getRootNode()).getRootNodes().getNodes()) {
                for (var instruction : root.getBytecodeNode().getInstructions()) {
                    found |= instruction.getDescriptor().getOperationClass() == operation;
                }
            }
            assertTrue(operation.getSimpleName(), found);
        }
        ScriptNode restored = BytecodeSnapshot.deserialize(context, source, ByteBuffer.wrap(BytecodeSnapshot.serialize(original, source)));
        for (ScriptNode script : new ScriptNode[]{original, restored}) {
            assertEquals(true, script.run(testHelper.getRealm()));
            ((JSBytecodeRootNode) script.getRootNode()).getRootNodes().update(BytecodeConfig.COMPLETE);
            assertEquals(true, script.run(testHelper.getRealm()));
        }
    }

    @Test
    public void testDoubleArrayConstants() throws IOException {
        double[] values = {0.0, -0.0, 1.25, -3.5, Double.MIN_VALUE, Double.MAX_VALUE,
                        Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN};
        Snapshot snapshot = createConstantSnapshot(new Object[]{new double[0], values});
        ScriptNode restored = BytecodeSnapshot.deserialize(testHelper.getJSContext(), snapshot.source, ByteBuffer.wrap(snapshot.bytes));
        JSBytecodeRootNode root = (JSBytecodeRootNode) restored.getRootNode();
        for (int pass = 0; pass < 2; pass++) {
            Object[] constants = getArrayConstant(root);
            assertEquals(0, ((double[]) constants[0]).length);
            double[] actual = (double[]) constants[1];
            assertEquals(values.length, actual.length);
            for (int i = 0; i < values.length; i++) {
                assertEquals(Double.doubleToRawLongBits(values[i]), Double.doubleToRawLongBits(actual[i]));
            }
            root.getRootNodes().update(BytecodeConfig.COMPLETE);
        }
    }

    @Test
    public void rejectUnregisteredHiddenKeys() {
        for (String name : new String[]{"unregistered", JSFunction.PRIVATE_BRAND_ID.getName()}) {
            IOException exception = Assert.assertThrows(IOException.class, () -> createConstantSnapshot(new Object[]{new HiddenKey(name)}));
            assertTrue(exception.getMessage(), exception.getMessage().contains("RESERVED_HIDDEN_KEYS"));
        }
    }

    @Test
    public void rejectUnregisteredClass() {
        IOException exception = Assert.assertThrows(IOException.class, () -> createConstantSnapshot(new Object[]{String.class}));
        assertEquals("Unregistered class: java.lang.String; add it to RESERVED_CLASSES", exception.getMessage());
    }

    private static Object[] getArrayConstant(JSBytecodeRootNode root) {
        for (var instruction : root.getBytecodeNode().getInstructions()) {
            for (var argument : instruction.getArguments()) {
                if (argument.getKind() == Instruction.Argument.Kind.CONSTANT && argument.asConstant() instanceof Object[] array) {
                    return array;
                }
            }
        }
        throw new AssertionError("Missing array constant");
    }

    private Snapshot createConstantSnapshot(Object[] constants) throws IOException {
        return createConstantSnapshot(constants, Strings.EMPTY_STRING);
    }

    private Snapshot createConstantSnapshot(Object[] constants, TruffleString functionName) throws IOException {
        JSContext context = testHelper.getJSContext();
        Source source = Source.newBuilder(JavaScriptLanguage.ID, "", "constants-snapshot.js").build();
        BytecodeRootNodes<JSBytecodeRootNode> roots = JSBytecodeRootNodeGen.create(context.getLanguage(), BytecodeConfig.DEFAULT, b -> {
            b.beginRoot();
            b.beginReturn();
            b.emitLoadConstant(constants);
            b.endReturn();
            b.endRoot();
        });
        JSBytecodeRootNode root = roots.getNode(0);
        JSFunctionData functionData = JSFunctionData.createCallOnly(context, root.getCallTarget(), 0, functionName);
        root.setFunctionData(functionData, Strings.EMPTY_STRING, NodeFactory.getInstance(context).createScript(context, source));
        functionData.setRootNode(root);
        return new Snapshot(source, BytecodeSnapshot.serialize(ScriptNode.fromFunctionData(functionData), source));
    }

    @Test
    public void rejectTruncatedHeader() throws IOException {
        Snapshot snapshot = createSnapshot();
        for (int length = 0; length < 6 * Integer.BYTES; length++) {
            byte[] truncated = new byte[length];
            System.arraycopy(snapshot.bytes, 0, truncated, 0, Math.min(length, snapshot.bytes.length));
            assertMalformed(snapshot.source, truncated);
        }
    }

    @Test
    public void rejectPreviousSnapshotVersion() throws IOException {
        Snapshot snapshot = createSnapshot();
        byte[] previousVersion = snapshot.bytes.clone();
        ByteBuffer bytes = ByteBuffer.wrap(previousVersion).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(Integer.BYTES, bytes.getInt(Integer.BYTES) - 1);
        Assert.assertThrows(IllegalArgumentException.class,
                        () -> BytecodeSnapshot.deserialize(testHelper.getJSContext(), snapshot.source, ByteBuffer.wrap(previousVersion)));
    }

    @Test
    public void rejectMismatchedSource() throws IOException {
        Snapshot snapshot = createSnapshot();
        String code = snapshot.source.getCharacters().toString();
        String differentHash = code.substring(0, code.length() - 1) + " ";
        String differentLength = "\0" + code; // A leading zero code unit does not affect String.hashCode().
        assertEquals(code.length(), differentHash.length());
        assertEquals(code.hashCode(), differentLength.hashCode());
        for (String mismatch : new String[]{differentLength, differentHash}) {
            Source source = Source.newBuilder(JavaScriptLanguage.ID, mismatch, snapshot.source.getName()).build();
            IllegalArgumentException exception = Assert.assertThrows(IllegalArgumentException.class,
                            () -> BytecodeSnapshot.deserialize(testHelper.getJSContext(), source, ByteBuffer.wrap(snapshot.bytes)));
            assertEquals("Bytecode snapshot source verification failed", exception.getMessage());
        }
    }

    @Test
    public void rejectInvalidTableLengths() throws IOException {
        Snapshot snapshot = createSnapshot();

        byte[] negativeIdentityCount = snapshot.bytes.clone();
        ByteBuffer.wrap(negativeIdentityCount).order(ByteOrder.LITTLE_ENDIAN).putInt(4 * Integer.BYTES, -1);
        assertMalformed(snapshot.source, negativeIdentityCount);

        byte[] excessiveIdentityCount = snapshot.bytes.clone();
        ByteBuffer.wrap(excessiveIdentityCount).order(ByteOrder.LITTLE_ENDIAN).putInt(4 * Integer.BYTES, snapshot.bytes.length + 1);
        assertMalformed(snapshot.source, excessiveIdentityCount);

        byte[] negativeStringCount = snapshot.bytes.clone();
        ByteBuffer.wrap(negativeStringCount).order(ByteOrder.LITTLE_ENDIAN).putInt(5 * Integer.BYTES, -1);
        assertMalformed(snapshot.source, negativeStringCount);

        byte[] excessiveStringCount = snapshot.bytes.clone();
        ByteBuffer.wrap(excessiveStringCount).order(ByteOrder.LITTLE_ENDIAN).putInt(5 * Integer.BYTES, snapshot.bytes.length + 1);
        assertMalformed(snapshot.source, excessiveStringCount);

        for (int invalidByteLength : new int[]{-1, Integer.MAX_VALUE}) {
            byte[] invalidString = snapshot.bytes.clone();
            ByteBuffer.wrap(invalidString).order(ByteOrder.LITTLE_ENDIAN).putInt(6 * Integer.BYTES, invalidByteLength);
            assertMalformed(snapshot.source, invalidString);
        }
    }

    @Test
    public void rejectMalformedStringEncoding() throws IOException {
        Snapshot snapshot = createConstantSnapshot(new Object[]{"bad"});
        ByteBuffer bytes = ByteBuffer.wrap(snapshot.bytes).order(ByteOrder.LITTLE_ENDIAN);
        bytes.position(6 * Integer.BYTES);
        while (bytes.getInt() == 0) {
            // Skip empty strings.
        }
        bytes.put((byte) 0xff);
        assertMalformed(snapshot.source, snapshot.bytes);
    }

    @Test
    public void rejectTruncatedStringTable() throws IOException {
        Snapshot snapshot = createSnapshot();
        int payloadOffset = payloadOffset(snapshot.bytes);
        byte[] truncated = new byte[payloadOffset - 1];
        System.arraycopy(snapshot.bytes, 0, truncated, 0, truncated.length);
        assertMalformed(snapshot.source, truncated);
    }

    @Test
    public void rejectPartialStringLength() throws IOException {
        Snapshot snapshot = createSnapshot();
        ByteBuffer bytes = ByteBuffer.wrap(Arrays.copyOf(snapshot.bytes, 8 * Integer.BYTES)).order(ByteOrder.LITTLE_ENDIAN);
        bytes.position(4 * Integer.BYTES);
        bytes.putInt(0).putInt(2); // No identities, two strings.
        bytes.putInt(1).put((byte) 'a'); // Only three bytes remain for the second length.
        assertMalformed(snapshot.source, bytes.array());
    }

    @Test
    public void rejectInvalidPayloadMagic() throws IOException {
        Snapshot snapshot = createSnapshot();
        byte[] corrupted = snapshot.bytes.clone();
        ByteBuffer.wrap(corrupted).order(ByteOrder.BIG_ENDIAN).putShort(payloadOffset(corrupted), Short.MAX_VALUE);
        assertMalformed(snapshot.source, corrupted);
    }

    @Test
    public void rejectUnknownOperationCode() throws IOException {
        Snapshot snapshot = createSnapshot();
        byte[] corrupted = snapshot.bytes.clone();
        // The builder payload starts with an int magic and a short version before the first opcode.
        int opcodeOffset = payloadOffset(corrupted) + Integer.BYTES + Short.BYTES;
        ByteBuffer.wrap(corrupted).order(ByteOrder.BIG_ENDIAN).putShort(opcodeOffset, Short.MAX_VALUE);
        assertMalformed(snapshot.source, corrupted);
    }

    private Snapshot createSnapshot() throws IOException {
        JSContext context = testHelper.getJSContext();
        Source source = Source.newBuilder(JavaScriptLanguage.ID, "var malformedSnapshotUniqueName = [1, 2, 3];", "malformedSnapshot.js").build();
        ScriptNode script = JavaScriptTranslator.translateScript(NodeFactory.getInstance(context), context, source, false, "", "");
        return new Snapshot(source, BytecodeSnapshot.serialize(script, source));
    }

    private void assertMalformed(Source source, byte[] bytes) {
        Assert.assertThrows(IOException.class, () -> BytecodeSnapshot.deserialize(testHelper.getJSContext(), source, ByteBuffer.wrap(bytes)));
    }

    private static int payloadOffset(byte[] snapshot) {
        ByteBuffer bytes = ByteBuffer.wrap(snapshot).order(ByteOrder.LITTLE_ENDIAN);
        bytes.position(5 * Integer.BYTES);
        int stringCount = bytes.getInt();
        for (int i = 0; i < stringCount; i++) {
            int byteLength = bytes.getInt();
            bytes.position(bytes.position() + byteLength);
        }
        return bytes.position();
    }

    private record Snapshot(Source source, byte[] bytes) {
    }
}
