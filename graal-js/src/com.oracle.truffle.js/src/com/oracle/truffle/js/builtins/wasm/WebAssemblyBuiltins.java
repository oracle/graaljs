/*
 * Copyright (c) 2020, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.builtins.wasm;

import org.graalvm.polyglot.io.ByteSequence;

import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.exception.AbstractTruffleException;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.interop.ExceptionType;
import com.oracle.truffle.api.interop.InteropException;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.profiles.BranchProfile;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.js.builtins.JSBuiltinsContainer;
import com.oracle.truffle.js.builtins.wasm.WebAssemblyBuiltinsFactory.WebAssemblyCompileNodeGen;
import com.oracle.truffle.js.builtins.wasm.WebAssemblyBuiltinsFactory.WebAssemblyInstantiateNodeGen;
import com.oracle.truffle.js.builtins.wasm.WebAssemblyBuiltinsFactory.WebAssemblyJSTagNodeGen;
import com.oracle.truffle.js.builtins.wasm.WebAssemblyBuiltinsFactory.WebAssemblyValidateNodeGen;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.access.IsObjectNode;
import com.oracle.truffle.js.nodes.control.TryCatchNode;
import com.oracle.truffle.js.nodes.function.JSBuiltin;
import com.oracle.truffle.js.nodes.function.JSBuiltinNode;
import com.oracle.truffle.js.nodes.function.JSFunctionCallNode;
import com.oracle.truffle.js.nodes.promise.NewPromiseCapabilityNode;
import com.oracle.truffle.js.nodes.promise.PerformPromiseThenNode;
import com.oracle.truffle.js.nodes.wasm.ExportByteSourceNode;
import com.oracle.truffle.js.nodes.wasm.WebAssemblyCompileOptionsNode;
import com.oracle.truffle.js.nodes.wasm.WebAssemblyCompileOptionsNode.WebAssemblyCompileOptions;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.GraalJSException;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.JavaScriptRootNode;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.BuiltinEnum;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.builtins.JSOrdinary;
import com.oracle.truffle.js.runtime.builtins.JSPromise;
import com.oracle.truffle.js.runtime.builtins.JSPromiseObject;
import com.oracle.truffle.js.runtime.builtins.wasm.JSWebAssembly;
import com.oracle.truffle.js.runtime.builtins.wasm.JSWebAssemblyInstance;
import com.oracle.truffle.js.runtime.builtins.wasm.JSWebAssemblyInstanceObject;
import com.oracle.truffle.js.runtime.builtins.wasm.JSWebAssemblyModule;
import com.oracle.truffle.js.runtime.builtins.wasm.JSWebAssemblyModuleObject;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.PromiseCapabilityRecord;
import com.oracle.truffle.js.runtime.objects.Undefined;

/**
 * WebAssembly built-ins.
 */
public class WebAssemblyBuiltins extends JSBuiltinsContainer.SwitchEnum<WebAssemblyBuiltins.WebAssembly> {

    public static final JSBuiltinsContainer BUILTINS = new WebAssemblyBuiltins();

    protected WebAssemblyBuiltins() {
        super(JSWebAssembly.CLASS_NAME, WebAssembly.class);
    }

    public enum WebAssembly implements BuiltinEnum<WebAssembly> {
        compile(1),
        instantiate(1),
        validate(1),
        JSTag(0);

        private final int length;

        WebAssembly(int length) {
            this.length = length;
        }

        @Override
        public int getLength() {
            return length;
        }

        @Override
        public boolean isEnumerable() {
            return true;
        }

        @Override
        public boolean isGetter() {
            return this == JSTag;
        }
    }

    @Override
    protected Object createNode(JSContext context, JSBuiltin builtin, boolean construct, boolean newTarget, WebAssembly builtinEnum) {
        switch (builtinEnum) {
            case compile:
                return WebAssemblyCompileNodeGen.create(context, builtin, args().fixedArgs(2).createArgumentNodes(context));
            case instantiate:
                return WebAssemblyInstantiateNodeGen.create(context, builtin, args().fixedArgs(3).createArgumentNodes(context));
            case validate:
                return WebAssemblyValidateNodeGen.create(context, builtin, args().fixedArgs(2).createArgumentNodes(context));
            case JSTag:
                return WebAssemblyJSTagNodeGen.create(context, builtin, args().createArgumentNodes(context));
        }
        return null;
    }

