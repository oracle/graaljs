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
package com.oracle.truffle.js.parser;

import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.oracle.js.parser.ir.Module.ImportPhase;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.serialization.BytecodeDeserializer;
import com.oracle.truffle.api.bytecode.serialization.BytecodeSerializer;
import com.oracle.truffle.api.bytecode.serialization.SerializationUtils;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.strings.InternalByteArray;
import com.oracle.truffle.api.strings.TranscodingErrorHandler;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalFunctionNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalLexicalVariableNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalVariableNode;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.SafeInteger;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.objects.Null;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.InternalSlotId;

/**
 * Serialization support for bytecode-backed scripts.
 */
public final class BytecodeSnapshot {

    public static final int MAGIC = 0x534A4789; // \x89GJS (in little-endian order)
    private static final int VERSION = 1;
    private static final int HEADER_SIZE = 6 * Integer.BYTES;

    private static final byte TYPE_STRING = 1;
    private static final byte TYPE_TRUFFLE_STRING = 2;
    private static final byte TYPE_FUNCTION_DATA = 3;
    private static final byte TYPE_SOURCE = 4;
    private static final byte TYPE_SCRIPT_OR_MODULE = 5;
    private static final byte TYPE_HIDDEN_KEY = 6;
    private static final byte TYPE_OBJECT = 7;
    private static final byte TYPE_OBJECT_ARRAY = 8;
    private static final byte TYPE_INTEGER = 9;
    private static final byte TYPE_LONG = 10;
    private static final byte TYPE_DOUBLE = 11;
    private static final byte TYPE_BOOLEAN = 12;
    private static final byte TYPE_BIG_INT = 13;
    private static final byte TYPE_SAFE_INTEGER = 14;
    private static final byte TYPE_UNDEFINED = 15;
    private static final byte TYPE_NULL = 16;
    private static final byte TYPE_JS_NULL = 17;
    private static final byte TYPE_INTERNAL_SLOT_ID = 18;
    private static final byte TYPE_FRAME_DESCRIPTOR = 19;
    private static final byte TYPE_CLASS = 20;
    private static final byte TYPE_INT_ARRAY = 21;
    private static final byte TYPE_LONG_ARRAY = 22;
    private static final byte TYPE_BYTE_ARRAY = 23;
    private static final byte TYPE_BOOLEAN_ARRAY = 24;
    private static final byte TYPE_DOUBLE_ARRAY = 25;
    private static final byte TYPE_DECLARE_GLOBAL_NODE_ARRAY = 26;
    private static final byte TYPE_RESERVED_STRING = 27;
    private static final byte TYPE_RESERVED_TRUFFLE_STRING = 28;
    private static final byte TYPE_ERROR_TYPE = 29;
    private static final byte TYPE_IMPORT_PHASE = 30;

    private static final byte DECLARE_GLOBAL_VARIABLE = 0;
    private static final byte DECLARE_GLOBAL_FUNCTION = 1;
    private static final byte DECLARE_GLOBAL_LEXICAL = 2;

    private static final List<Class<?>> RESERVED_CLASSES = List.of();
    private static final List<String> RESERVED_STRINGS = List.of(
                    JSFunction.PROGRAM_FUNCTION_NAME,
                    ":switch");
    private static final List<TruffleString> RESERVED_TRUFFLE_STRINGS = List.of(
                    Strings.constant(JSFunction.PROGRAM_FUNCTION_NAME),
                    Strings.constant(":switch"),
                    ScopeFrameNode.PARENT_SCOPE_IDENTIFIER,
                    ScopeFrameNode.BLOCK_SCOPE_IDENTIFIER,
                    ScopeFrameNode.EVAL_SCOPE_IDENTIFIER,
                    Strings.constant("<return>"),
                    Strings.constant("<arguments>"),
                    JSFrameUtil.THIS_SLOT_ID,
                    Strings.THIS,
                    Strings.GLOBAL_THIS,
                    Strings.ARGUMENTS,
                    Strings.GET,
                    Strings.SET,
                    Strings.FUNCTION,
                    Strings.OBJECT,
                    Strings.UNDEFINED,
                    Strings.HINT_NUMBER,
                    Strings.TO_STRING,
                    Strings.VALUE_OF,
                    Strings.VALUE);
    private static final List<HiddenKey> RESERVED_HIDDEN_KEYS = List.of(
                    JSFunction.CLASS_ELEMENTS_ID,
                    JSFunction.CLASS_INITIALIZERS_ID,
                    JSFunction.PRIVATE_BRAND_ID,
                    JSFunction.DEBUG_SCOPE_ID);

