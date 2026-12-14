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
package com.oracle.truffle.js.nodes.wasm;

import java.util.ArrayList;
import java.util.List;

import org.graalvm.collections.EconomicSet;

import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.exception.AbstractTruffleException;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.profiles.BranchProfile;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JavaScriptBaseNode;
import com.oracle.truffle.js.nodes.access.GetIteratorNode;
import com.oracle.truffle.js.nodes.access.IsObjectNode;
import com.oracle.truffle.js.nodes.access.IteratorCloseNode;
import com.oracle.truffle.js.nodes.access.IteratorStepNode;
import com.oracle.truffle.js.nodes.access.IteratorValueNode;
import com.oracle.truffle.js.nodes.access.PropertyGetNode;
import com.oracle.truffle.js.nodes.cast.JSToStringNode;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSException;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.objects.IteratorRecord;
import com.oracle.truffle.js.runtime.objects.Null;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.SimpleArrayList;

/** Converts the WebAssemblyCompileOptions dictionary used by the WebAssembly JS API. */
public abstract class WebAssemblyCompileOptionsNode extends JavaScriptBaseNode {

    private static final TruffleString BUILTINS = Strings.constant("builtins");
    private static final TruffleString IMPORTED_STRING_CONSTANTS = Strings.constant("importedStringConstants");
    private static final String JS_STRING = "js-string";
    private static final List<String> KNOWN_BUILTIN_SETS = List.of(JS_STRING);

    @Child private IsObjectNode isObjectNode;
    @Child private PropertyGetNode getBuiltinsNode;
    @Child private PropertyGetNode getImportedStringConstantsNode;
    @Child private GetIteratorNode getIteratorNode;
    @Child private IteratorStepNode iteratorStepNode;
    @Child private IteratorValueNode iteratorValueNode;
    @Child private IteratorCloseNode iteratorCloseNode;
    @Child private JSToStringNode toStringNode;
    @Child private TruffleString.ToValidStringNode toValidStringNode;
    @Child private TruffleString.ToJavaStringNode toJavaStringNode;

    protected WebAssemblyCompileOptionsNode(JSContext context) {
        this.isObjectNode = IsObjectNode.create();
        this.getBuiltinsNode = PropertyGetNode.create(BUILTINS, context);
        this.getImportedStringConstantsNode = PropertyGetNode.create(IMPORTED_STRING_CONSTANTS, context);
        this.getIteratorNode = GetIteratorNode.create();
        this.iteratorStepNode = IteratorStepNode.create();
        this.iteratorValueNode = IteratorValueNode.create();
        this.iteratorCloseNode = IteratorCloseNode.create(context);
        this.toStringNode = JSToStringNode.create();
        this.toValidStringNode = TruffleString.ToValidStringNode.create();
        this.toJavaStringNode = TruffleString.ToJavaStringNode.create();
    }

    @NeverDefault
    public static WebAssemblyCompileOptionsNode create(JSContext context) {
        return WebAssemblyCompileOptionsNodeGen.create(context);
    }

    public abstract WebAssemblyCompileOptions execute(Object options);

    @Specialization
    protected WebAssemblyCompileOptions convert(Object options,
                    @Cached InlinedBranchProfile growProfile) {
        if (options == Undefined.instance || options == Null.instance) {
            return WebAssemblyCompileOptions.EMPTY;
        }
        if (!isObjectNode.executeBoolean(options)) {
            throw Errors.createTypeError("WebAssembly compile options must be an object", this);
        }

        SimpleArrayList<String> builtins = convertBuiltins(getBuiltinsNode.getValue(options), growProfile);
        Object importedStringConstantsValue = getImportedStringConstantsNode.getValue(options);
        String importedStringConstants = importedStringConstantsValue == Undefined.instance || importedStringConstantsValue == Null.instance
                        ? null
                        : toUSVString(importedStringConstantsValue);

        return createCompileOptions(builtins, importedStringConstants);
    }

    @TruffleBoundary
    private static WebAssemblyCompileOptions createCompileOptions(SimpleArrayList<String> builtins, String importedStringConstants) {
        EconomicSet<String> uniqueBuiltins = EconomicSet.create();
        String duplicateBuiltin = null;
        for (int i = 0; i < builtins.size(); i++) {
            String name = builtins.get(i);
            if (!uniqueBuiltins.add(name) && duplicateBuiltin == null) {
                duplicateBuiltin = name;
            }
        }
        List<String> builtinSets = new ArrayList<>(KNOWN_BUILTIN_SETS.size());
        for (String builtinSet : KNOWN_BUILTIN_SETS) {
            if (uniqueBuiltins.contains(builtinSet)) {
                builtinSets.add(builtinSet);
            }
        }
        return new WebAssemblyCompileOptions(builtinSets, importedStringConstants, duplicateBuiltin);
    }

    private SimpleArrayList<String> convertBuiltins(Object builtinsValue, InlinedBranchProfile growProfile) {
        SimpleArrayList<String> builtins = new SimpleArrayList<>();
        if (builtinsValue == Undefined.instance) {
            return builtins;
        }

        if (!isObjectNode.executeBoolean(builtinsValue)) {
            throw Errors.createTypeError("WebAssembly compile options builtins must be an object", this);
        }
        IteratorRecord iterator = getIteratorNode.execute(this, builtinsValue);
        while (true) {
            Object next = iteratorStepNode.execute(iterator);
            if (next == Boolean.FALSE) {
                return builtins;
            }
            Object nextValue = iteratorValueNode.execute(next);
            try {
                builtins.add(toUSVString(nextValue), this, growProfile);
            } catch (AbstractTruffleException ex) {
                // Intentionally follow https://github.com/whatwg/webidl/pull/1662: close on
                // element-conversion failure, although the current WebIDL specification does not.
                iteratorCloseNode.executeAbrupt(iterator);
                throw ex;
            }
        }
    }

    private String toUSVString(Object value) {
        TruffleString string = toStringNode.executeString(value);
        TruffleString validString = toValidStringNode.execute(string, TruffleString.Encoding.UTF_16);
        return toJavaStringNode.execute(validString);
    }

    public record WebAssemblyCompileOptions(List<String> builtinSets, String importedStringConstants, String duplicateBuiltin) {
        private static final WebAssemblyCompileOptions EMPTY = new WebAssemblyCompileOptions(List.of(), null, null);

        public WebAssemblyCompileOptions {
            builtinSets = List.copyOf(builtinSets);
        }

        public void checkForDuplicateBuiltins(Node originatingNode, BranchProfile errorBranch) {
            if (duplicateBuiltin != null) {
                errorBranch.enter();
                throw createDuplicateBuiltinError(originatingNode);
            }
        }

        @TruffleBoundary
        private JSException createDuplicateBuiltinError(Node originatingNode) {
            return Errors.createWasmCompileError("Duplicate WebAssembly builtin: " + duplicateBuiltin, originatingNode);
        }
    }
}