    private static final String BUILTIN_SETS_OPTION = "wasm.BuiltinSets";
    private static final String IMPORTED_STRING_CONSTANTS_OPTION = "wasm.ImportedStringConstants";

    @TruffleBoundary
    public static Source buildSource(ByteSequence byteSource, WebAssemblyCompileOptions compileOptions) {
        String moduleName = "js:module-" + Integer.toHexString(byteSource.hashCode());
        Source.LiteralBuilder builder = Source.newBuilder(JavaScriptLanguage.WASM_LANGUAGE_ID, byteSource, moduleName).mimeType(JavaScriptLanguage.WASM_MIME_TYPE);
        if (!compileOptions.builtinSets().isEmpty()) {
            builder.option(BUILTIN_SETS_OPTION, String.join(",", compileOptions.builtinSets()));
        }
        if (compileOptions.importedStringConstants() != null) {
            builder.option(IMPORTED_STRING_CONSTANTS_OPTION, compileOptions.importedStringConstants());
        }
        return builder.build();
    }

    // Helper node for built-ins that produce promise whose resolution can be obtained
    // synchronously.
    protected abstract static class PromisifiedBuiltinNode extends JSBuiltinNode {

        @Child NewPromiseCapabilityNode newPromiseCapability;
        @Child JSFunctionCallNode promiseResolutionCallNode;
        @Child TryCatchNode.GetErrorObjectNode getErrorObjectNode;
        protected final BranchProfile errorBranch = BranchProfile.create();

        public PromisifiedBuiltinNode(JSContext context, JSBuiltin builtin) {
            super(context, builtin);
            this.newPromiseCapability = NewPromiseCapabilityNode.create(context);
            this.promiseResolutionCallNode = JSFunctionCallNode.createCall();
        }

        protected abstract Object process(Object[] args);

        protected JSPromiseObject promisify(Object[] args) {
            PromiseCapabilityRecord promiseCapability = newPromiseCapability.executeDefault();
            try {
                Object resolution = process(args);
                promiseResolutionCallNode.executeCall(JSArguments.createOneArg(Undefined.instance, promiseCapability.getResolve(), resolution));
            } catch (AbstractTruffleException ex) {
                errorBranch.enter();
                try {
                    InteropLibrary interop = InteropLibrary.getUncached(ex);
                    ExceptionType type = interop.getExceptionType(ex);
                    AbstractTruffleException exception = ex;
                    if (type == ExceptionType.PARSE_ERROR) {
                        exception = Errors.createWasmCompileError(ex, this);
                    }
                    if (getErrorObjectNode == null) {
                        CompilerDirectives.transferToInterpreterAndInvalidate();
                        getErrorObjectNode = insert(TryCatchNode.GetErrorObjectNode.create());
                    }
                    Object error = getErrorObjectNode.execute(exception);
                    promiseResolutionCallNode.executeCall(JSArguments.createOneArg(Undefined.instance, promiseCapability.getReject(), error));
                } catch (UnsupportedMessageException umex) {
                    throw Errors.shouldNotReachHere(umex);
                }
            }
            return (JSPromiseObject) promiseCapability.getPromise();
        }

    }

    public abstract static class WebAssemblyCompileNode extends PromisifiedBuiltinNode {

        @Child ExportByteSourceNode exportByteSourceNode;
        @Child WebAssemblyCompileOptionsNode compileOptionsNode;

        public WebAssemblyCompileNode(JSContext context, JSBuiltin builtin) {
            super(context, builtin);
            this.exportByteSourceNode = ExportByteSourceNode.create(context, "WebAssembly.compile(): Argument 0 must be a buffer source", "WebAssembly.compile(): BufferSource argument is empty");
            this.compileOptionsNode = WebAssemblyCompileOptionsNode.create(context);
        }

        @Specialization
        protected Object compile(Object byteSource, Object options) {
            return promisify(new Object[]{byteSource, options});
        }

