/*
 * Copyright (c) 2018, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.trufflenode.buffer;

import java.nio.ByteBuffer;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.ImportStatic;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.InvalidBufferOffsetException;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.CachedLibrary;
import com.oracle.truffle.api.nodes.LoopNode;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.array.ArrayBufferViewGetByteLengthNode;
import com.oracle.truffle.js.nodes.cast.JSToIntegerAsLongNode;
import com.oracle.truffle.js.nodes.function.JSBuiltin;
import com.oracle.truffle.js.runtime.Boundaries;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSArrayBufferObject;
import com.oracle.truffle.js.runtime.builtins.JSTypedArrayObject;
import com.oracle.truffle.js.runtime.interop.JSInteropUtil;
import com.oracle.truffle.js.runtime.objects.Undefined;

@ImportStatic(JSConfig.class)
public abstract class NIOBufferUTF8SliceNode extends NIOBufferAccessNode {
    public NIOBufferUTF8SliceNode(JSContext context, JSBuiltin builtin) {
        super(context, builtin);
    }

    @Specialization(guards = "isJSDirectOrSharedArrayBuffer(target.getArrayBuffer())")
    final Object sliceDirect(JSTypedArrayObject target, Object start, Object end,
                    @Cached @Shared JSToIntegerAsLongNode toIntNode,
                    @Cached @Shared ArrayBufferViewGetByteLengthNode getLengthNode,
                    @Cached @Shared TruffleString.FromByteArrayNode fromByteArrayNode,
                    @Cached @Shared TruffleString.SwitchEncodingNode switchEncodingNode,
                    @Cached @Shared InlinedBranchProfile errorBranch) {
        JSArrayBufferObject arrayBuffer = target.getArrayBuffer();
        ByteBuffer rawBuffer = getDirectByteBuffer(arrayBuffer);

        return slice(target, start, end, rawBuffer,
                        toIntNode, getLengthNode, fromByteArrayNode, switchEncodingNode, errorBranch, null);
    }

    @Specialization(guards = "isJSHeapArrayBuffer(target.getArrayBuffer())")
    final Object sliceHeap(JSTypedArrayObject target, Object start, Object end,
                    @Cached @Shared JSToIntegerAsLongNode toIntNode,
                    @Cached @Shared ArrayBufferViewGetByteLengthNode getLengthNode,
                    @Cached @Shared TruffleString.FromByteArrayNode fromByteArrayNode,
                    @Cached @Shared TruffleString.SwitchEncodingNode switchEncodingNode,
                    @Cached @Shared InlinedBranchProfile errorBranch) {
        JSArrayBufferObject arrayBuffer = target.getArrayBuffer();
        ByteBuffer rawBuffer = Boundaries.byteBufferWrap(JSArrayBufferObject.getByteArray(arrayBuffer));

        return slice(target, start, end, rawBuffer,
                        toIntNode, getLengthNode, fromByteArrayNode, switchEncodingNode, errorBranch, null);
    }

    @Specialization(guards = "isJSInteropArrayBuffer(target.getArrayBuffer())")
    final Object sliceInterop(JSTypedArrayObject target, Object start, Object end,
                    @Cached @Shared JSToIntegerAsLongNode toIntNode,
                    @Cached @Shared ArrayBufferViewGetByteLengthNode getLengthNode,
                    @Cached @Shared TruffleString.FromByteArrayNode fromByteArrayNode,
                    @Cached @Shared TruffleString.SwitchEncodingNode switchEncodingNode,
                    @Cached @Shared InlinedBranchProfile errorBranch,
                    @CachedLibrary(limit = "1") InteropLibrary asByteBufferInterop,
                    @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary hostInterop,
                    @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary bufferInterop) {
        JSArrayBufferObject arrayBuffer = target.getArrayBuffer();
        ByteBuffer rawBuffer;
        ByteBuffer maybeRawBuffer = JSInteropUtil.foreignInteropBufferAsByteBuffer(arrayBuffer, asByteBufferInterop, hostInterop, getRealm());
        if (maybeRawBuffer != null) {
            // We have direct read access to the backing ByteBuffer.
            rawBuffer = maybeRawBuffer;
        } else {
            // Read from the foreign buffer object using InteropLibrary.
            rawBuffer = null;
        }

        return slice(target, start, end, rawBuffer,
                        toIntNode, getLengthNode, fromByteArrayNode, switchEncodingNode, errorBranch, bufferInterop);
    }

    private Object slice(JSTypedArrayObject target, Object start, Object end, ByteBuffer rawBuffer,
                    JSToIntegerAsLongNode toIntNode,
                    ArrayBufferViewGetByteLengthNode getLengthNode,
                    TruffleString.FromByteArrayNode fromByteArrayNode,
                    TruffleString.SwitchEncodingNode switchEncodingNode,
                    InlinedBranchProfile errorBranch,
                    InteropLibrary interop) {
        int bufferLength = getLengthNode.executeInt(this, target, getContext());
        if (bufferLength == 0) {
            // By default, an empty buffer returns an empty string
            return Strings.EMPTY_STRING;
        }
        int byteOffset = getOffset(target);

        long actualStart;
        if (start == Undefined.instance) {
            actualStart = 0;
        } else {
            actualStart = toIntNode.executeLong(start);
            if (actualStart < 0) {
                errorBranch.enter(this);
                throw indexOutOfRange();
            }
        }
        long actualEnd;
        if (end == Undefined.instance) {
            actualEnd = bufferLength;
        } else {
            actualEnd = toIntNode.executeLong(end);
            if (actualEnd < 0) {
                errorBranch.enter(this);
                throw indexOutOfRange();
            }
        }

        if (actualEnd <= actualStart) {
            return Strings.EMPTY_STRING;
        }

        if (actualEnd > bufferLength) {
            errorBranch.enter(this);
            throw indexOutOfRange();
        }

        int sliceStart = (int) actualStart;
        int sliceEnd = (int) actualEnd;
        int length = sliceEnd - sliceStart;
        if (length > getContext().getStringLengthLimit()) {
            errorBranch.enter(this);
            throw stringTooLong();
        }

        byte[] data;
        if (interop == null || rawBuffer != null) {
            data = copySliceToByteArray(rawBuffer, byteOffset, sliceStart, sliceEnd, length);
        } else {
            data = copyBufferSliceToByteArray(target.getArrayBuffer(), byteOffset, sliceStart, length, interop, errorBranch);
        }
        LoopNode.reportLoopCount(this, length);

        TruffleString utf8String = fromByteArrayNode.execute(data, TruffleString.Encoding.UTF_8, false);
        TruffleString utf16String = switchEncodingNode.execute(utf8String, TruffleString.Encoding.UTF_16);
        if (Strings.length(utf16String) > getContext().getStringLengthLimit()) {
            errorBranch.enter(this);
            throw stringTooLong();
        }
        return utf16String;
    }

    @TruffleBoundary
    private static byte[] copySliceToByteArray(ByteBuffer sourceBuffer, int byteOffset, int start, int end, int length) {
        assert start >= 0 && end >= 0 && length == end - start && length <= sourceBuffer.capacity() - byteOffset;
        byte[] slicedData = new byte[length];
        sourceBuffer.get(byteOffset + start, slicedData, 0, length);
        return slicedData;
    }

    protected byte[] copyBufferSliceToByteArray(Object buffer, int byteOffset, int start, int length, InteropLibrary interop, InlinedBranchProfile errorBranch) {
        try {
            byte[] copyBuffer = new byte[length];
            interop.readBuffer(buffer, (long) byteOffset + start, copyBuffer, 0, length);
            return copyBuffer;
        } catch (InvalidBufferOffsetException e) {
            errorBranch.enter(this);
            throw Errors.createRangeErrorInvalidBufferOffset();
        } catch (UnsupportedMessageException e) {
            throw Errors.shouldNotReachHere(e);
        }
    }

    @SuppressWarnings("unused")
    @Specialization(guards = {"!isJSArrayBufferView(target)"})
    static Object sliceNotBuffer(Object target, Object start, Object end) {
        throw notBuffer();
    }
}