    private BytecodeSnapshot() {
    }

    public static boolean isBytecodeSnapshot(ByteBuffer buffer) {
        return buffer.remaining() >= Integer.BYTES && buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN).getInt(buffer.position()) == MAGIC;
    }

    @SuppressWarnings("unchecked")
    public static byte[] serialize(ScriptNode script, Source source) throws IOException {
        if (!(script.getRootNode() instanceof JSBytecodeRootNode root)) {
            throw new IllegalArgumentException("script is not bytecode-backed");
        }
        BytecodeRootNodes<JSBytecodeRootNode> roots = (BytecodeRootNodes<JSBytecodeRootNode>) root.getRootNodes();
        ByteArrayOutputStream payloadBytes = new ByteArrayOutputStream();
        Serializer serializer = new Serializer();
        try (DataOutputStream payload = new DataOutputStream(payloadBytes)) {
            roots.serializeBuilderBytecode(payload, serializer);
        }
        long size = HEADER_SIZE + serializer.stringTableSize() + payloadBytes.size();
        if (size > Integer.MAX_VALUE) {
            throw new IOException("Bytecode snapshot is too large");
        }

        String code = source.getCharacters().toString();
        ByteBuffer snapshot = ByteBuffer.allocate((int) size).order(ByteOrder.LITTLE_ENDIAN);
        snapshot.putInt(MAGIC);
        snapshot.putInt(VERSION);
        snapshot.putInt(code.length());
        snapshot.putInt(code.hashCode());
        snapshot.putInt(serializer.identityCount());
        serializer.writeStringTable(snapshot);
        snapshot.put(payloadBytes.toByteArray());
        return snapshot.array();
    }

    public static ScriptNode deserialize(JSContext context, Source source, ByteBuffer snapshot) throws IOException {
        ByteBuffer bytes = snapshot.slice().order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.remaining() < HEADER_SIZE) {
            throw new IOException("Truncated bytecode snapshot header");
        }
        if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION) {
            throw new IllegalArgumentException("Unsupported bytecode snapshot");
        }
        int sourceLength = bytes.getInt();
        int sourceHash = bytes.getInt();
        String code = source.getCharacters().toString();
        if (code.length() != sourceLength || code.hashCode() != sourceHash) {
            throw new IllegalArgumentException("Bytecode snapshot source verification failed");
        }
        ScriptOrModule scriptOrModule = NodeFactory.getInstance(context).createScript(context, source);
        int maximumLength = bytes.limit();
        int identityCount = checkedLength(bytes.getInt(), maximumLength, "identity count");
        List<TruffleString> strings;
        try {
            strings = readStrings(bytes);
        } catch (BufferUnderflowException e) {
            throw new IOException("Truncated bytecode snapshot string table", e);
        }
        Deserializer deserializer = new Deserializer(context, source, scriptOrModule, identityCount, strings, maximumLength);
        ByteBuffer payload = bytes.slice();
        Supplier<DataInput> input = () -> SerializationUtils.createByteBufferDataInput(payload.duplicate().order(ByteOrder.BIG_ENDIAN));
        BytecodeRootNodes<JSBytecodeRootNode> roots;
        try {
            roots = JSBytecodeRootNodeGen.deserializeBuilderBytecode(context.getLanguage(), context.getLanguageOptions().bytecodeConfig(), input, deserializer);
        } catch (IllegalArgumentException | AssertionError | IndexOutOfBoundsException | NegativeArraySizeException | ClassCastException e) {
            throw new IOException("Malformed bytecode snapshot", e);
        }
        if (roots.count() == 0) {
            throw new IOException("Bytecode snapshot has no roots");
        }
        for (int i = 0; i < roots.count(); i++) {
            JSBytecodeRootNode root = roots.getNode(i);
            JSFunctionData functionData = root.getFunctionData();
            if (functionData != null && functionData.getRootNode() == null) {
                functionData.setRootNode(root);
            }
        }
        JSBytecodeRootNode root = roots.getNode(0);
        if (root.getFunctionData() == null) {
            throw new IOException("Bytecode snapshot has no entry function");
        }
        return ScriptNode.fromFunctionData(root.getFunctionData());
    }

    private static List<TruffleString> readStrings(ByteBuffer bytes) throws IOException {
        int count = checkedLength(bytes.getInt(), bytes.remaining() / Integer.BYTES, "string count");
        List<TruffleString> strings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int length = checkedLength(bytes.getInt(), bytes.remaining(), "string byte length");
            byte[] data = new byte[length];
            bytes.get(data);
            TruffleString utf8 = TruffleString.fromByteArrayUncached(data, TruffleString.Encoding.UTF_8, false);
            TruffleString value = utf8.switchEncodingUncached(TruffleString.Encoding.UTF_16, TranscodingErrorHandler.DEFAULT_KEEP_SURROGATES_IN_UTF8);
            // Lone surrogates are allowed, but other malformed bytes must not become U+FFFD.
            if (!utf8.isValidUncached(TruffleString.Encoding.UTF_8) &&
                            !utf8.equals(value.switchEncodingUncached(TruffleString.Encoding.UTF_8, TranscodingErrorHandler.DEFAULT_KEEP_SURROGATES_IN_UTF8))) {
                throw new IOException("Invalid bytecode snapshot string encoding");
            }
            strings.add(value);
        }
        return strings;
    }

    private static int readLength(DataInput input, int maximumLength, String description) throws IOException {
        return checkedLength(input.readInt(), maximumLength, description);
    }

    private static int checkedLength(int length, int maximumLength, String description) throws IOException {
        if (length < 0 || length > maximumLength) {
            throw new IOException("Invalid bytecode snapshot " + description + ": " + length);
        }
        return length;
    }

    private static final class Serializer implements BytecodeSerializer {
        private final IdentityHashMap<Object, Integer> objects = new IdentityHashMap<>();
        private final Map<TruffleString, Integer> strings = new LinkedHashMap<>();

        @Override
        public void serialize(SerializerContext context, DataOutput output, Object object) throws IOException {
            if (object == null) {
                output.writeByte(TYPE_NULL);
                return;
            }
            if (object instanceof String string) {
                int reservedId = RESERVED_STRINGS.indexOf(string);
                if (reservedId >= 0) {
                    if (reservedId > 0xff) {
                        throw new AssertionError(reservedId);
                    }
                    output.writeByte(TYPE_RESERVED_STRING);
                    output.writeByte(reservedId);
                } else {
                    output.writeByte(TYPE_STRING);
                    output.writeInt(stringId(string));
                }
            } else if (object instanceof TruffleString string) {
                int reservedId = RESERVED_TRUFFLE_STRINGS.indexOf(string);
                if (reservedId >= 0) {
                    if (reservedId > 0xff) {
                        throw new AssertionError(reservedId);
                    }
                    output.writeByte(TYPE_RESERVED_TRUFFLE_STRING);
                    output.writeByte(reservedId);
                } else {
                    output.writeByte(TYPE_TRUFFLE_STRING);
                    output.writeInt(stringId(string));
                }
            } else if (object instanceof JSFunctionData functionData) {
                output.writeByte(TYPE_FUNCTION_DATA);
                output.writeInt(identityId(functionData));
                output.writeInt(functionData.getLength());
                output.writeInt(stringId(functionData.getName()));
                output.writeInt(functionData.getFlags());
            } else if (object instanceof Source) {
                output.writeByte(TYPE_SOURCE);
            } else if (object instanceof ScriptOrModule) {
                output.writeByte(TYPE_SCRIPT_OR_MODULE);
            } else if (object instanceof HiddenKey hiddenKey) {
                int reservedId = reservedHiddenKeyId(hiddenKey);
                output.writeByte(TYPE_HIDDEN_KEY);
                output.writeInt(reservedId);
            } else if (object.getClass() == Object.class) {
                output.writeByte(TYPE_OBJECT);
                output.writeInt(identityId(object));
            } else if (object instanceof DeclareGlobalNode[] declarations) {
                output.writeByte(TYPE_DECLARE_GLOBAL_NODE_ARRAY);
                output.writeInt(declarations.length);
                for (DeclareGlobalNode declaration : declarations) {
                    if (declaration instanceof DeclareGlobalVariableNode variable) {
                        output.writeByte(DECLARE_GLOBAL_VARIABLE);
                        output.writeBoolean(variable.isConfigurable());
                    } else if (declaration instanceof DeclareGlobalFunctionNode function) {
                        output.writeByte(DECLARE_GLOBAL_FUNCTION);
                        output.writeBoolean(function.isConfigurable());
                    } else if (declaration instanceof DeclareGlobalLexicalVariableNode lexical) {
                        output.writeByte(DECLARE_GLOBAL_LEXICAL);
                        output.writeBoolean(lexical.isConst());
                    } else {
                        throw new IOException("Unsupported global declaration: " + declaration.getClass().getName());
                    }
                    serialize(context, output, declaration.getVarName());
                }
            } else if (object instanceof Object[] array) {
                output.writeByte(TYPE_OBJECT_ARRAY);
                output.writeInt(array.length);
                for (Object element : array) {
                    serialize(context, output, element);
                }
            } else if (object instanceof Integer value) {
                output.writeByte(TYPE_INTEGER);
                output.writeInt(value);
            } else if (object instanceof Long value) {
                output.writeByte(TYPE_LONG);
                output.writeLong(value);
            } else if (object instanceof Double value) {
                output.writeByte(TYPE_DOUBLE);
                output.writeDouble(value);
            } else if (object instanceof Boolean value) {
                output.writeByte(TYPE_BOOLEAN);
                output.writeBoolean(value);
            } else if (object instanceof BigInt value) {
                output.writeByte(TYPE_BIG_INT);
                output.writeInt(stringId(value.toString()));
            } else if (object instanceof SafeInteger value) {
                output.writeByte(TYPE_SAFE_INTEGER);
                output.writeLong(value.longValue());
            } else if (object == Undefined.instance) {
                output.writeByte(TYPE_UNDEFINED);
            } else if (object == Null.instance) {
                output.writeByte(TYPE_JS_NULL);
            } else if (object instanceof InternalSlotId slotId) {
                output.writeByte(TYPE_INTERNAL_SLOT_ID);
                output.writeInt(identityId(slotId));
                output.writeInt(stringId(slotId.getDescription()));
                output.writeInt(slotId.getOrdinal());
            } else if (object instanceof FrameDescriptor descriptor) {
                output.writeByte(TYPE_FRAME_DESCRIPTOR);
                output.writeInt(identityId(descriptor));
                serialize(context, output, descriptor.getDefaultValue());
                output.writeInt(descriptor.getNumberOfSlots());
                for (int i = 0; i < descriptor.getNumberOfSlots(); i++) {
                    output.writeByte(descriptor.getSlotKind(i).ordinal());
                    serialize(context, output, descriptor.getSlotName(i));
                    serialize(context, output, descriptor.getSlotInfo(i));
                }
                serialize(context, output, descriptor.getInfo());
            } else if (object instanceof JSErrorType value) {
                output.writeByte(TYPE_ERROR_TYPE);
                output.writeByte(value.ordinal());
            } else if (object instanceof ImportPhase value) {
                output.writeByte(TYPE_IMPORT_PHASE);
                output.writeByte(value.ordinal());
            } else if (object instanceof Class<?> value) {
                output.writeByte(TYPE_CLASS);
                output.writeInt(classId(value));
            } else if (object instanceof int[] array) {
                output.writeByte(TYPE_INT_ARRAY);
                output.writeInt(array.length);
                for (int value : array) {
                    output.writeInt(value);
                }
            } else if (object instanceof long[] array) {
                output.writeByte(TYPE_LONG_ARRAY);
                output.writeInt(array.length);
                for (long value : array) {
                    output.writeLong(value);
                }
            } else if (object instanceof double[] array) {
                output.writeByte(TYPE_DOUBLE_ARRAY);
                output.writeInt(array.length);
                for (double value : array) {
                    output.writeDouble(value);
                }
            } else if (object instanceof byte[] array) {
                output.writeByte(TYPE_BYTE_ARRAY);
                output.writeInt(array.length);
                output.write(array);
            } else if (object instanceof boolean[] array) {
                output.writeByte(TYPE_BOOLEAN_ARRAY);
                output.writeInt(array.length);
                for (boolean value : array) {
                    output.writeBoolean(value);
                }
            } else {
                throw new IOException("Unsupported constant type: " + object.getClass().getName());
            }
        }

        private int stringId(String value) {
            return stringId(Strings.fromJavaString(value));
        }

        private int stringId(TruffleString value) {
            return strings.computeIfAbsent(value, unused -> strings.size());
        }

        private static int reservedHiddenKeyId(HiddenKey hiddenKey) throws IOException {
            int id = RESERVED_HIDDEN_KEYS.indexOf(hiddenKey);
            if (id == -1) {
                throw new IOException("Unregistered HiddenKey: " + hiddenKey.getName() + "; add it to RESERVED_HIDDEN_KEYS");
            }
            return id;
        }

        private static int classId(Class<?> clazz) throws IOException {
            int id = RESERVED_CLASSES.indexOf(clazz);
            if (id == -1) {
                throw new IOException("Unregistered class: " + clazz.getTypeName() + "; add it to RESERVED_CLASSES");
            }
            return id;
        }

        private int identityId(Object object) {
            return objects.computeIfAbsent(object, key -> objects.size());
        }

        int identityCount() {
            return objects.size();
        }

        private static TruffleString asUTF8(TruffleString value) {
            return value.switchEncodingUncached(TruffleString.Encoding.UTF_8, TranscodingErrorHandler.DEFAULT_KEEP_SURROGATES_IN_UTF8);
        }

        long stringTableSize() {
            long size = (long) Integer.BYTES * strings.size();
            for (TruffleString value : strings.keySet()) {
                size += asUTF8(value).byteLength(TruffleString.Encoding.UTF_8);
            }
            return size;
        }

        void writeStringTable(ByteBuffer output) {
            output.putInt(strings.size());
            for (TruffleString value : strings.keySet()) {
                TruffleString utf8 = asUTF8(value);
                InternalByteArray bytes = utf8.getInternalByteArrayUncached(TruffleString.Encoding.UTF_8);
                output.putInt(bytes.getLength());
                output.put(bytes.getArray(), bytes.getOffset(), bytes.getLength());
            }
        }
    }

    private static final class Deserializer implements BytecodeDeserializer {
        private static final ImportPhase[] IMPORT_PHASES = ImportPhase.values();

        private final JSContext context;
        private final Source source;
        private final ScriptOrModule scriptOrModule;
        private final List<Object> objects;
        private final List<TruffleString> strings;
        private final int maximumLength;

        Deserializer(JSContext context, Source source, ScriptOrModule scriptOrModule, int identityCount, List<TruffleString> strings, int maximumLength) {
            this.context = context;
            this.source = source;
            this.scriptOrModule = scriptOrModule;
            this.objects = new ArrayList<>(Collections.nCopies(identityCount, null));
            this.strings = strings;
            this.maximumLength = maximumLength;
        }

        @Override
        public Object deserialize(DeserializerContext deserializerContext, DataInput input) throws IOException {
            byte type = input.readByte();
            return switch (type) {
                case TYPE_NULL -> null;
                case TYPE_STRING -> readString(input);
                case TYPE_TRUFFLE_STRING -> readTruffleString(input);
                case TYPE_RESERVED_STRING -> getString(RESERVED_STRINGS, input.readUnsignedByte());
                case TYPE_RESERVED_TRUFFLE_STRING -> getString(RESERVED_TRUFFLE_STRINGS, input.readUnsignedByte());
                case TYPE_FUNCTION_DATA -> readFunctionData(input);
                case TYPE_SOURCE -> source;
                case TYPE_SCRIPT_OR_MODULE -> scriptOrModule;
                case TYPE_HIDDEN_KEY -> readHiddenKey(input);
                case TYPE_OBJECT -> resolveIdentity(input.readInt(), Object::new);
                case TYPE_OBJECT_ARRAY -> readObjectArray(deserializerContext, input);
                case TYPE_INTEGER -> input.readInt();
                case TYPE_LONG -> input.readLong();
                case TYPE_DOUBLE -> input.readDouble();
                case TYPE_BOOLEAN -> input.readBoolean();
                case TYPE_BIG_INT -> BigInt.valueOf(readString(input));
                case TYPE_SAFE_INTEGER -> SafeInteger.valueOf(input.readLong());
                case TYPE_UNDEFINED -> Undefined.instance;
                case TYPE_INTERNAL_SLOT_ID -> readInternalSlotId(input);
                case TYPE_FRAME_DESCRIPTOR -> readFrameDescriptor(deserializerContext, input);
                case TYPE_ERROR_TYPE -> readEnum(input, JSErrorType.errorTypes());
                case TYPE_IMPORT_PHASE -> readEnum(input, IMPORT_PHASES);
                case TYPE_CLASS -> readClass(input);
                case TYPE_INT_ARRAY -> readIntArray(input);
                case TYPE_LONG_ARRAY -> readLongArray(input);
                case TYPE_DOUBLE_ARRAY -> readDoubleArray(input);
                case TYPE_BYTE_ARRAY -> readByteArray(input);
                case TYPE_BOOLEAN_ARRAY -> readBooleanArray(input);
                case TYPE_JS_NULL -> Null.instance;
                case TYPE_DECLARE_GLOBAL_NODE_ARRAY -> readDeclareGlobalNodeArray(deserializerContext, input);
                default -> throw new IOException("Unknown bytecode snapshot constant tag: " + type);
            };
        }

        private String readString(DataInput input) throws IOException {
            return Strings.toJavaString(readTruffleString(input));
        }

        private TruffleString readTruffleString(DataInput input) throws IOException {
            return getString(strings, input.readInt());
        }

        private static <T> T getString(List<T> strings, int id) throws IOException {
            if (id < 0 || id >= strings.size()) {
                throw new IOException("Invalid bytecode snapshot string: " + id);
            }
            return strings.get(id);
        }

        private JSFunctionData readFunctionData(DataInput input) throws IOException {
            int id = input.readInt();
            int length = input.readInt();
            TruffleString name = readTruffleString(input);
            int flags = input.readInt();
            return (JSFunctionData) resolveIdentity(id, () -> JSFunctionData.create(context, null, null, null, length, name, flags));
        }

        private static HiddenKey readHiddenKey(DataInput input) throws IOException {
            int id = input.readInt();
            if (id < 0 || id >= RESERVED_HIDDEN_KEYS.size()) {
                throw new IOException("Invalid bytecode snapshot hidden key: " + id);
            }
            return RESERVED_HIDDEN_KEYS.get(id);
        }

        private InternalSlotId readInternalSlotId(DataInput input) throws IOException {
            int id = input.readInt();
            String description = readString(input);
            int ordinal = input.readInt();
            return (InternalSlotId) resolveIdentity(id, () -> new InternalSlotId(description, ordinal));
        }

        private FrameDescriptor readFrameDescriptor(DeserializerContext deserializerContext, DataInput input) throws IOException {
            int id = input.readInt();
            Object defaultValue = deserialize(deserializerContext, input);
            int slotCount = readLength(input, maximumLength, "frame slot count");
            FrameDescriptor.Builder builder = FrameDescriptor.newBuilder(slotCount).defaultValue(defaultValue);
            for (int i = 0; i < slotCount; i++) {
                int kindId = input.readUnsignedByte();
                if (kindId >= FrameSlotKind.values().length) {
                    throw new IOException("Invalid bytecode snapshot frame slot kind: " + kindId);
                }
                FrameSlotKind kind = FrameSlotKind.values()[kindId];
                Object name = deserialize(deserializerContext, input);
                Object info = deserialize(deserializerContext, input);
                builder.addSlot(kind, name, info);
            }
            builder.info(deserialize(deserializerContext, input));
            FrameDescriptor descriptor = builder.build();
            return (FrameDescriptor) resolveIdentity(id, descriptor);
        }

        private Object resolveIdentity(int id, Object value) throws IOException {
            return resolveIdentity(id, () -> value);
        }

        private Object resolveIdentity(int id, Supplier<Object> factory) throws IOException {
            if (id < 0 || id >= objects.size()) {
                throw new IOException("Invalid bytecode snapshot identity: " + id);
            }
            Object value = objects.get(id);
            if (value == null) {
                value = factory.get();
                objects.set(id, value);
            }
            return value;
        }

        private static <E extends Enum<E>> E readEnum(DataInput input, E[] values) throws IOException {
            int ordinal = input.readUnsignedByte();
            if (ordinal >= values.length) {
                throw new IOException("Invalid bytecode snapshot enum ordinal: " + ordinal);
            }
            return values[ordinal];
        }

        private static Class<?> readClass(DataInput input) throws IOException {
            int id = input.readInt();
            if (id < 0 || id >= RESERVED_CLASSES.size()) {
                throw new IOException("Invalid bytecode snapshot class id: " + id);
            }
            return RESERVED_CLASSES.get(id);
        }

        private int[] readIntArray(DataInput input) throws IOException {
            int[] array = new int[readLength(input, maximumLength, "int array length")];
            for (int i = 0; i < array.length; i++) {
                array[i] = input.readInt();
            }
            return array;
        }

        private long[] readLongArray(DataInput input) throws IOException {
            long[] array = new long[readLength(input, maximumLength, "long array length")];
            for (int i = 0; i < array.length; i++) {
                array[i] = input.readLong();
            }
            return array;
        }

        private double[] readDoubleArray(DataInput input) throws IOException {
            double[] array = new double[readLength(input, maximumLength, "double array length")];
            for (int i = 0; i < array.length; i++) {
                array[i] = input.readDouble();
            }
            return array;
        }

        private byte[] readByteArray(DataInput input) throws IOException {
            byte[] array = new byte[readLength(input, maximumLength, "byte array length")];
            input.readFully(array);
            return array;
        }

        private boolean[] readBooleanArray(DataInput input) throws IOException {
            boolean[] array = new boolean[readLength(input, maximumLength, "boolean array length")];
            for (int i = 0; i < array.length; i++) {
                array[i] = input.readBoolean();
            }
            return array;
        }

        private DeclareGlobalNode[] readDeclareGlobalNodeArray(DeserializerContext deserializerContext, DataInput input) throws IOException {
            DeclareGlobalNode[] declarations = new DeclareGlobalNode[readLength(input, maximumLength, "global declaration count")];
            for (int i = 0; i < declarations.length; i++) {
                byte kind = input.readByte();
                boolean flag = input.readBoolean();
                Object name = deserialize(deserializerContext, input);
                if (!(name instanceof TruffleString varName)) {
                    throw new IOException("Invalid global declaration name");
                }
                declarations[i] = switch (kind) {
                    case DECLARE_GLOBAL_VARIABLE -> DeclareGlobalVariableNode.create(varName, flag);
                    case DECLARE_GLOBAL_FUNCTION -> DeclareGlobalFunctionNode.create(varName, flag);
                    case DECLARE_GLOBAL_LEXICAL -> DeclareGlobalLexicalVariableNode.create(varName, flag);
                    default -> throw new IOException("Invalid global declaration kind: " + kind);
                };
            }
            return declarations;
        }

        private Object[] readObjectArray(DeserializerContext deserializerContext, DataInput input) throws IOException {
            Object[] array = new Object[readLength(input, maximumLength, "object array length")];
            for (int i = 0; i < array.length; i++) {
                array[i] = deserialize(deserializerContext, input);
            }
            return array;
        }
    }
}