        @Override
        protected Object process(Object[] args) {
            exportByteSourceNode.validate(args[0]);
            WebAssemblyCompileOptions compileOptions = compileOptionsNode.execute(args[1]);
            ByteSequence byteSource = exportByteSourceNode.execute(args[0]);
            compileOptions.checkForDuplicateBuiltins(this, errorBranch);
            JSRealm realm = getRealm();
            Source wasmSource = buildSource(byteSource, compileOptions);
            Object wasmModule = JSWebAssemblyModule.moduleDecode(realm, wasmSource);
            return JSWebAssemblyModule.create(getContext(), realm, wasmModule, wasmSource);
        }

    }

    public abstract static class WebAssemblyInstantiateNode extends PromisifiedBuiltinNode {

        @Child ExportByteSourceNode exportByteSourceNode;
        @Child IsObjectNode isObjectNode;
        @Child PerformPromiseThenNode performPromiseThenNode;
        @Child WebAssemblyCompileOptionsNode compileOptionsNode;
        @Child InteropLibrary instantiateModuleLib;

        public WebAssemblyInstantiateNode(JSContext context, JSBuiltin builtin) {
            super(context, builtin);
            this.exportByteSourceNode = ExportByteSourceNode.create(context, "WebAssembly.instantiate(): Argument 0 must be a buffer source or a WebAssembly.Module object",
                            "WebAssembly.instantiate(): BufferSource argument is empty");
            this.isObjectNode = IsObjectNode.create();
            this.performPromiseThenNode = PerformPromiseThenNode.create();
            this.compileOptionsNode = WebAssemblyCompileOptionsNode.create(context);
            this.instantiateModuleLib = InteropLibrary.getFactory().createDispatched(JSConfig.InteropLibraryLimit);
        }

        @Specialization
        protected Object instantiate(Object byteSourceOrModule, Object importObject, Object options) {
            JSPromiseObject promise = promisify(new Object[]{byteSourceOrModule, importObject, options});

            if (byteSourceOrModule instanceof JSWebAssemblyModuleObject) {
                return promise;
            }

            assert !JSPromise.isPending(promise);
            if (JSPromise.isRejected(promise)) {
                return promise;
            }

            JSContext context = getContext();
            JSRealm realm = getRealm();
            PromiseCapabilityRecord promiseCapability = newPromiseCapability.execute(realm.getPromiseConstructor());
            JSFunctionData functionData = context.getOrCreateBuiltinFunctionData(JSContext.BuiltinFunctionKey.WebAssemblySourceInstantiation, (c) -> createSourceInstantiationImpl(c));
            performPromiseThenNode.execute(promise, JSFunction.create(realm, functionData), Undefined.instance, promiseCapability);
            return promiseCapability.getPromise();
        }

        @Override
        protected Object process(Object[] args) {
            Object byteSourceOrModule = args[0];
            Object importObject = args[1];
            Object options = args[2];

            JSRealm realm = getRealm();
            if (byteSourceOrModule instanceof JSWebAssemblyModuleObject) {
                if (importObject != Undefined.instance && !isObjectNode.executeBoolean(importObject)) {
                    throw Errors.createTypeError("WebAssembly.instantiate(): Argument 1 must be an object", this);
                }
                Object wasmModule = ((JSWebAssemblyModuleObject) byteSourceOrModule).getWASMModule();
                return instantiateModule(getContext(), realm, wasmModule, importObject, instantiateModuleLib);
            }

            exportByteSourceNode.validate(byteSourceOrModule);
            if (importObject != Undefined.instance && !isObjectNode.executeBoolean(importObject)) {
                throw Errors.createTypeError("WebAssembly.instantiate(): Argument 1 must be an object", this);
            }
            WebAssemblyCompileOptions compileOptions = compileOptionsNode.execute(options);
            ByteSequence wasmByteSource = exportByteSourceNode.execute(byteSourceOrModule);
            compileOptions.checkForDuplicateBuiltins(this, errorBranch);
            try {
                try {
                    Source wasmSource = buildSource(wasmByteSource, compileOptions);
                    Object wasmModule = JSWebAssemblyModule.moduleDecode(realm, wasmSource);
                    return new InstantiatedSourceInfo(wasmModule, importObject, wasmSource);
                } catch (AbstractTruffleException ex) {
                    errorBranch.enter();
                    ExceptionType type = InteropLibrary.getUncached(ex).getExceptionType(ex);
                    if (type == ExceptionType.PARSE_ERROR) {
                        throw Errors.createWasmCompileError(ex, this);
                    } else {
                        throw ex;
                    }
                }
            } catch (InteropException ex) {
                throw Errors.shouldNotReachHere(ex);
            }
        }

        public static JSWebAssemblyInstanceObject instantiateModule(JSContext context, JSRealm realm, Object wasmModule, Object importObject, InteropLibrary instantiateModuleLib) {
            Object wasmImportObject = JSWebAssemblyInstance.transformImportObject(context, realm, wasmModule, importObject);
            Object instantiate = realm.getWASMModuleInstantiate();
            Object wasmInstance;
            try {
                wasmInstance = instantiateModuleLib.execute(instantiate, wasmModule, wasmImportObject);
            } catch (GraalJSException jsex) {
                throw jsex;
            } catch (AbstractTruffleException ex) {
                throw Errors.createWasmLinkError(ex, null);
            } catch (InteropException ex) {
                throw Errors.shouldNotReachHere(ex);
            }

            return JSWebAssemblyInstance.create(context, realm, wasmInstance, wasmModule);
        }

        private static JSFunctionData createSourceInstantiationImpl(JSContext context) {
            CallTarget callTarget = new JavaScriptRootNode(context.getLanguage(), null, null) {
                @Child private InteropLibrary instantiateModuleLib = InteropLibrary.getFactory().createDispatched(JSConfig.InteropLibraryLimit);

                @Override
                public Object execute(VirtualFrame frame) {
                    InstantiatedSourceInfo info = (InstantiatedSourceInfo) JSArguments.getUserArgument(frame.getArguments(), 0);
                    Object jsInstance = instantiateModule(context, getRealm(), info.wasmModule(), info.importObject(), instantiateModuleLib);
                    return toJSInstantiatedSource(info.wasmModule(), jsInstance, info.wasmSource());
                }

                Object toJSInstantiatedSource(Object wasmModule, Object jsInstance, Source wasmSource) {
                    JSRealm realm = getRealm();
                    JSObject instantiatedSource = JSOrdinary.create(context, realm);
                    JSObject.set(instantiatedSource, Strings.MODULE, JSWebAssemblyModule.create(context, realm, wasmModule, wasmSource));
                    JSObject.set(instantiatedSource, Strings.INSTANCE, jsInstance);
                    return instantiatedSource;
                }
            }.getCallTarget();
            return JSFunctionData.createCallOnly(context, callTarget, 1, Strings.EMPTY_STRING);
        }
    }

    public abstract static class WebAssemblyValidateNode extends JSBuiltinNode {

        @Child ExportByteSourceNode exportByteSourceNode;
        @Child WebAssemblyCompileOptionsNode compileOptionsNode;

        public WebAssemblyValidateNode(JSContext context, JSBuiltin builtin) {
            super(context, builtin);
            this.exportByteSourceNode = ExportByteSourceNode.create(context, "WebAssembly.validate(): Argument 0 must be a buffer source", null);
            this.compileOptionsNode = WebAssemblyCompileOptionsNode.create(context);
        }

        @TruffleBoundary
        private static boolean validateImpl(JSRealm realm, ByteSequence byteSource, WebAssemblyCompileOptions compileOptions) {
            if (compileOptions.duplicateBuiltin() != null) {
                return false;
            }
            try {
                realm.getEnv().parsePublic(buildSource(byteSource, compileOptions));
                return true;
            } catch (AbstractTruffleException ex) {
                return false;
            }
        }

        @Specialization
        protected Object validate(Object byteSource, Object options) {
            exportByteSourceNode.validate(byteSource);
            WebAssemblyCompileOptions compileOptions = compileOptionsNode.execute(options);
            ByteSequence bytes = exportByteSourceNode.execute(byteSource);
            return validateImpl(getRealm(), bytes, compileOptions);
        }

    }

    // Helper TruffleObject used to pass information through promise chain
    // during instantiation of a source.
    record InstantiatedSourceInfo(Object wasmModule, Object importObject, Source wasmSource) implements TruffleObject {
    }

    public abstract static class WebAssemblyJSTagNode extends JSBuiltinNode {
        protected WebAssemblyJSTagNode(JSContext context, JSBuiltin builtin) {
            super(context, builtin);
        }

        @Specialization
        protected Object getJSTag() {
            return getRealm().getJSTagObj();
        }
    }
}
