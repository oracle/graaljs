/*
 * Copyright (c) 2024, 2026, Oracle and/or its affiliates. All rights reserved.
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

package com.oracle.truffle.js.nodes.bytecode;

import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Set;

import com.oracle.js.parser.ir.Module.ImportPhase;
import com.oracle.js.parser.ir.Module.ModuleRequest;
import com.oracle.truffle.api.CallTarget;
import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.HostCompilerDirectives.InliningCutoff;
import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.TruffleStackTrace;
import com.oracle.truffle.api.bytecode.BytecodeLocation;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.BytecodeRootNode;
import com.oracle.truffle.api.bytecode.ConstantOperand;
import com.oracle.truffle.api.bytecode.ContinuationRootNode;
import com.oracle.truffle.api.bytecode.ForceQuickening;
import com.oracle.truffle.api.bytecode.GenerateBytecode;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.bytecode.Instruction.Argument;
import com.oracle.truffle.api.bytecode.LocalAccessor;
import com.oracle.truffle.api.bytecode.LocalRangeAccessor;
import com.oracle.truffle.api.bytecode.Operation;
import com.oracle.truffle.api.bytecode.OperationProxy;
import com.oracle.truffle.api.bytecode.Return;
import com.oracle.truffle.api.bytecode.ShortCircuitOperation;
import com.oracle.truffle.api.bytecode.ShortCircuitOperation.Operator;
import com.oracle.truffle.api.bytecode.Variadic;
import com.oracle.truffle.api.bytecode.Yield;
import com.oracle.truffle.api.debug.DebuggerTags;
import com.oracle.truffle.api.dsl.Bind;
import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Cached.Shared;
import com.oracle.truffle.api.dsl.Fallback;
import com.oracle.truffle.api.dsl.Idempotent;
import com.oracle.truffle.api.dsl.ImportStatic;
import com.oracle.truffle.api.dsl.NeverDefault;
import com.oracle.truffle.api.dsl.NonIdempotent;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.exception.AbstractTruffleException;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.interop.HeapIsolationException;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.CachedLibrary;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.nodes.IndirectCallNode;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.UnexpectedResultException;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.api.profiles.InlinedConditionProfile;
import com.oracle.truffle.api.profiles.InlinedExactClassProfile;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.decorators.ApplyDecoratorsToClassDefinitionNode;
import com.oracle.truffle.js.decorators.ApplyDecoratorsToElementDefinition;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.JSGuards;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.access.ArrayLiteralNode;
import com.oracle.truffle.js.nodes.access.ArrayLiteralNode.ArrayContentType;
import com.oracle.truffle.js.nodes.access.CopyDataPropertiesNode;
import com.oracle.truffle.js.nodes.access.CreateIterResultObjectNode;
import com.oracle.truffle.js.nodes.access.CreateObjectNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalNode;
import com.oracle.truffle.js.nodes.access.EnumerateNode;
import com.oracle.truffle.js.nodes.access.ErrorStackTraceLimitNode;
import com.oracle.truffle.js.nodes.access.GetAsyncIteratorNode;
import com.oracle.truffle.js.nodes.access.GetIteratorNode;
import com.oracle.truffle.js.nodes.access.GetMethodNode;
import com.oracle.truffle.js.nodes.access.GetPrototypeNode;
import com.oracle.truffle.js.nodes.access.GetTemplateObjectNode;
import com.oracle.truffle.js.nodes.access.GlobalConstantNode;
import com.oracle.truffle.js.nodes.access.GlobalDeclarationInstantiationNode;
import com.oracle.truffle.js.nodes.access.GlobalScopeLookupNode;
import com.oracle.truffle.js.nodes.access.HasPropertyCacheNode;
import com.oracle.truffle.js.nodes.access.InitializeInstanceElementsNode;
import com.oracle.truffle.js.nodes.access.IsObjectNode;
import com.oracle.truffle.js.nodes.access.IteratorCloseNode;
import com.oracle.truffle.js.nodes.access.IteratorCompleteNode;
import com.oracle.truffle.js.nodes.access.IteratorNextNode;
import com.oracle.truffle.js.nodes.access.IteratorToArrayNode;
import com.oracle.truffle.js.nodes.access.IteratorValueNode;
import com.oracle.truffle.js.nodes.access.ObjectLiteralNode;
import com.oracle.truffle.js.nodes.access.PrivateBrandCheckNode;
import com.oracle.truffle.js.nodes.access.PrivateFieldGetNode;
import com.oracle.truffle.js.nodes.access.PrivateFieldSetNode;
import com.oracle.truffle.js.nodes.access.PropertyGetNode;
import com.oracle.truffle.js.nodes.access.PropertySetNode;
import com.oracle.truffle.js.nodes.access.ReadElementNode;
import com.oracle.truffle.js.nodes.access.RegExpLiteralNode;
import com.oracle.truffle.js.nodes.access.RequireObjectCoercibleNode;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.access.WithTargetNode;
import com.oracle.truffle.js.nodes.access.WriteElementNode;
import com.oracle.truffle.js.nodes.arguments.ArgumentsObjectNode;
import com.oracle.truffle.js.nodes.binary.InNode;
import com.oracle.truffle.js.nodes.binary.InstanceofNode;
import com.oracle.truffle.js.nodes.binary.JSAddNormalNode;
import com.oracle.truffle.js.nodes.binary.JSAddSubNumericUnitNode;
import com.oracle.truffle.js.nodes.binary.JSAddTruncNode;
import com.oracle.truffle.js.nodes.binary.JSBitwiseAndNode;
import com.oracle.truffle.js.nodes.binary.JSBitwiseOrNode;
import com.oracle.truffle.js.nodes.binary.JSBitwiseXorNode;
import com.oracle.truffle.js.nodes.binary.JSDivideNode;
import com.oracle.truffle.js.nodes.binary.JSEqualNode;
import com.oracle.truffle.js.nodes.binary.JSExponentiateNode;
import com.oracle.truffle.js.nodes.binary.JSGreaterOrEqualNode;
import com.oracle.truffle.js.nodes.binary.JSGreaterThanNode;
import com.oracle.truffle.js.nodes.binary.JSLeftShiftNode;
import com.oracle.truffle.js.nodes.binary.JSLessOrEqualNode;
import com.oracle.truffle.js.nodes.binary.JSLessThanNode;
import com.oracle.truffle.js.nodes.binary.JSModuloNode;
import com.oracle.truffle.js.nodes.binary.JSMultiplyNode;
import com.oracle.truffle.js.nodes.binary.JSRightShiftNode;
import com.oracle.truffle.js.nodes.binary.JSStrictEqualNode;
import com.oracle.truffle.js.nodes.binary.JSSubtractNormalNode;
import com.oracle.truffle.js.nodes.binary.JSSubtractTruncNode;
import com.oracle.truffle.js.nodes.binary.JSTypeofIdenticalNode;
import com.oracle.truffle.js.nodes.binary.JSUnsignedRightShiftConstantNode;
import com.oracle.truffle.js.nodes.binary.JSUnsignedRightShiftNode;
import com.oracle.truffle.js.nodes.cast.JSPrepareThisNode;
import com.oracle.truffle.js.nodes.cast.JSToBooleanNode;
import com.oracle.truffle.js.nodes.cast.JSToInt32Node;
import com.oracle.truffle.js.nodes.cast.JSToNumberNode;
import com.oracle.truffle.js.nodes.cast.JSToNumericNode;
import com.oracle.truffle.js.nodes.cast.JSToObjectArrayNode;
import com.oracle.truffle.js.nodes.cast.JSToObjectNode;
import com.oracle.truffle.js.nodes.cast.JSToPropertyKeyNode;
import com.oracle.truffle.js.nodes.cast.JSToStringNode;
import com.oracle.truffle.js.nodes.cast.JSToUInt32Node;
import com.oracle.truffle.js.nodes.cast.ToArrayIndexNode;
import com.oracle.truffle.js.nodes.cast.WithStatementToObjectNode;
import com.oracle.truffle.js.nodes.control.AddDisposableResourceNode;
import com.oracle.truffle.js.nodes.control.AsyncDisposeResourcesNode;
import com.oracle.truffle.js.nodes.control.AsyncGeneratorRejectNode;
import com.oracle.truffle.js.nodes.control.AsyncGeneratorResolveNode;
import com.oracle.truffle.js.nodes.control.AsyncGeneratorResumeNextNode;
import com.oracle.truffle.js.nodes.control.AwaitNode;
import com.oracle.truffle.js.nodes.control.DeletePropertyNode;
import com.oracle.truffle.js.nodes.control.DisposeResourcesNode;
import com.oracle.truffle.js.nodes.function.ClassElementDefinitionRecord;
import com.oracle.truffle.js.nodes.function.DefineMethodNode;
import com.oracle.truffle.js.nodes.function.EvalNode;
import com.oracle.truffle.js.nodes.function.FunctionRootNode;
import com.oracle.truffle.js.nodes.function.JSFunctionCallNode;
import com.oracle.truffle.js.nodes.function.JSNewNode;
import com.oracle.truffle.js.nodes.function.SetFunctionNameNode;
import com.oracle.truffle.js.nodes.function.SpecializedNewObjectNode;
import com.oracle.truffle.js.nodes.module.ImportMetaNode;
import com.oracle.truffle.js.nodes.module.ReadImportBindingNode;
import com.oracle.truffle.js.nodes.module.ResolveNamedImportNode;
import com.oracle.truffle.js.nodes.module.ResolveSourceImportNode;
import com.oracle.truffle.js.nodes.module.ResolveStarImportNode;
import com.oracle.truffle.js.nodes.promise.AsyncRootNode;
import com.oracle.truffle.js.nodes.promise.ImportCallNode;
import com.oracle.truffle.js.nodes.promise.NewPromiseCapabilityNode;
import com.oracle.truffle.js.nodes.unary.IsConstructorNode;
import com.oracle.truffle.js.nodes.unary.IsIdenticalUndefinedNode;
import com.oracle.truffle.js.nodes.unary.IsNullNode;
import com.oracle.truffle.js.nodes.unary.JSComplementNode;
import com.oracle.truffle.js.nodes.unary.JSIsNullOrUndefinedNode;
import com.oracle.truffle.js.nodes.unary.JSNotNode;
import com.oracle.truffle.js.nodes.unary.JSOverloadedUnaryNode;
import com.oracle.truffle.js.nodes.unary.JSUnaryMinusNode;
import com.oracle.truffle.js.nodes.unary.JSUnaryPlusNode;
import com.oracle.truffle.js.nodes.unary.TypeOfNode;
import com.oracle.truffle.js.runtime.BigInt;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.Evaluator;
import com.oracle.truffle.js.runtime.GraalJSException;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.runtime.JSException;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.JSRuntime;
import com.oracle.truffle.js.runtime.JavaScriptRootNode;
import com.oracle.truffle.js.runtime.SafeInteger;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.SuppressFBWarnings;
import com.oracle.truffle.js.runtime.UserScriptException;
import com.oracle.truffle.js.runtime.array.ScriptArray;
import com.oracle.truffle.js.runtime.array.dyn.ConstantObjectArray;
import com.oracle.truffle.js.runtime.builtins.JSAdapterObject;
import com.oracle.truffle.js.runtime.builtins.JSArgumentsArray;
import com.oracle.truffle.js.runtime.builtins.JSArgumentsObject;
import com.oracle.truffle.js.runtime.builtins.JSArray;
import com.oracle.truffle.js.runtime.builtins.JSArrayObject;
import com.oracle.truffle.js.runtime.builtins.JSAsyncGenerator;
import com.oracle.truffle.js.runtime.builtins.JSAsyncGeneratorObject;
import com.oracle.truffle.js.runtime.builtins.JSError;
import com.oracle.truffle.js.runtime.builtins.JSErrorObject;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.builtins.JSFunctionObject;
import com.oracle.truffle.js.runtime.builtins.JSGenerator;
import com.oracle.truffle.js.runtime.builtins.JSGeneratorObject;
import com.oracle.truffle.js.runtime.builtins.JSOverloadedOperatorsObject;
import com.oracle.truffle.js.runtime.interop.JSBytecodeScopeExports;
import com.oracle.truffle.js.runtime.objects.Accessor;
import com.oracle.truffle.js.runtime.objects.Completion;
import com.oracle.truffle.js.runtime.objects.Dead;
import com.oracle.truffle.js.runtime.objects.IteratorRecord;
import com.oracle.truffle.js.runtime.objects.JSAttributes;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.JSModuleRecord;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.Null;
import com.oracle.truffle.js.runtime.objects.Nullish;
import com.oracle.truffle.js.runtime.objects.PromiseCapabilityRecord;
import com.oracle.truffle.js.runtime.objects.PropertyDescriptor;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.DisposeCapability;
import com.oracle.truffle.js.runtime.util.SimpleArrayList;

@ImportStatic(JSBytecodeRootNode.class)
@GenerateBytecode(//
                languageClass = JavaScriptLanguage.class, //
                tagTreeNodeLibrary = JSBytecodeScopeExports.class, //
                enableBlockScoping = true, //
                enableYield = true, //
                enableTagInstrumentation = true, //
                enableRootBodyTagging = false, //
                enableQuickening = true, //
                enableSerialization = true, //
                boxingEliminationTypes = {int.class, double.class}, //
                enableUncachedInterpreter = false, //
                enableTailCallHandlers = true, //
                captureFramesForTrace = true, //
                defaultLocalValue = "UNDEFINED")
@OperationProxy(value = JSAddNormalNode.class, name = "Add")
@OperationProxy(value = JSAddTruncNode.class, name = "AddTrunc")
@OperationProxy(value = JSSubtractNormalNode.class, name = "Subtract")
@OperationProxy(value = JSSubtractTruncNode.class, name = "SubtractTrunc")
@OperationProxy(value = JSMultiplyNode.class, name = "Multiply")
@OperationProxy(value = JSDivideNode.class, name = "Divide")
@OperationProxy(value = JSModuloNode.class, name = "Modulo")
@OperationProxy(value = JSLeftShiftNode.class, name = "LeftShift")
@OperationProxy(value = JSRightShiftNode.class, name = "RightShift")
@OperationProxy(value = JSUnsignedRightShiftNode.class, name = "UnsignedRightShift")
@OperationProxy(value = JSBitwiseAndNode.class, name = "BitwiseAnd")
@OperationProxy(value = JSBitwiseOrNode.class, name = "BitwiseOr")
@OperationProxy(value = JSBitwiseXorNode.class, name = "BitwiseXor")
@OperationProxy(value = JSExponentiateNode.class, name = "Exp")
@OperationProxy(value = JSUnaryPlusNode.class, name = "UnaryPlus")
@OperationProxy(value = JSUnaryMinusNode.class, name = "UnaryMinus")
@OperationProxy(value = JSNotNode.class, name = "Not")
@OperationProxy(value = JSComplementNode.class, name = "Complement")
@OperationProxy(value = JSToInt32Node.class, name = "ToInt32")
@OperationProxy(value = JSToPropertyKeyNode.class, name = "ToPropertyKey")
@OperationProxy(value = InstanceofNode.class, name = "Instanceof")
@OperationProxy(value = InNode.class, name = "In")
@OperationProxy(value = TypeOfNode.class, name = "Typeof")
@OperationProxy(value = JSLessThanNode.class, name = "LessThan")
@OperationProxy(value = JSLessOrEqualNode.class, name = "LessOrEqual")
@OperationProxy(value = JSGreaterThanNode.class, name = "GreaterThan")
@OperationProxy(value = JSGreaterOrEqualNode.class, name = "GreaterOrEqual")
@OperationProxy(value = JSEqualNode.class, name = "Equal")
@OperationProxy(value = JSStrictEqualNode.class, name = "StrictEqual")
@OperationProxy(value = JSToBooleanNode.class, name = "ToBoolean")
@OperationProxy(value = JSPrepareThisNode.class, name = "PrepareThis")
@OperationProxy(value = JSToNumberNode.class, name = "ToNumber")
@OperationProxy(value = JSToObjectNode.class, name = "ToObject")
@OperationProxy(ImportMetaNode.class)
@OperationProxy(ReadImportBindingNode.class)
@OperationProxy(IsConstructorNode.class)
@OperationProxy(value = JSIsNullOrUndefinedNode.class, name = "IsNullish")
@OperationProxy(value = IsIdenticalUndefinedNode.class, name = "IsUndefined")
@OperationProxy(value = IsNullNode.class, name = "IsNull")
@OperationProxy(value = WithStatementToObjectNode.class)
@ShortCircuitOperation(name = "BoolAnd", booleanConverter = JSToBooleanNode.class, operator = Operator.AND_RETURN_VALUE)
@ShortCircuitOperation(name = "BoolOr", booleanConverter = JSToBooleanNode.class, operator = Operator.OR_RETURN_VALUE)
@ShortCircuitOperation(name = "NullishCoalescing", booleanConverter = JSIsNullOrUndefinedNode.class, operator = Operator.AND_RETURN_VALUE)
@ShortCircuitOperation(name = "NotUndefinedOr", booleanConverter = IsIdenticalUndefinedNode.class, operator = Operator.AND_RETURN_VALUE)
@ShortCircuitOperation(name = "PrimitiveBoolOr", operator = Operator.OR_RETURN_VALUE)
@SuppressWarnings("unused")
public abstract class JSBytecodeRootNode extends JavaScriptRootNode implements BytecodeRootNode, JSFunctionData.CallTargetInitializer {

    public static final Nullish UNDEFINED = Undefined.instance;

    @CompilerDirectives.CompilationFinal JSFunctionData functionData;
    @CompilerDirectives.CompilationFinal TruffleString internalFunctionName;
    @CompilerDirectives.CompilationFinal ScriptOrModule activeScriptOrModule;

    protected JSBytecodeRootNode(JavaScriptLanguage lang, FrameDescriptor frameDescriptor) {
        super(lang, null, frameDescriptor);
    }

    @Idempotent
    public final JSContext getJSContext() {
        return getLanguage(JavaScriptLanguage.class).getJSContext();
    }

    @Override
    public String toString() {
        return "<function op " + getName() + ">";
    }

    public JSFunctionData getFunctionData() {
        return functionData;
    }

    public void setFunctionData(JSFunctionData functionData, TruffleString internalFunctionName, ScriptOrModule activeScriptOrModule) {
        this.functionData = functionData;
        this.internalFunctionName = internalFunctionName;
        this.activeScriptOrModule = activeScriptOrModule;
    }

    @Override
    protected void prepareForInstrumentation(Set<Class<?>> materializedTags) {
        if (!materializedTags.isEmpty()) {
            for (Instruction instruction : getBytecodeNode().getInstructions()) {
                for (Argument argument : instruction.getArguments()) {
                    if (argument.getKind() == Argument.Kind.CONSTANT) {
                        Object constant = argument.asConstant();
                        if (constant instanceof JSFunctionData nestedFunction && nestedFunction != functionData) {
                            nestedFunction.materialize();
                        }
                    }
                }
            }
        }
        super.prepareForInstrumentation(materializedTags);
    }

    public ScriptOrModule getActiveScriptOrModule() {
        return activeScriptOrModule;
    }

    @Override
    public Object interceptIncomingValue(Object value) {
        return JSRuntime.importValue(value);
    }

    @Override
    public Throwable interceptInternalException(Throwable throwable, VirtualFrame frame, BytecodeNode bytecodeNode, int bci) {
        if (throwable instanceof StackOverflowError soe) {
            return Errors.createRangeErrorStackOverflow(soe, null);
        }
        return throwable;
    }

    @Override
    @SuppressFBWarnings(value = "RV", justification = "TruffleStackTrace.fillIn is invoked for its side effect of materializing missing stack trace elements.")
    public AbstractTruffleException interceptTruffleException(AbstractTruffleException ex, VirtualFrame frame, BytecodeNode bytecodeNode, int bci) {
        if (ex instanceof GraalJSException jsException) {
            Node location = ex.getLocation();
            setSourceSectionIfAbsent(jsException, location, bytecodeNode, bci);
        }
        // UserScriptException delegates interop to the thrown value, which can be an arbitrary host
        // object and must not be mistaken for a host exception while materializing the stack trace.
        if (!(ex instanceof UserScriptException)) {
            TruffleStackTrace.fillIn(ex);
        }
        return ex;
    }

    @TruffleBoundary
    private void setSourceSectionIfAbsent(GraalJSException jsException, Node location, BytecodeNode bytecodeNode, int bci) {
        if (location == null || (location.getRootNode() == this && location.getSourceSection() == null)) {
            SourceSection sourceSection = bytecodeNode.getBytecodeLocation(bci).getSourceLocation();
            if (sourceSection != null) {
                jsException.setSourceLocationIfAbsent(sourceSection);
            }
        }
    }

    @TruffleBoundary
    public SourceSection getSourceSectionForLocation(BytecodeLocation location) {
        // An unstarted generator has no bytecode location; use the start of its root.
        return location != null ? location.getSourceLocation() : getSourceSection();
    }

    @TruffleBoundary
    public SourceSection getSourceSectionForLocation(int bci, BytecodeNode bytecodeNode) {
        BytecodeLocation location = null;
        if (bytecodeNode != null) {
            location = bytecodeNode.getBytecodeLocation(bci);
        }
        return getSourceSectionForLocation(location);
    }

    @NeverDefault
    protected static JSFunctionCallNode createCall() {
        return JSFunctionCallNode.createCall();
    }

    @NeverDefault
    protected static JSFunctionCallNode createNewTarget() {
        return JSFunctionCallNode.create(true, true);
    }

    @NeverDefault
    protected static JSFunctionCallNode createCallWithSource(JSBytecodeRootNode rootNode, int functionSourceIndex, int functionSourceLength) {
        return setCalleeSourceSection(createCall(), rootNode, functionSourceIndex, functionSourceLength);
    }

    @NeverDefault
    protected static JSFunctionCallNode createInvokeWithSource(JSBytecodeRootNode rootNode, Object propertyKey, int functionSourceIndex, int functionSourceLength) {
        assert propertyKey instanceof TruffleString || propertyKey == Undefined.instance;
        JSFunctionCallNode callNode = propertyKey instanceof TruffleString name
                        ? JSFunctionCallNode.createNamedCall(name)
                        : createCall();
        return setCalleeSourceSection(callNode, rootNode, functionSourceIndex, functionSourceLength);
    }

    @NeverDefault
    protected static JSFunctionCallNode createNewWithSource(JSBytecodeRootNode rootNode, int functionSourceIndex, int functionSourceLength) {
        return setCalleeSourceSection(JSFunctionCallNode.create(true, false), rootNode, functionSourceIndex, functionSourceLength);
    }

    @NeverDefault
    protected static JSFunctionCallNode createNewTargetWithSource(JSBytecodeRootNode rootNode, int functionSourceIndex, int functionSourceLength) {
        return setCalleeSourceSection(JSFunctionCallNode.create(true, true), rootNode, functionSourceIndex, functionSourceLength);
    }

    private static JSFunctionCallNode setCalleeSourceSection(JSFunctionCallNode callNode, JSBytecodeRootNode rootNode, int functionSourceIndex, int functionSourceLength) {
        Source rootSource = rootNode.getSource();
        if (functionSourceIndex >= 0 && rootSource != null) {
            // Workaround for childless BCI call nodes: use the callee section for diagnostics.
            callNode.setSourceSection(rootSource, functionSourceIndex, functionSourceLength);
        }
        return callNode;
    }

    private static Object doAddSubNumericUnit(Object value, Object operand, boolean isAddition, Node node,
                    InlinedConditionProfile isNumberProfile, InlinedConditionProfile isIntegerProfile,
                    InlinedConditionProfile isBigIntProfile, InlinedConditionProfile isBoundaryProfile,
                    JSOverloadedUnaryNode overloadedOperatorNode) {
        if (isNumberProfile.profile(node, operand instanceof Number)) {
            Number number = (Number) operand;
            if (isIntegerProfile.profile(node, number instanceof Integer)) {
                int intValue = (Integer) number;
                boolean isNotBoundary = isAddition ? intValue != Integer.MAX_VALUE : intValue != Integer.MIN_VALUE;
                if (isBoundaryProfile.profile(node, isNotBoundary)) {
                    return isAddition ? intValue + 1 : intValue - 1;
                } else {
                    return isAddition ? intValue + 1d : intValue - 1d;
                }
            } else {
                double doubleValue = JSRuntime.doubleValue(number);
                return isAddition ? doubleValue + 1 : doubleValue - 1;
            }
        } else if (isBigIntProfile.profile(node, operand instanceof BigInt)) {
            return isAddition ? ((BigInt) operand).add(BigInt.ONE) : ((BigInt) operand).subtract(BigInt.ONE);
        } else {
            assert JSRuntime.isObject(operand) && JSOverloadedOperatorsObject.hasOverloadedOperators(operand);
            return overloadedOperatorNode.execute(value);
        }
    }

    @Idempotent
    static boolean acceptsIntKind(FrameSlotKind kind) {
        return kind == FrameSlotKind.Illegal || kind == FrameSlotKind.Int;
    }

    @Idempotent
    static boolean acceptsLongKind(FrameSlotKind kind) {
        return kind == FrameSlotKind.Illegal || kind == FrameSlotKind.Int || kind == FrameSlotKind.Long;
    }

    @Idempotent
    static boolean acceptsDoubleKind(FrameSlotKind kind) {
        return kind == FrameSlotKind.Illegal || kind == FrameSlotKind.Int || kind == FrameSlotKind.Long || kind == FrameSlotKind.Double;
    }

    @Idempotent
    static boolean acceptsBooleanKind(FrameSlotKind kind) {
        return kind == FrameSlotKind.Illegal || kind == FrameSlotKind.Boolean;
    }

    @NonIdempotent
    static FrameSlotKind getScopeFrameSlotKind(FrameDescriptor descriptor, int slot) {
        return descriptor.getSlotKind(slot);
    }

    static void checkScopeFrameDescriptor(Frame frame, FrameDescriptor descriptor) {
        assert descriptor == frame.getFrameDescriptor();
        CompilerAsserts.partialEvaluationConstant(descriptor);
    }

    static void setScopeFrameSlotKind(Frame frame, FrameDescriptor descriptor, int slot, FrameSlotKind kind) {
        checkScopeFrameDescriptor(frame, descriptor);
        if (descriptor.getSlotKind(slot) != kind) {
            CompilerDirectives.transferToInterpreterAndInvalidate();
            descriptor.setSlotKind(slot, kind);
        }
    }

    private static Object toCopyDataPropertiesSource(Object source, JSToObjectNode toObjectNode) {
        if (JSRuntime.isNullOrUndefined(source)) {
            return null;
        }
        return JSDynamicObject.isJSDynamicObject(source) ? source : toObjectNode.execute(source);
    }

    @SuppressWarnings("unchecked")
    private static SimpleArrayList<Object> asObjectList(SimpleArrayList<?> list) {
        return (SimpleArrayList<Object>) list;
    }

    private static Object[] decoratorsOrNull(Object decorators) {
        return decorators instanceof Object[] values ? values : null;
    }

    private static MaterializedFrame copyContinuationFrame(MaterializedFrame frame, FrameDescriptor frameDescriptor) {
        assert frameDescriptor == frame.getFrameDescriptor();
        MaterializedFrame copiedFrame = Truffle.getRuntime().createVirtualFrame(Arrays.copyOf(frame.getArguments(), frame.getArguments().length), frameDescriptor).materialize();
        frame.copyTo(0, copiedFrame, 0, frameDescriptor.getNumberOfSlots());
        return copiedFrame;
    }

    @Override
    public String getName() {
        if (functionData == null) {
            return "(unknown)";
        }
        if (functionData.isBuiltin() || (Strings.isEmpty(functionData.getName()) && internalFunctionName != null)) {
            return internalFunctionName.toString();
        }
        return functionData.getName().toString();
    }

    @Override
    public boolean isFunction() {
        return true;
    }

    @Override
    protected boolean countsTowardsStackTraceLimit() {
        return !FunctionRootNode.isOmittedFromStackTrace(functionData) && !isInternal();
    }

    @Override
    public void initializeCallTarget(@SuppressWarnings("hiding") JSFunctionData functionData, JSFunctionData.Target target, CallTarget rootTarget) {
        FunctionRootNode.initializeFunctionDataCallTarget(functionData, target, rootTarget, this);
    }

    @Override
    public abstract boolean isCaptureFramesForTrace(boolean compiledFrame);

    @Operation
    public static final class LoadUndefined {
        @Specialization
        public static Object doObject() {
            return Undefined.instance;
        }
    }

    @Operation
    public static final class LoadJSNull {
        @Specialization
        public static Object doObject() {
            return Null.instance;
        }
    }

    @ConstantOperand(type = long.class, name = "value")
    @Operation
    public static final class ConstSafeInteger {
        @Specialization
        public static SafeInteger perform(long value) {
            return SafeInteger.valueOf(value);
        }
    }

    @Operation
    public static final class GetGlobalObject {
        @Specialization
        public static JSDynamicObject doObject(@Bind JSRealm realm) {
            return realm.getGlobalObject();
        }
    }

    @Operation
    public static final class GetGlobalScope {
        @Specialization
        public static JSDynamicObject doObject(@Bind JSRealm realm) {
            return realm.getGlobalScope();
        }
    }

    @Operation
    @ConstantOperand(type = DeclareGlobalNode[].class) // dimensions = 1
    public static final class GlobalDeclarationInstantiation {
        @Specialization
        public static void perform(VirtualFrame frame, DeclareGlobalNode[] declarations,
                        @Bind JSContext context,
                        @Cached("create(context, declarations)") GlobalDeclarationInstantiationNode globalDeclarationInstantiationNode) {
            globalDeclarationInstantiationNode.executeVoid(frame);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "propertyName")
    public static final class WithTarget {
        @Specialization
        public static Object perform(TruffleString propertyName, Object withVariable,
                        @Bind JSContext context,
                        @Cached("create(context, propertyName)") WithTargetNode withTargetNode) {
            return withTargetNode.executeEvaluated(withVariable);
        }
    }

    @Operation
    @ImportStatic(JSConfig.class)
    @ConstantOperand(type = Object.class, name = "evalContext")
    public static final class DirectEvalCall {
        @Specialization
        @InliningCutoff
        public static Object perform(VirtualFrame frame, Object currEnv, Object evalFunction, Object receiver, Object thisObj, Object[] args, Object blockScopeFrame,
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci,
                        @Bind Node node,
                        @Bind JSContext context,
                        @Bind JSRealm realm,
                        @Cached("createCall()") JSFunctionCallNode redirectCall,
                        @Cached("create()") IndirectCallNode callNode,
                        @Cached InlinedConditionProfile redirectProfile,
                        @Cached InlinedConditionProfile hasArgumentsProfile,
                        @Cached InlinedConditionProfile stringProfile,
                        @Cached InlinedConditionProfile foreignProfile,
                        @Cached InlinedConditionProfile foreignStringProfile,
                        @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary interop) {
            if (redirectProfile.profile(node, evalFunction != realm.getEvalFunctionObject())) {
                return redirectCall.executeCall(JSArguments.create(receiver, evalFunction, args));
            }
            Object source = hasArgumentsProfile.profile(node, args.length > 0) ? args[0] : Undefined.instance;
            TruffleString sourceCode;
            if (stringProfile.profile(node, source instanceof TruffleString)) {
                sourceCode = (TruffleString) source;
            } else {
                if (!foreignProfile.profile(node, JSGuards.isForeignObject(source))) {
                    return source;
                }
                if (!foreignStringProfile.profile(node, interop.isString(source))) {
                    return source;
                }
                sourceCode = Strings.interopAsTruffleString(source, interop);
            }
            return directEvalImpl(frame, bytecode, bci, node, context, realm, currEnv, blockScopeFrame, thisObj, sourceCode, callNode);
        }

        private static Object directEvalImpl(VirtualFrame frame, BytecodeNode bytecode, int bci, Node node, JSContext context, JSRealm realm, Object currEnv, Object blockScopeFrame,
                        Object thisObj, TruffleString sourceCode, IndirectCallNode callNode) {
            SourceSection callerSourceSection = bytecode.getBytecodeLocation(bci).getSourceLocation();
            Source source = sourceFromString(node, callerSourceSection, context, sourceCode);
            ScriptNode script = context.getEvaluator().parseDirectEval(context, node, callerSourceSection, source, currEnv);
            MaterializedFrame evalFrame = blockScopeFrame == null ? frame.materialize() : JSFrameUtil.castMaterializedFrame(blockScopeFrame);
            return script.runEval(callNode, realm, thisObj, evalFrame);
        }

        @TruffleBoundary
        private static Source sourceFromString(Node node, SourceSection callerSourceSection, JSContext context, TruffleString sourceCode) {
            String evalSourceName = EvalNode.formatEvalOrigin(node, callerSourceSection, context, Evaluator.EVAL_SOURCE_NAME);
            return Source.newBuilder(JavaScriptLanguage.ID, Strings.toJavaString(sourceCode), evalSourceName).cached(false).build();
        }
    }

    @Operation
    public static final class Void {
        @Specialization
        public static Object doObject(Object value) {
            return Undefined.instance;
        }
    }

    @Operation
    public static final class Comma {
        @Specialization
        public static Object doObject(Object a, Object b) {
            return b;
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "capacity")
    public static final class EmptyArrayLiteral {
        @Specialization
        public static Object doObject(int capacity,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createConstantEmptyArray(context, realm, capacity);
        }
    }

    @Operation
    @ConstantOperand(type = byte[].class)
    public static final class ConstantByteArrayLiteral {
        @Specialization
        public static JSArrayObject doArray(byte[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createConstantByteArray(context, realm, elements);
        }
    }

    @Operation
    @ConstantOperand(type = int[].class)
    public static final class ConstantIntArrayLiteral {
        @Specialization
        public static JSArrayObject doArray(int[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createConstantIntArray(context, realm, elements);
        }
    }

    @Operation
    @ConstantOperand(type = double[].class)
    public static final class ConstantDoubleArrayLiteral {
        @Specialization
        public static JSArrayObject doArray(double[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createConstantDoubleArray(context, realm, elements);
        }
    }

    @Operation
    @ConstantOperand(type = Object[].class)
    public static final class ConstantObjectArrayLiteral {
        @Specialization
        public static JSArrayObject doArray(Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createConstant(context, realm, elements);
        }
    }

    @Operation
    public static final class ArrayLiteral {
        @Specialization(guards = "isIntegerArray(elements)")
        public static Object doInteger(@Variadic Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createZeroBasedIntArray(context, realm, ArrayLiteralNode.createIntArray(elements));
        }

        @Specialization(guards = "isNumericArray(elements)", replaces = "doInteger")
        public static Object doDouble(@Variadic Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createZeroBasedDoubleArray(context, realm, ArrayLiteralNode.createDoubleArray(elements));
        }

        @Specialization(replaces = {"doInteger", "doDouble"})
        public static Object doObject(@Variadic Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.createZeroBasedObjectArray(context, realm, elements);
        }

        protected static boolean isIntegerArray(Object[] elements) {
            return ArrayLiteralNode.identifyPrimitiveContentType(elements, false) == ArrayContentType.Integer;
        }

        protected static boolean isNumericArray(Object[] elements) {
            ArrayContentType type = ArrayLiteralNode.identifyPrimitiveContentType(elements, false);
            return type == ArrayContentType.Integer || type == ArrayContentType.Double;
        }
    }

    @Operation
    public static final class HolesArrayLiteral {
        @Specialization
        public static Object doObject(@Variadic Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm) {
            return JSArray.create(context, realm, ConstantObjectArray.createConstantHolesObjectArray(), elements, elements.length);
        }
    }

    @Operation
    public static final class FlattenArrayLiteral {
        @Specialization
        public static Object doIt(@Variadic Object[] elements,
                        @Bind JSContext context,
                        @Bind JSRealm realm,
                        @Bind Node node,
                        @Cached InlinedBranchProfile growProfile,
                        @Cached InlinedConditionProfile spreadProfile,
                        @Cached InlinedConditionProfile arrayProfile,
                        @Cached InlinedConditionProfile nonEmptyProfile,
                        @Cached InlinedConditionProfile holeProfile,
                        @Cached InlinedConditionProfile leadingHoleProfile,
                        @Cached InlinedConditionProfile noHolesProfile,
                        @Cached InlinedExactClassProfile arrayTypeProfile) {
            SimpleArrayList<Object> flattened = SimpleArrayList.create((long) elements.length + JSConfig.SpreadArgumentPlaceholderCount);
            int holeCount = 0;
            int holesBeforeLastNonEmpty = 0;
            int arrayOffset = 0;
            int lastNonEmptyPlusOne = 0;
            for (Object element : elements) {
                if (spreadProfile.profile(node, element instanceof SpreadArrayValue)) {
                    SpreadArrayValue spreadArray = (SpreadArrayValue) element;
                    int count = 0;
                    if (arrayProfile.profile(node, spreadArray.values instanceof JSArrayObject)) {
                        JSArrayObject arrayObject = (JSArrayObject) spreadArray.values;
                        ScriptArray array = arrayTypeProfile.profile(node, JSObject.getArray(arrayObject));
                        long length = array.length(arrayObject);
                        for (long i = 0; i < length; i++) {
                            flattened.add(array.getElement(arrayObject, i), node, growProfile);
                            count++;
                        }
                    } else if (spreadArray.values instanceof Object[] values) {
                        for (Object value : values) {
                            flattened.add(value, node, growProfile);
                        }
                        count = values.length;
                    } else {
                        throw Errors.shouldNotReachHereUnexpectedValue(spreadArray.values);
                    }
                    if (nonEmptyProfile.profile(node, count != 0)) {
                        lastNonEmptyPlusOne = flattened.size();
                        holesBeforeLastNonEmpty = holeCount;
                    }
                } else if (holeProfile.profile(node, element == null)) {
                    flattened.add(null, node, growProfile);
                    holeCount++;
                    if (leadingHoleProfile.profile(node, lastNonEmptyPlusOne == 0)) {
                        arrayOffset++;
                    }
                } else {
                    flattened.add(element, node, growProfile);
                    lastNonEmptyPlusOne = flattened.size();
                    holesBeforeLastNonEmpty = holeCount;
                }
            }
            Object[] objectArray = flattened.toArray();
            if (noHolesProfile.profile(node, holeCount == 0)) {
                return JSArray.createZeroBasedObjectArray(context, realm, objectArray);
            } else {
                int usedLength = lastNonEmptyPlusOne - arrayOffset;
                int holesInUsedLength = holesBeforeLastNonEmpty - arrayOffset;
                return JSArray.createZeroBasedHolesObjectArray(context, realm, objectArray, usedLength, arrayOffset, holesInUsedLength);
            }
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "identity")
    @ConstantOperand(type = Object[].class, name = "rawStrings")
    @ConstantOperand(type = Object[].class, name = "cookedStrings")
    public static final class GetTemplateObject {
        @Specialization
        public static JSArrayObject doIt(VirtualFrame frame, Object identity, Object[] rawStrings, Object[] cookedStrings,
                        @Bind JSContext context,
                        @Cached("create(context, identity, rawStrings, cookedStrings)") GetTemplateObjectNode getTemplateObjectNode) {
            return getTemplateObjectNode.execute(frame);
        }
    }

    @Operation
    public static final class GetErrorObject {
        @Specialization
        public static Object doJSException(GraalJSException ex) {
            return ex.getErrorObject();
        }

        @Fallback
        public static Object doOther(Object ex) {
            // Let interop exceptions be
            assert ex instanceof AbstractTruffleException;
            return ex;
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class ClearLocalFrameSlot {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor local,
                        @Bind BytecodeNode bytecode) {
            // Invalidate the slot; do not replace it with the configured default local value.
            local.clear(bytecode, frame);
        }
    }

    @Operation
    @ConstantOperand(type = LocalRangeAccessor.class)
    public static final class ClearLocalFrameSlotRange {
        @ExplodeLoop
        @Specialization
        public static void perform(VirtualFrame frame, LocalRangeAccessor localRange,
                        @Bind BytecodeNode bytecode) {
            for (int slot = 0; slot < localRange.getLength(); slot++) {
                localRange.clear(bytecode, frame, slot);
            }
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    public static final class ClearScopeFrameSlot {
        @Specialization
        public static void perform(int slot, Frame frame) {
            frame.clear(slot);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "begin")
    @ConstantOperand(type = int.class, name = "end")
    public static final class ClearScopeFrameSlotRange {
        @ExplodeLoop
        @Specialization
        public static void perform(int begin, int end, Frame frame) {
            for (int slot = begin; slot < end; slot++) {
                frame.clear(slot);
            }
        }
    }

    @Operation
    public static final class GetThis {
        @Specialization
        public static Object perform(VirtualFrame frame) {
            return JSFrameUtil.getThisObj(frame);
        }
    }

    @Operation
    public static final class GetAndPrepareThis {
        @Specialization
        public static Object perform(VirtualFrame frame,
                        @Cached JSPrepareThisNode prepareThisNode) {
            return prepareThisNode.execute(JSFrameUtil.getThisObj(frame));
        }
    }

    @Operation
    public static final class GetLexicalThis {
        @Specialization
        public static Object perform(VirtualFrame frame) {
            JSFunctionObject function = JSFrameUtil.getFunctionObject(frame);
            return JSFunction.getLexicalThis(function);
        }
    }

    @Operation
    public static final class GetHomeObject {
        @Specialization
        public static Object perform(VirtualFrame frame,
                        @Cached DynamicObject.GetNode getHomeObject) {
            JSFunctionObject function = JSFrameUtil.getFunctionObject(frame);
            return getHomeObject.execute(function, JSFunction.HOME_OBJECT_ID, Undefined.instance);
        }
    }

    @Operation
    public static final class GetCallee {
        @Specialization
        public static JSFunctionObject perform(VirtualFrame frame) {
            return JSFrameUtil.getFunctionObject(frame);
        }
    }

    @Operation
    public static final class GetScopeCallee {
        @Specialization
        public static JSFunctionObject perform(Object enclosingFrame) {
            return JSFrameUtil.getFunctionObject((MaterializedFrame) enclosingFrame);
        }
    }

    @Operation
    public static final class GetNewTarget {
        @Specialization
        public static Object perform(VirtualFrame frame) {
            return JSArguments.getNewTarget(frame.getArguments());
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "argumentIndex")
    public static final class LoadArgumentOptional {
        @Specialization
        public static Object perform(VirtualFrame frame, int argumentIndex,
                        @Bind Node node,
                        @Cached InlinedConditionProfile profile) {
            Object[] arguments = frame.getArguments();
            if (profile.profile(node, argumentIndex < JSArguments.getUserArgumentCount(arguments))) {
                Object arg = JSArguments.getUserArgument(arguments, argumentIndex);
                assert arg != null; // contract: js function arguments cannot be null
                return arg;
            } else {
                return Undefined.instance;
            }
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "argumentIndex")
    public static final class LoadRestArguments {
        @Specialization
        public static JSArrayObject perform(VirtualFrame frame, int argumentIndex,
                        @Bind JSContext context,
                        @Bind JSRealm realm,
                        @Bind Node node,
                        @Cached InlinedConditionProfile profile) {
            Object[] jsArguments = frame.getArguments();
            int restLength = JSArguments.getUserArgumentCount(jsArguments) - argumentIndex;
            if (profile.profile(node, restLength > 0)) {
                Object[] restArgs = JSArguments.extractUserArguments(jsArguments, argumentIndex);
                return JSArray.create(context, realm, ConstantObjectArray.createConstantObjectArray(), restArgs, restLength);
            } else {
                return JSArray.createEmptyZeroLength(context, realm);
            }
        }
    }

    @Operation
    public static final class LoadCallArguments {
        @Specialization
        public static Object[] perform(VirtualFrame frame) {
            return frame.getArguments();
        }
    }

    @Operation
    public static final class LoadAllArguments {
        @Specialization
        public static Object[] perform(VirtualFrame frame) {
            return JSArguments.extractUserArguments(frame.getArguments());
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "argumentIndex")
    public static final class LoadScopeArgument {
        @Specialization
        public static Object perform(int argumentIndex, MaterializedFrame frame) {
            Object[] arguments = frame.getArguments();
            return JSArguments.getUserArgument(arguments, argumentIndex);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    public static final class HasLexicalGlobalBinding {
        @Specialization
        public static boolean doIt(VirtualFrame frame,
                        TruffleString name,
                        @Bind JSRealm realm,
                        @Cached("create(name)") GlobalScopeLookupNode scopeLookup) {
            return scopeLookup.hasBinding(realm.getGlobalScope());
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    @ConstantOperand(type = boolean.class, name = "tdz")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class GetLexicalGlobalBinding {
        @Specialization
        public static Object doIt(VirtualFrame frame,
                        TruffleString name, boolean tdz, boolean required,
                        @Bind JSRealm realm,
                        @Bind Node node,
                        @Cached(parameters = {"name", /* global */"required", "$rootNode.getJSContext()"}) PropertyGetNode getProperty,
                        @Cached InlinedBranchProfile deadBranch) {
            Object value = getProperty.getValue(realm.getGlobalScope());
            if (tdz && value == Dead.instance()) {
                deadBranch.enter(node);
                throw Errors.createReferenceErrorNotDefined(name, node);
            }
            assert value != Dead.instance();
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class SetLexicalGlobalBinding {
        @Specialization
        public static Object doIt(TruffleString name, boolean required, Object value,
                        @Bind JSRealm realm,
                        @Cached(parameters = {"name", "required", "$rootNode.getJSContext()", "true"}) PropertySetNode setProperty) {
            setProperty.setValue(realm.getGlobalScope(), value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class SetLexicalGlobalBindingVoid {
        @Specialization
        public static void doIt(TruffleString name, boolean required, Object value,
                        @Bind JSRealm realm,
                        @Cached(parameters = {"name", "required", "$rootNode.getJSContext()", "true"}) PropertySetNode setProperty) {
            SetLexicalGlobalBinding.doIt(name, required, value, realm, setProperty);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class SetLexicalGlobalBindingChecked {
        @Specialization
        public static Object doIt(TruffleString name, boolean required, Object value,
                        @Bind JSRealm realm,
                        @Cached("create(name)") GlobalScopeLookupNode scopeLookup,
                        @Cached(parameters = {"name", "required", "$rootNode.getJSContext()", "true"}) PropertySetNode setProperty) {
            scopeLookup.checkWrite(realm.getGlobalScope());
            setProperty.setValue(realm.getGlobalScope(), value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "bindingName")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class SetLexicalGlobalBindingCheckedVoid {
        @Specialization
        public static void doIt(TruffleString name, boolean required, Object value,
                        @Bind JSRealm realm,
                        @Cached("create(name)") GlobalScopeLookupNode scopeLookup,
                        @Cached(parameters = {"name", "required", "$rootNode.getJSContext()", "true"}) PropertySetNode setProperty) {
            SetLexicalGlobalBindingChecked.doIt(name, required, value, realm, scopeLookup, setProperty);
        }
    }

    @Operation
    @ImportStatic(JSGuards.class)
    public static final class ToArrayIndexNoString {
        @Specialization(guards = "isIntArrayIndex(value)")
        @ForceQuickening
        public static int doInt(int value) {
            return value;
        }

        @Specialization(replaces = "doInt")
        public static Object doOther(Object value,
                        @Cached("createNoStringToIndex()") ToArrayIndexNode toArrayIndex) {
            return toArrayIndex.execute(value);
        }
    }

    @Operation
    public static final class GetGlobalLine {
        @Specialization
        public static int doIt(
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci,
                        @Bind JSBytecodeRootNode root) {
            return GlobalConstantNode.getLineNumber(root.getSourceSectionForLocation(bci, bytecode));
        }
    }

    @Operation
    public static final class GetGlobalFile {
        @Specialization
        public static TruffleString doIt(
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci,
                        @Bind JSBytecodeRootNode root) {
            Source source = root.getSourceSectionForLocation(bci, bytecode).getSource();
            return GlobalConstantNode.getFileName(source);
        }
    }

    @Operation
    public static final class GetGlobalDir {
        @Specialization
        public static TruffleString doIt(
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci,
                        @Bind JSBytecodeRootNode root,
                        @Bind JSRealm realm) {
            Source source = root.getSourceSectionForLocation(bci, bytecode).getSource();
            return GlobalConstantNode.getDirName(source, realm.getEnv());
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class GetGlobalProperty {
        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doInt(Object name, boolean required,
                        @Bind JSRealm realm,
                        @Shared @Cached(parameters = {"name", /* global */"required", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueInt(realm.getGlobalObject());
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doDouble(Object name, boolean required,
                        @Bind JSRealm realm,
                        @Shared @Cached(parameters = {"name", /* global */"required", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueDouble(realm.getGlobalObject());
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object name, boolean required,
                        @Bind JSRealm realm,
                        @Shared @Cached(parameters = {"name", /* global */"required", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) {
            return getProperty.getValue(realm.getGlobalObject());
        }
    }

    /** A global property read used as a call target for Nashorn {@code __noSuchMethod__}. */
    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "required")
    public static final class GetGlobalPropertyForCall {
        @Specialization
        public static Object doObject(Object name, boolean required,
                        @Bind JSRealm realm,
                        @Cached("createMethodPropertyGetNode(name, required, $rootNode.getJSContext())") PropertyGetNode getProperty) {
            return getProperty.getValue(realm.getGlobalObject());
        }

        @NeverDefault
        static PropertyGetNode createMethodPropertyGetNode(Object name, boolean required, JSContext context) {
            return PropertyGetNode.create(name, required, context, false, true);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class IsGlobalPropertyResolvable {
        @Specialization(guards = "!strict", assumptions = "$rootNode.getJSContext().getGlobalObjectPristineAssumption()")
        public static boolean doNonStrictPristine(@SuppressWarnings("unused") Object name, @SuppressWarnings("unused") boolean strict) {
            return true;
        }

        @Specialization(replaces = "doNonStrictPristine")
        public static boolean doCheck(Object name, boolean strict,
                        @Bind JSRealm realm,
                        @Cached(parameters = {"name", "$rootNode.getJSContext()"}) HasPropertyCacheNode hasProperty) {
            // The HasProperty check is only observable when the global object is not pristine.
            // In non-strict mode, its result does not affect whether the assignment proceeds.
            return hasProperty.hasProperty(realm.getGlobalObject()) || !strict;
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetGlobalProperty {
        @Specialization
        public static Object doIt(
                        Object name, boolean strict, Object value,
                        @Bind JSRealm realm,
                        @Cached(parameters = {"name", /* global */"true", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValue(realm.getGlobalObject(), value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetGlobalPropertyVoid {
        @Specialization
        public static void doIt(
                        Object name, boolean strict, Object value,
                        @Bind JSRealm realm,
                        @Cached(parameters = {"name", /* global */"true", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            SetGlobalProperty.doIt(name, strict, value, realm, setProperty);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetGlobalPropertyChecked {
        @Specialization
        public static Object doIt(
                        Object name, boolean strict, boolean resolvableBeforeRhs, Object value,
                        @Bind JSRealm realm,
                        @Bind Node node,
                        @Cached(parameters = {"name", /* global */"true", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty,
                        @Cached(parameters = {"name", "$rootNode.getJSContext()"}) HasPropertyCacheNode hasProperty) {
            JSDynamicObject globalObject = realm.getGlobalObject();
            // ResolveBinding checks the global environment before evaluating the RHS. PutValue
            // checks it again afterwards; both checks may be observable through global-object
            // prototype proxies. In non-strict mode, WritePropertyNode omits these checks while
            // the global-object pristine assumption is valid.
            if (strict && !resolvableBeforeRhs) {
                throw Errors.createReferenceErrorNotDefined(name, node);
            }
            boolean resolvableAfterRhs = IsGlobalPropertyResolvable.doCheck(name, strict, realm, hasProperty);
            if (strict && !resolvableAfterRhs) {
                throw Errors.createReferenceErrorNotDefined(name, node);
            }
            setProperty.setValue(globalObject, value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetGlobalPropertyCheckedVoid {
        @Specialization
        public static void doIt(
                        Object name, boolean strict, boolean resolvableBeforeRhs, Object value,
                        @Bind JSRealm realm,
                        @Bind Node node,
                        @Cached(parameters = {"name", /* global */"true", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty,
                        @Cached(parameters = {"name", "$rootNode.getJSContext()"}) HasPropertyCacheNode hasProperty) {
            SetGlobalPropertyChecked.doIt(name, strict, resolvableBeforeRhs, value, realm, node, setProperty, hasProperty);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    public static final class HasProperty {
        @Specialization
        public static boolean doBoolean(Object name, Object obj,
                        @Cached(parameters = {"name", "$rootNode.getJSContext()"}) HasPropertyCacheNode hasProperty) {
            return hasProperty.hasProperty(obj);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    public static final class GetProperty {
        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doInt(Object name, Object obj,
                        @Shared @Cached(parameters = {"name", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueInt(obj);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doDouble(Object name, Object obj,
                        @Shared @Cached(parameters = {"name", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueDouble(obj);
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object name, Object obj,
                        @Shared @Cached(parameters = {"name", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) {
            return getProperty.getValue(obj);
        }
    }

    /**
     * A property read used as a call target. In Nashorn compatibility mode this lets
     * {@link PropertyGetNode} prefer a java.lang.String method over a same-named JavaScript
     * property (for example, {@code string.length()}).
     */
    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    public static final class GetPropertyForCall {
        @Specialization
        public static Object doObject(Object name, Object obj,
                        @Cached("createMethodPropertyGetNode(name, $rootNode.getJSContext())") PropertyGetNode getProperty) {
            return getProperty.getValue(obj);
        }

        @NeverDefault
        static PropertyGetNode createMethodPropertyGetNode(Object name, JSContext context) {
            return PropertyGetNode.create(name, false, context, false, true);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    public static final class GetPropertyWithReceiver {
        @Specialization
        public static Object doObject(Object name, Object obj, Object receiver,
                        @Cached(parameters = {"name", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) {
            return getProperty.getValueOrUndefined(obj, receiver);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    public static final class GetMethod {
        @Specialization
        public static Object doIt(
                        Object name, Object obj,
                        @Cached(parameters = {"$rootNode.getJSContext()", "name"}) GetMethodNode getMethod) {
            return getMethod.executeWithTarget(obj);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetProperty {
        @Specialization
        public static int doInt(Object name, boolean strict, Object obj, int value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValueInt(obj, value);
            return value;
        }

        @Specialization(replaces = {"doInt"})
        public static double doDouble(Object name, boolean strict, Object obj, double value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValueDouble(obj, value);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object name, boolean strict, Object obj, Object value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValue(obj, value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SetPropertyVoid {
        @Specialization
        public static void doInt(Object name, boolean strict, Object obj, int value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValueInt(obj, value);
        }

        @Specialization(replaces = {"doInt"})
        public static void doDouble(Object name, boolean strict, Object obj, double value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValueDouble(obj, value);
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static void doObject(Object name, boolean strict, Object obj, Object value,
                        @Shared @Cached(parameters = {"name", /* global */ "false", "$rootNode.getJSContext()", "strict"}) PropertySetNode setProperty) {
            setProperty.setValue(obj, value);
        }
    }

    @ImportStatic(JSAttributes.class)
    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class SuperSetPropertyWithReceiver {
        @Specialization
        public static int doInt(Object name, boolean strict, Object obj, Object receiver, int value,
                        @Shared @Cached("createImpl(name, false, $rootNode.getJSContext(), strict, false, getDefault(), false, true)") PropertySetNode setProperty) {
            setProperty.setValueInt(obj, value, receiver);
            return value;
        }

        @Specialization(replaces = {"doInt"})
        public static double doDouble(Object name, boolean strict, Object obj, Object receiver, double value,
                        @Shared @Cached("createImpl(name, false, $rootNode.getJSContext(), strict, false, getDefault(), false, true)") PropertySetNode setProperty) {
            setProperty.setValueDouble(obj, value, receiver);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object name, boolean strict, Object obj, Object receiver, Object value,
                        @Shared @Cached("createImpl(name, false, $rootNode.getJSContext(), strict, false, getDefault(), false, true)") PropertySetNode setProperty) {
            setProperty.setValue(obj, value, receiver);
            return value;
        }
    }

    @ImportStatic(JSAttributes.class)
    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "setFunctionName")
    public static final class CreateDataProperty {
        @Specialization(guards = "!setFunctionName")
        public static void doInt(Object key, @SuppressWarnings("unused") boolean setFunctionName, Object obj, int value,
                        @Shared @Cached("createImpl(key, false, $rootNode.getJSContext(), true, true, getDefault())") PropertySetNode setProperty) {
            setProperty.setValueInt(obj, value);
        }

        @Specialization(replaces = {"doInt"}, guards = "!setFunctionName")
        public static void doDouble(Object key, @SuppressWarnings("unused") boolean setFunctionName, Object obj, double value,
                        @Shared @Cached("createImpl(key, false, $rootNode.getJSContext(), true, true, getDefault())") PropertySetNode setProperty) {
            setProperty.setValueDouble(obj, value);
        }

        @Specialization(replaces = {"doInt", "doDouble"}, guards = "!setFunctionName")
        public static void doObject(Object key, @SuppressWarnings("unused") boolean setFunctionName, Object obj, Object value,
                        @Shared @Cached("createImpl(key, false, $rootNode.getJSContext(), true, true, getDefault())") PropertySetNode setProperty) {
            setProperty.setValue(obj, value);
        }

        @Specialization(guards = "setFunctionName")
        public static void doNamedObject(Object key, @SuppressWarnings("unused") boolean setFunctionName, Object obj, Object value,
                        @Cached SetFunctionNameNode setFunctionNameNode,
                        @Shared @Cached("createImpl(key, false, $rootNode.getJSContext(), true, true, getDefault())") PropertySetNode setProperty) {
            setFunctionNameNode.execute(value, key);
            setProperty.setValue(obj, value);
        }
    }

    @Operation
    public static final class SetObjectPrototype {
        @Specialization
        public static void doIt(Object obj, Object value) {
            if (JSDynamicObject.isJSDynamicObject(value)) {
                if (value == Undefined.instance) {
                    return;
                }
                JSObject.setPrototype((JSObject) obj, (JSDynamicObject) value);
            }
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "setFunctionName")
    public static final class CreateDataPropertyComputedKey {
        @Specialization(guards = "!setFunctionName")
        public static void doObject(@SuppressWarnings("unused") boolean setFunctionName, Object obj, Object key, Object value) {
            JSRuntime.createDataPropertyOrThrow((JSDynamicObject) obj, key, value);
        }

        @Specialization(guards = "setFunctionName")
        public static void doNamedObject(@SuppressWarnings("unused") boolean setFunctionName, Object obj, Object key, Object value,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            setFunctionNameNode.execute(value, key);
            JSRuntime.createDataPropertyOrThrow((JSDynamicObject) obj, key, value);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "attributes")
    @ConstantOperand(type = boolean.class, name = "setGetterFunctionName")
    @ConstantOperand(type = boolean.class, name = "setSetterFunctionName")
    public static final class CreateAccessorProperty {
        @Specialization(guards = "setGetterFunctionName || setSetterFunctionName")
        public static void doNamedObject(Object key, int attributes, boolean setGetterFunctionName, boolean setSetterFunctionName, Object obj, Object getter, Object setter,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            Object getterOrNull = getter == Undefined.instance ? null : getter;
            Object setterOrNull = setter == Undefined.instance ? null : setter;
            if (setGetterFunctionName && getterOrNull != null) {
                setFunctionNameNode.execute(getterOrNull, key, Strings.GET);
            }
            if (setSetterFunctionName && setterOrNull != null) {
                setFunctionNameNode.execute(setterOrNull, key, Strings.SET);
            }
            JSRuntime.definePropertyOrThrow((JSDynamicObject) obj, key, PropertyDescriptor.createAccessor(getterOrNull, setterOrNull, attributes));
        }

        @Specialization(guards = {"!setGetterFunctionName", "!setSetterFunctionName"})
        public static void doObject(Object key, int attributes, @SuppressWarnings("unused") boolean setGetterFunctionName, @SuppressWarnings("unused") boolean setSetterFunctionName,
                        Object obj, Object getter, Object setter) {
            Object getterOrNull = getter == Undefined.instance ? null : getter;
            Object setterOrNull = setter == Undefined.instance ? null : setter;
            JSRuntime.definePropertyOrThrow((JSDynamicObject) obj, key, PropertyDescriptor.createAccessor(getterOrNull, setterOrNull, attributes));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "attributes")
    @ConstantOperand(type = boolean.class, name = "setGetterFunctionName")
    @ConstantOperand(type = boolean.class, name = "setSetterFunctionName")
    public static final class CreateAccessorPropertyComputedKey {
        @Specialization(guards = "setGetterFunctionName || setSetterFunctionName")
        public static void doNamedObject(int attributes, boolean setGetterFunctionName, boolean setSetterFunctionName, Object obj, Object key, Object getter, Object setter,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            Object getterOrNull = getter == Undefined.instance ? null : getter;
            Object setterOrNull = setter == Undefined.instance ? null : setter;
            if (setGetterFunctionName && getterOrNull != null) {
                setFunctionNameNode.execute(getterOrNull, key, Strings.GET);
            }
            if (setSetterFunctionName && setterOrNull != null) {
                setFunctionNameNode.execute(setterOrNull, key, Strings.SET);
            }
            JSRuntime.definePropertyOrThrow((JSDynamicObject) obj, key, PropertyDescriptor.createAccessor(getterOrNull, setterOrNull, attributes));
        }

        @Specialization(guards = {"!setGetterFunctionName", "!setSetterFunctionName"})
        public static void doObject(int attributes, @SuppressWarnings("unused") boolean setGetterFunctionName, @SuppressWarnings("unused") boolean setSetterFunctionName,
                        Object obj, Object key, Object getter, Object setter) {
            Object getterOrNull = getter == Undefined.instance ? null : getter;
            Object setterOrNull = setter == Undefined.instance ? null : setter;
            JSRuntime.definePropertyOrThrow((JSDynamicObject) obj, key, PropertyDescriptor.createAccessor(getterOrNull, setterOrNull, attributes));
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class DeleteProperty {
        @Specialization
        public static boolean doBoolean(boolean strict, Object obj, Object name,
                        @Shared @Cached(parameters = {"strict"}) DeletePropertyNode deleteProperty) {
            return deleteProperty.executeEvaluated(obj, name);
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class DeleteFixedProperty {
        @Specialization
        public static boolean doBoolean(Object name, boolean strict, Object obj,
                        @Shared @Cached(parameters = {"strict"}) DeletePropertyNode deleteProperty) {
            return deleteProperty.executeEvaluated(obj, name);
        }
    }

    @Operation
    public static final class ReadElement {
        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doIntKeyInt(Object base, int key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexInt(base, key, base);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doIntKeyDouble(Object base, int key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexDouble(base, key, base);
        }

        @Specialization(replaces = {"doIntKeyInt", "doIntKeyDouble"})
        public static Object doIntKey(Object base, int key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) {
            return readElement.executeWithTargetAndIndex(base, key);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doInt(Object base, Object key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexInt(base, key, base);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doDouble(Object base, Object key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexDouble(base, key, base);
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object base, Object key,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) {
            return readElement.executeWithTargetAndIndex(base, key);
        }
    }

    @Operation
    public static final class ReadElementWithReceiver {
        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doInt(Object base, Object key, Object receiver,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexInt(base, key, receiver);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doDouble(Object base, Object key, Object receiver,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) throws UnexpectedResultException {
            return readElement.executeWithTargetAndIndexDouble(base, key, receiver);
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(Object base, Object key, Object receiver,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()"}) ReadElementNode readElement) {
            return readElement.executeWithTargetAndIndex(base, key, receiver);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "keyName")
    public static final class PrivateFieldGet {
        @Specialization
        public static Object doObject(TruffleString keyName, Object target, Object key,
                        @Cached(parameters = {"$rootNode.getJSContext()", "keyName"}) PrivateFieldGetNode privateFieldGet) {
            return privateFieldGet.executeEvaluated(target, key);
        }
    }

    @Operation
    public static final class PrivateBrandCheck {
        @Specialization
        public static Object doObject(Object target, Object brand,
                        @Cached PrivateBrandCheckNode privateBrandCheck) {
            return privateBrandCheck.executeEvaluated(target, brand);
        }
    }

    @Operation
    public static final class PrivateFieldIn {
        @Specialization
        public static boolean doInstance(HiddenKey needle, JSObject haystack,
                        @Cached DynamicObject.ContainsKeyNode containsKey) {
            return containsKey.execute(haystack, needle);
        }

        @Specialization
        public static boolean doStatic(JSDynamicObject needle, JSObject haystack) {
            return needle == haystack;
        }

        @Fallback
        public static boolean doFallback(@SuppressWarnings("unused") Object needle, Object haystack,
                        @Cached IsObjectNode isObjectNode) {
            if (isObjectNode.executeBoolean(haystack)) {
                return false;
            }
            throw Errors.createTypeErrorNotAnObject(haystack);
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "strict")
    public static final class WriteElement {
        @Specialization
        public static int doIntKeyInt(boolean strict, Object base, int key, int value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, (Object) value);
            return value;
        }

        @Specialization
        public static double doIntKeyDouble(boolean strict, Object base, int key, double value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, (Object) value);
            return value;
        }

        @Specialization(replaces = {"doIntKeyInt", "doIntKeyDouble"})
        public static Object doIntKey(boolean strict, Object base, int key, Object value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value);
            return value;
        }

        @Specialization
        public static int doInt(boolean strict, Object base, Object key, int value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value);
            return value;
        }

        @Specialization(replaces = {"doInt"})
        public static double doDouble(boolean strict, Object base, Object key, double value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(boolean strict, Object base, Object key, Object value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "strict")
    @ConstantOperand(type = boolean.class, name = "superProperty")
    public static final class WriteElementWithReceiver {
        @Specialization
        public static int doIntKeyInt(boolean strict, boolean superProperty, Object base, int key, Object receiver, int value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, (Object) value, receiver);
            return value;
        }

        @Specialization
        public static double doIntKeyDouble(boolean strict, boolean superProperty, Object base, int key, Object receiver, double value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, (Object) value, receiver);
            return value;
        }

        @Specialization(replaces = {"doIntKeyInt", "doIntKeyDouble"})
        public static Object doIntKey(boolean strict, boolean superProperty, Object base, int key, Object receiver, Object value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value, receiver);
            return value;
        }

        @Specialization
        public static int doInt(boolean strict, boolean superProperty, Object base, Object key, Object receiver, int value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value, receiver);
            return value;
        }

        @Specialization(replaces = {"doInt"})
        public static double doDouble(boolean strict, boolean superProperty, Object base, Object key, Object receiver, double value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value, receiver);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(boolean strict, boolean superProperty, Object base, Object key, Object receiver, Object value,
                        @Shared @Cached(parameters = {"$rootNode.getJSContext()", "strict", "false", "superProperty"}) WriteElementNode writeElement) {
            writeElement.executeWithTargetAndIndexAndValue(base, key, value, receiver);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "keyName")
    public static final class PrivateFieldSet {
        @Specialization
        public static Object doObject(TruffleString keyName, Object target, Object key, Object value,
                        @Cached(parameters = {"$rootNode.getJSContext()", "keyName"}) PrivateFieldSetNode privateFieldSet) {
            return privateFieldSet.executeEvaluated(target, key, value);
        }
    }

    @Operation
    @ConstantOperand(type = HiddenKey.class, name = "propertyKey")
    public static final class GetHiddenProperty {
        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static int doInt(HiddenKey key, Object obj,
                        @Shared @Cached(parameters = {"key", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueInt(obj);
        }

        @Specialization(rewriteOn = UnexpectedResultException.class)
        public static double doDouble(HiddenKey key, Object obj,
                        @Shared @Cached(parameters = {"key", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) throws UnexpectedResultException {
            return getProperty.getValueDouble(obj);
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(HiddenKey key, Object obj,
                        @Shared @Cached(parameters = {"key", "$rootNode.getJSContext()"}) PropertyGetNode getProperty) {
            return getProperty.getValue(obj);
        }
    }

    @Operation
    @ConstantOperand(type = HiddenKey.class, name = "propertyKey")
    public static final class SetHiddenProperty {
        @Specialization
        public static int doInt(HiddenKey key, Object obj, int value,
                        @Shared @Cached("createSetHidden(key, $rootNode.getJSContext())") PropertySetNode setProperty) {
            setProperty.setValueInt(obj, value);
            return value;
        }

        @Specialization(replaces = {"doInt"})
        public static double doDouble(HiddenKey key, Object obj, double value,
                        @Shared @Cached("createSetHidden(key, $rootNode.getJSContext())") PropertySetNode setProperty) {
            setProperty.setValueDouble(obj, value);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(HiddenKey key, Object obj, Object value,
                        @Shared @Cached("createSetHidden(key, $rootNode.getJSContext())") PropertySetNode setProperty) {
            setProperty.setValue(obj, value);
            return value;
        }
    }

    @Operation
    public static final class InitializeInstanceElements {
        private static final ClassElementDefinitionRecord[] EMPTY = new ClassElementDefinitionRecord[0];

        @Specialization
        public static Object doIt(Object target,
                        Object constructor,
                        Object instanceElements,
                        Object[] initializers,
                        Object brand,
                        @Cached("create($rootNode.getJSContext())") InitializeInstanceElementsNode initializeInstanceElements) {
            ClassElementDefinitionRecord[] fields = instanceElements instanceof ClassElementDefinitionRecord[] classElements ? classElements : EMPTY;
            initializeInstanceElements.executeEvaluated(target, constructor, fields, initializers, brand);
            return target;
        }
    }

    @Operation
    public static final class InitializeStaticElements {
        @Specialization
        public static void doIt(Object targetConstructor, ClassElementDefinitionRecord[] staticElements,
                        @Cached("create($rootNode.getJSContext())") InitializeInstanceElementsNode initializeInstanceElements) {
            initializeInstanceElements.executeStaticElements(targetConstructor, staticElements);
        }
    }

    @Operation
    @ConstantOperand(type = String.class, name = "description")
    public static final class NewPrivateName {
        @Specialization
        public static HiddenKey doIt(String description) {
            return new HiddenKey(description);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "pattern")
    @ConstantOperand(type = TruffleString.class, name = "flags")
    public static final class RegExpLiteral {
        @Specialization
        public static Object doIt(VirtualFrame frame, TruffleString pattern, TruffleString flags,
                        @Bind JSContext context,
                        @Cached("create(context, pattern, flags)") RegExpLiteralNode regExpLiteralNode) {
            return regExpLiteralNode.execute(frame);
        }
    }

    record SpreadArgumentValue(Object values) implements TruffleObject {
    }

    record SpreadArrayValue(Object values) implements TruffleObject {
    }

    @Operation
    public static final class SpreadArgument {
        @Specialization
        public static SpreadArgumentValue doIt(Object values) {
            return new SpreadArgumentValue(values);
        }
    }

    @Operation
    public static final class SpreadArray {
        @Specialization
        public static SpreadArrayValue doIt(Object values) {
            return new SpreadArrayValue(values);
        }
    }

    @Operation
    public static final class FlattenFunctionArguments {
        @Specialization
        public static Object[] doIt(@Variadic Object[] args,
                        @Bind JSContext context) {
            SimpleArrayList<Object> argList = SimpleArrayList.create((long) args.length + JSConfig.SpreadArgumentPlaceholderCount);
            for (Object arg : args) {
                if (arg instanceof SpreadArgumentValue spreadArgument) {
                    if (spreadArgument.values instanceof JSArrayObject arrayObject) {
                        ScriptArray array = JSObject.getArray(arrayObject);
                        long length = array.length(arrayObject);
                        for (long i = 0; i < length; i++) {
                            addFunctionArgument(argList, array.getElement(arrayObject, i), context);
                        }
                    } else if (spreadArgument.values instanceof Object[] values) {
                        for (Object value : values) {
                            addFunctionArgument(argList, value, context);
                        }
                    } else {
                        throw Errors.shouldNotReachHereUnexpectedValue(spreadArgument.values);
                    }
                } else {
                    addFunctionArgument(argList, arg, context);
                }
            }
            return argList.toArray();
        }

        private static void addFunctionArgument(SimpleArrayList<Object> arguments, Object value, JSContext context) {
            if (arguments.size() >= context.getFunctionArgumentsLimit()) {
                throw Errors.createRangeError("spread function argument count exceeds limit");
            }
            arguments.addUncached(value);
        }
    }

    /** A call or invoke operation carrying the callee source range for stack traces. */
    public interface CallWithSource {
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class, name = "argumentsLocal")
    @ConstantOperand(type = boolean.class, name = "unmappedArguments")
    @ConstantOperand(type = int.class, name = "leadingArgumentCount")
    @ConstantOperand(type = int.class, name = "parameterCount")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallApplyArguments implements CallWithSource {
        @Specialization(guards = "applyFunction == realm.getApplyFunctionObject()")
        @InliningCutoff
        public static Object doDirect(@SuppressWarnings("unused") LocalAccessor argumentsLocal,
                        @SuppressWarnings("unused") boolean unmappedArguments, int leadingArgumentCount, @SuppressWarnings("unused") int parameterCount,
                        int functionSourceIndex, int functionSourceLength,
                        Object applyFunction, Object applyTarget, Object thisArgument, Object argumentsValue, Object[] callArguments,
                        @Bind JSRealm realm,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            Object arguments = argumentsValue == Undefined.instance ? JSArguments.extractUserArguments(callArguments, leadingArgumentCount) : argumentsValue;
            return invokeApply(callNode, applyFunction, applyTarget, thisArgument, arguments);
        }

        @Specialization(replaces = "doDirect")
        @InliningCutoff
        public static Object doFallback(VirtualFrame frame, LocalAccessor argumentsLocal, boolean unmappedArguments, int leadingArgumentCount, int parameterCount,
                        int functionSourceIndex, int functionSourceLength,
                        Object applyFunction, Object applyTarget, Object thisArgument, Object argumentsValue, Object[] callArguments,
                        @Bind BytecodeNode bytecode,
                        @Cached("create($rootNode.getJSContext(), unmappedArguments, leadingArgumentCount, parameterCount)") ArgumentsObjectNode argumentsObjectNode,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            Object arguments = argumentsValue;
            if (arguments == Undefined.instance) {
                arguments = argumentsObjectNode.executeWithArguments(callArguments);
                argumentsLocal.setObject(bytecode, frame, arguments);
            }
            return invokeApply(callNode, applyFunction, applyTarget, thisArgument, arguments);
        }

        private static Object invokeApply(JSFunctionCallNode callNode, Object applyFunction, Object applyTarget, Object thisArgument, Object arguments) {
            return callNode.executeCall(JSArguments.create(applyTarget, applyFunction, thisArgument, arguments));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeNullaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(target, callable));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeNullaryMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(target, callable));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeUnaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        Object arg0,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(target, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeUnaryMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        Object arg0,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(target, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeBinaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doObject(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        Object arg0,
                        Object arg1,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeBinaryMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doObject(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        Object arg0,
                        Object arg1,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeTernaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        Object arg0,
                        Object arg1,
                        Object arg2,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1, arg2));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeTernaryMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        Object arg0,
                        Object arg1,
                        Object arg2,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1, arg2));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeQuaternaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        Object arg0,
                        Object arg1,
                        Object arg2,
                        Object arg3,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1, arg2, arg3));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeQuaternaryMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        Object arg0,
                        Object arg1,
                        Object arg2,
                        Object arg3,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, arg0, arg1, arg2, arg3));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeVariadicMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        @Variadic Object[] args,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeVariadicMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        @Variadic Object[] args,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeVarargsMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object callable,
                        Object target,
                        Object[] args,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = Object.class, name = "propertyKey")
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class InvokeVarargsMethodReceiverFirst implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(
                        Object propertyKey,
                        int functionSourceIndex,
                        int functionSourceLength,
                        Object target,
                        Object callable,
                        Object[] args,
                        @Cached("createInvokeWithSource($rootNode, propertyKey, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(target, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallNullaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(Undefined.instance, callable));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallUnaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(Undefined.instance, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallBinaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doObject(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0, Object arg1,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(Undefined.instance, callable, arg0, arg1));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallTernaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0, Object arg1, Object arg2,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(Undefined.instance, callable, arg0, arg1, arg2));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallQuaternaryMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0, Object arg1, Object arg2, Object arg3,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(Undefined.instance, callable, arg0, arg1, arg2, arg3));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallVariadicMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, @Variadic Object[] args,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(Undefined.instance, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class CallVarargsMethod implements CallWithSource {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object[] args,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(Undefined.instance, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewNullary {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(JSFunction.CONSTRUCT, callable));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewUnary {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(JSFunction.CONSTRUCT, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewBinary {
        @Specialization
        @InliningCutoff
        public static Object doObject(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0, Object arg1,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(JSFunction.CONSTRUCT, callable, arg0, arg1));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewVariadic {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, @Variadic Object[] args,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(JSFunction.CONSTRUCT, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewVarargs {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object[] args,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(JSFunction.CONSTRUCT, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewTargetNullary {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object newTarget,
                        @Cached("createNewTargetWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(newTarget, callable));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewTargetUnary {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object newTarget, Object arg0,
                        @Cached("createNewTargetWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(newTarget, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewTargetBinary {
        @Specialization
        @InliningCutoff
        public static Object doObject(int functionSourceIndex, int functionSourceLength, Object callable, Object newTarget, Object arg0, Object arg1,
                        @Cached("createNewTargetWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(newTarget, callable, arg0, arg1));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewTargetVariadic {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object newTarget, @Variadic Object[] args,
                        @Cached("createNewTargetWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(newTarget, callable, args));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewTargetVarargs {
        @Specialization
        @InliningCutoff
        public static Object doCall(int functionSourceIndex, int functionSourceLength, Object callable, Object newTarget, Object[] args,
                        @Cached("createNewTargetWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(newTarget, callable, args));
        }
    }

    @ConstantOperand(type = JSErrorType.class)
    @ConstantOperand(type = String.class, name = "message")
    @Operation
    public static final class ThrowError {
        @Specialization
        static Object doThrow(JSErrorType errorType, String message,
                        @Bind Node node) {
            throw JSException.create(errorType, message, node);
        }
    }

    @ImportStatic(JSGuards.class)
    @Operation
    public static final class DerivedConstructorThis {
        @Specialization(guards = "!isUndefined(thisObj)")
        static Object doInitialized(Object thisObj) {
            return thisObj;
        }

        @Specialization(guards = "isUndefined(thisObj)")
        static Object doUninitialized(@SuppressWarnings("unused") Object thisObj,
                        @Bind Node node) {
            throw Errors.createReferenceErrorDerivedConstructorThisNotInitialized(node);
        }
    }

    @Operation
    public static final class DerivedConstructorResult {
        @Specialization
        @InliningCutoff
        public static Object doCall(Object result, Object thisObject,
                        @Bind Node node,
                        @Cached IsObjectNode isObjectNode,
                        @Cached InlinedConditionProfile isObject,
                        @Cached InlinedConditionProfile isNotUndefined) {
            if (isObject.profile(node, isObjectNode.executeBoolean(result))) {
                return result;
            }

            // If [[ConstructorKind]] == "base" or result is undefined return this, otherwise throw
            if (isNotUndefined.profile(node, result != Undefined.instance)) {
                // Constructor result is not as expected, i.e. neither object nor undefined.
                // By returning null, we let the caller know that it should throw a TypeError.
                // The TypeError needs to be of the caller realm, so we do not throw it here.
                return Null.instance;
            }

            assert thisObject != JSFunction.CONSTRUCT; // this argument placeholder must not leak
            // If kind is derived and the this binding has not been initialized yet (missing
            // super()),
            // we return undefined here and a ReferenceError is thrown in the caller.
            return thisObject;
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class AutonomousFunctionExpression {
        @Specialization
        public static Object perform(VirtualFrame frame, JSFunctionData functionData,
                        @Bind JSRealm realm) {
            return JSFunction.create(realm, functionData);
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class ClosureFunctionExpression {
        @Specialization
        public static Object perform(VirtualFrame frame, JSFunctionData functionData,
                        @Bind JSRealm realm) {
            return JSFunction.create(realm, functionData, frame.materialize());
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class BlockClosureFunctionExpression {
        @Specialization
        public static Object perform(JSFunctionData functionData, Object blockScopeFrame,
                        @Bind JSRealm realm) {
            MaterializedFrame closureFrame = JSFrameUtil.castMaterializedFrame(blockScopeFrame);
            return JSFunction.create(realm, functionData, closureFrame);
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class LexicalThisAutonomousFunctionExpression {
        @Specialization
        public static Object perform(VirtualFrame frame, JSFunctionData functionData, Object thisArg,
                        @Bind JSRealm realm) {
            return JSFunction.createLexicalThis(realm, functionData, JSFrameUtil.NULL_MATERIALIZED_FRAME, thisArg);
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class LexicalThisClosureFunctionExpression {
        @Specialization
        public static Object perform(VirtualFrame frame, JSFunctionData functionData, Object thisArg,
                        @Bind JSRealm realm) {
            return JSFunction.createLexicalThis(realm, functionData, frame.materialize(), thisArg);
        }
    }

    @Operation
    @ConstantOperand(type = JSFunctionData.class)
    public static final class LexicalThisBlockClosureFunctionExpression {
        @Specialization
        public static Object perform(JSFunctionData functionData, Object thisArg, Object blockScopeFrame,
                        @Bind JSRealm realm) {
            MaterializedFrame closureFrame = JSFrameUtil.castMaterializedFrame(blockScopeFrame);
            return JSFunction.createLexicalThis(realm, functionData, closureFrame, thisArg);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class TeeLocal {
        @Specialization
        public static int doInt(VirtualFrame frame, LocalAccessor local, int value,
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci) {
            local.setInt(bytecode, frame, value);
            return value;
        }

        @Specialization
        public static double doDouble(VirtualFrame frame, LocalAccessor local, double value,
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci) {
            local.setDouble(bytecode, frame, value);
            return value;
        }

        @Specialization
        public static long doLong(VirtualFrame frame, LocalAccessor local, long value,
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci) {
            local.setLong(bytecode, frame, value);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble", "doLong"})
        public static Object doObject(VirtualFrame frame, LocalAccessor local, Object value,
                        @Bind BytecodeNode bytecode,
                        @Bind("$bytecodeIndex") int bci) {
            local.setObject(bytecode, frame, value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class TemporalDeadZoneCheck {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor local,
                        @Bind Node node,
                        @Bind BytecodeNode bytecodeNode,
                        @Cached InlinedBranchProfile seenDeadBranch) {
            boolean isDead = local.isCleared(bytecodeNode, frame);
            if (CompilerDirectives.injectBranchProbability(CompilerDirectives.SLOWPATH_PROBABILITY, isDead)) {
                seenDeadBranch.enter(node);
                throw Errors.createReferenceErrorNotDefined(local.getLocalName(bytecodeNode), node);
            }
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class CheckTDZValue {
        @Specialization
        public static int doInt(VirtualFrame frame, LocalAccessor local, int value,
                        @Bind Node node,
                        @Bind BytecodeNode bytecodeNode,
                        @Shared @Cached InlinedBranchProfile seenDeadBranch) {
            TemporalDeadZoneCheck.perform(frame, local, node, bytecodeNode, seenDeadBranch);
            return value;
        }

        @Specialization
        public static double doDouble(VirtualFrame frame, LocalAccessor local, double value,
                        @Bind Node node,
                        @Bind BytecodeNode bytecodeNode,
                        @Shared @Cached InlinedBranchProfile seenDeadBranch) {
            TemporalDeadZoneCheck.perform(frame, local, node, bytecodeNode, seenDeadBranch);
            return value;
        }

        @Specialization(replaces = {"doInt", "doDouble"})
        public static Object doObject(VirtualFrame frame, LocalAccessor local, Object value,
                        @Bind Node node,
                        @Bind BytecodeNode bytecodeNode,
                        @Shared @Cached InlinedBranchProfile seenDeadBranch) {
            TemporalDeadZoneCheck.perform(frame, local, node, bytecodeNode, seenDeadBranch);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    @ConstantOperand(type = Object.class, name = "identifier")
    public static final class ScopeTemporalDeadZoneCheck {
        @Specialization
        public static MaterializedFrame perform(int slot, Object identifier, MaterializedFrame frame,
                        @Bind Node node,
                        @Cached InlinedBranchProfile seenDeadBranch) {
            boolean isDead = frame.getTag(slot) == FrameSlotKind.Illegal.tag;
            if (CompilerDirectives.injectBranchProbability(CompilerDirectives.SLOWPATH_PROBABILITY, isDead)) {
                seenDeadBranch.enter(node);
                throw Errors.createReferenceErrorNotDefined(identifier, node);
            }
            return frame;
        }
    }

    @ImportStatic(JSConfig.class)
    @Operation
    public static final class Throw {
        @Specialization(guards = {"!context.isOptionNashornCompatibilityMode()"})
        public static void performJSError(JSErrorObject jsErrorObject,
                        @Bind JSContext context) {
            throw jsErrorObject.getException();
        }

        @Specialization(guards = {"context.isOptionNashornCompatibilityMode()"})
        public static void performJSErrorNashornCompat(JSErrorObject jsErrorObject,
                        @Bind JSContext context,
                        @Bind BytecodeNode bytecodeNode,
                        @Bind("$bytecodeIndex") int bci) {
            setLineAndColumnNumber(jsErrorObject, bytecodeNode, bci, context);
            throw jsErrorObject.getException();
        }

        @Fallback
        public static void perform(Object exceptionObject,
                        @Bind JSContext context,
                        @Bind Node node,
                        @Cached ErrorStackTraceLimitNode stackTraceLimitNode,
                        @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary interop) {
            // Try to (re)throw using InteropLibrary.
            if (interop.isException(exceptionObject)) {
                try {
                    interop.throwException(exceptionObject);
                } catch (UnsupportedMessageException e) {
                    throw Errors.createTypeErrorInteropException(exceptionObject, e, "throwException", node);
                }
            }
            throw UserScriptException.create(exceptionObject, node, stackTraceLimitNode.executeInt());
        }

        @TruffleBoundary
        private static void setLineAndColumnNumber(JSErrorObject jsobject, BytecodeNode bytecodeNode, int bci, JSContext context) {
            SourceSection sourceSection = bytecodeNode.getBytecodeLocation(bci).getSourceLocation();
            if (sourceSection != null) {
                JSError.setLineNumber(context, jsobject, sourceSection.getStartLine());
                JSError.setColumnNumber(context, jsobject, sourceSection.getStartColumn());
            }
        }
    }

    @Operation(tags = DebuggerTags.AlwaysHalt.class)
    public static final class Debugger {
        @Specialization
        public static Object doObject() {
            return Undefined.instance;
        }
    }

    @ImportStatic({JSAddSubNumericUnitNode.class})
    @Operation
    @ConstantOperand(type = boolean.class, name = "isAddition")
    @ConstantOperand(type = boolean.class, name = "truncate")
    public static final class AddSubNumericUnit {
        @Specialization(rewriteOn = ArithmeticException.class)
        static int doInt(boolean isAddition, boolean truncate, int a) {
            if (truncate) {
                return isAddition ? a + 1 : a - 1;
            } else {
                return isAddition ? Math.addExact(a, 1) : Math.subtractExact(a, 1);
            }
        }

        @Specialization(replaces = "doInt")
        static double doDouble(boolean isAddition, boolean truncate, double a) {
            return isAddition ? a + 1 : a - 1;
        }

        @Specialization
        static BigInt doBigInt(boolean isAddition, boolean truncate, BigInt a) {
            return isAddition ? a.add(BigInt.ONE) : a.subtract(BigInt.ONE);
        }

        // long etc could come via Interop
        @Specialization
        static double doJavaNumber(boolean isAddition, boolean truncate, Number a) {
            double doubleValue = JSRuntime.toDouble(a);
            return isAddition ? doubleValue + 1 : doubleValue - 1;
        }

        @InliningCutoff
        @Specialization
        static Object doOverloaded(boolean isAddition, boolean truncate, JSOverloadedOperatorsObject a,
                        @Cached("create(getOverloadedOperatorName(isAddition))") JSOverloadedUnaryNode overloadedOperatorNode) {
            return overloadedOperatorNode.execute(a);
        }
    }

    @ImportStatic({JSAddSubNumericUnitNode.class})
    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = boolean.class, name = "isAddition")
    @ConstantOperand(type = boolean.class, name = "isPostfix")
    public static final class LocalVarInc {
        @Specialization
        public static int doBoolean(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, boolean value,
                        @Bind BytecodeNode bytecode) {
            int oldValue = JSRuntime.booleanToNumber(value);
            int newValue = isAddition ? oldValue + 1 : oldValue - 1;
            local.setInt(bytecode, frame, newValue);
            return isPostfix ? oldValue : newValue;
        }

        @Specialization(rewriteOn = ArithmeticException.class)
        public static int doInt(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, int value,
                        @Bind BytecodeNode bytecode) {
            int newValue = isAddition ? Math.addExact(value, 1) : Math.subtractExact(value, 1);
            local.setInt(bytecode, frame, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization(replaces = "doInt")
        public static double doDouble(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, double value,
                        @Bind BytecodeNode bytecode) {
            double newValue = isAddition ? value + 1 : value - 1;
            local.setDouble(bytecode, frame, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization
        public static BigInt doBigInt(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, BigInt value,
                        @Bind BytecodeNode bytecode) {
            BigInt newValue = isAddition ? value.add(BigInt.ONE) : value.subtract(BigInt.ONE);
            local.setObject(bytecode, frame, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization
        public static Number doJavaNumber(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, Number value,
                        @Bind BytecodeNode bytecode) {
            double oldValue = JSRuntime.toDouble(value);
            double newValue = isAddition ? oldValue + 1 : oldValue - 1;
            local.setDouble(bytecode, frame, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization(replaces = {"doBoolean", "doInt", "doDouble", "doBigInt", "doJavaNumber"})
        public static Object doObject(VirtualFrame frame, LocalAccessor local, boolean isAddition, boolean isPostfix, Object value,
                        @Bind Node node,
                        @Bind BytecodeNode bytecode,
                        @Cached InlinedConditionProfile isNumberProfile,
                        @Cached InlinedConditionProfile isIntegerProfile,
                        @Cached InlinedConditionProfile isBigIntProfile,
                        @Cached InlinedConditionProfile isBoundaryProfile,
                        @Cached("createToNumericOperand()") JSToNumericNode toNumericOperand,
                        @Cached("create(getOverloadedOperatorName(isAddition))") JSOverloadedUnaryNode overloadedOperatorNode) {
            Object operand = toNumericOperand.execute(value);
            Object newValue = doAddSubNumericUnit(value, operand, isAddition, node, isNumberProfile, isIntegerProfile, isBigIntProfile, isBoundaryProfile, overloadedOperatorNode);
            local.setObject(bytecode, frame, newValue);
            return isPostfix ? operand : newValue;
        }
    }

    @ImportStatic(JSAddSubNumericUnitNode.class)
    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    @ConstantOperand(type = boolean.class, name = "isAddition")
    @ConstantOperand(type = boolean.class, name = "isPostfix")
    public static final class ScopeVarInc {
        @Specialization(guards = "acceptsIntKind(kind)", rewriteOn = ArithmeticException.class)
        public static int doInt(int slot, boolean isAddition, boolean isPostfix, MaterializedFrame frame, int value,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Int);
            int newValue = isAddition ? Math.addExact(value, 1) : Math.subtractExact(value, 1);
            frame.setInt(slot, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization(guards = "acceptsDoubleKind(kind)", replaces = "doInt")
        public static double doDouble(int slot, boolean isAddition, boolean isPostfix, MaterializedFrame frame, double value,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Double);
            double newValue = isAddition ? value + 1 : value - 1;
            frame.setDouble(slot, newValue);
            return isPostfix ? value : newValue;
        }

        @Specialization(guards = "acceptsLongKind(kind)", rewriteOn = ArithmeticException.class)
        public static SafeInteger doSafeInteger(int slot, boolean isAddition, boolean isPostfix, MaterializedFrame frame, SafeInteger value,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Long);
            SafeInteger newValue = isAddition ? value.incrementExact() : value.decrementExact();
            frame.setLong(slot, newValue.longValue());
            return isPostfix ? value : newValue;
        }

        @Specialization(guards = "acceptsDoubleKind(kind)", replaces = "doSafeInteger")
        public static double doSafeIntegerToDouble(int slot, boolean isAddition, boolean isPostfix, MaterializedFrame frame, SafeInteger value,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Double);
            double oldValue = value.longValue();
            double newValue = isAddition ? oldValue + 1 : oldValue - 1;
            frame.setDouble(slot, newValue);
            return isPostfix ? oldValue : newValue;
        }

        @Specialization(replaces = {"doInt", "doDouble", "doSafeInteger", "doSafeIntegerToDouble"})
        public static Object doObject(int slot, boolean isAddition, boolean isPostfix, MaterializedFrame frame, Object value,
                        @Bind Node node,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Cached InlinedConditionProfile isNumberProfile,
                        @Cached InlinedConditionProfile isIntegerProfile,
                        @Cached InlinedConditionProfile isBigIntProfile,
                        @Cached InlinedConditionProfile isBoundaryProfile,
                        @Cached("createToNumericOperand()") JSToNumericNode toNumericOperand,
                        @Cached("create(getOverloadedOperatorName(isAddition))") JSOverloadedUnaryNode overloadedOperatorNode) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Object);
            Object operand = toNumericOperand.execute(value);
            Object newValue = doAddSubNumericUnit(value, operand, isAddition, node, isNumberProfile, isIntegerProfile, isBigIntProfile, isBoundaryProfile, overloadedOperatorNode);
            frame.setObject(slot, newValue);
            return isPostfix ? operand : newValue;
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "shiftValue")
    @ConstantOperand(type = int.class, name = "rightValue")
    public static final class UnsignedRightShiftConst {
        @Specialization
        public static int perform(int shiftValue, int rightValue, Object value,
                        @Cached("create(shiftValue, rightValue)") JSUnsignedRightShiftConstantNode shiftNode) {
            return shiftNode.executeInt(value);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "rightValue")
    public static final class UnsignedRightShift0 {
        @Specialization
        public static Object perform(int rightValue, Object value,
                        @Cached("create(true, rightValue)") JSToUInt32Node toUInt32Node) {
            return toUInt32Node.execute(value);
        }
    }

    @Operation
    @ConstantOperand(type = TruffleString.class, name = "typeName")
    public static final class TypeofEquals {
        @Specialization
        public static boolean perform(TruffleString typeName, Object a,
                        @Cached(parameters = {"typeName"}) JSTypeofIdenticalNode op) {
            return op.executeBoolean(a);
        }
    }

    @Operation
    public static final class ToNumeric {
        @Specialization
        public static Object perform(Object a,
                        @Cached("createToNumericOperand()") JSToNumericNode op) {
            return op.execute(a);
        }

        @NeverDefault
        static JSToNumericNode createToNumericOperand() {
            return JSToNumericNode.createToNumericOperand();
        }
    }

    @Operation
    public static final class ToString {
        @Specialization
        public static Object perform(Object a,
                        @Cached JSToStringNode op) {
            return op.executeString(a);
        }
    }

    @Operation
    public static final class NamedEvaluation {
        @Specialization
        public static Object perform(Object value, Object name,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            setFunctionNameNode.execute(value, name);
            return value;
        }
    }

    @Operation
    public static final class RequireObjectCoercible {
        @Specialization
        public static Object perform(Object a,
                        @Cached RequireObjectCoercibleNode op) {
            return op.execute(a);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = boolean.class, name = "captureFunctionFrame")
    @ConstantOperand(type = boolean.class, name = "hasParentBlock")
    @ConstantOperand(type = boolean.class, name = "functionBlock")
    @ConstantOperand(type = FrameDescriptor.class)
    @ConstantOperand(type = int.class, name = "parentSlot")
    public static final class PushBlockScopeFrame {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor blockScopeSlot, boolean captureFunctionFrame, boolean hasParentBlock, boolean functionBlock,
                        FrameDescriptor frameDescriptor, int parentSlot,
                        @Bind BytecodeNode bytecode) {
            Object parentScopeFrame = blockScopeSlot.getObject(bytecode, frame);
            if (captureFunctionFrame) {
                assert parentScopeFrame == Undefined.instance;
                parentScopeFrame = frame.materialize();
            }
            Object[] arguments;
            if (hasParentBlock) {
                arguments = JSFrameUtil.castMaterializedFrame(parentScopeFrame).getArguments();
            } else {
                assert parentScopeFrame == Undefined.instance || captureFunctionFrame;
                arguments = JSArguments.createZeroArg(Undefined.instance, JSFrameUtil.getFunctionObjectNoCast(frame));
            }
            MaterializedFrame scopeFrame = Truffle.getRuntime().createVirtualFrame(arguments, frameDescriptor).materialize();
            scopeFrame.setObject(parentSlot, parentScopeFrame);
            blockScopeSlot.setObject(bytecode, frame, scopeFrame);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = boolean.class, name = "captureFunctionFrame")
    @ConstantOperand(type = FrameDescriptor.class)
    @ConstantOperand(type = int.class, name = "parentSlot")
    public static final class PopBlockScopeFrame {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor blockScopeSlot, boolean captureFunctionFrame, FrameDescriptor frameDescriptor, int parentSlot,
                        @Bind BytecodeNode bytecode) {
            MaterializedFrame blockScopeFrame = JSFrameUtil.castMaterializedFrame(blockScopeSlot.getObject(bytecode, frame));
            assert blockScopeFrame.getFrameDescriptor() == frameDescriptor : blockScopeFrame.getFrameDescriptor();
            Object parentScopeFrame = blockScopeFrame.getObject(parentSlot);
            if (captureFunctionFrame) {
                assert ((Frame) parentScopeFrame).getFrameDescriptor() == frame.getFrameDescriptor();
                // Avoid self reference
                parentScopeFrame = Undefined.instance;
            }
            blockScopeSlot.setObject(bytecode, frame, parentScopeFrame);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = FrameDescriptor.class)
    public static final class CopyIterationScope {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor blockScopeSlot, FrameDescriptor frameDescriptor,
                        @Bind BytecodeNode bytecode) {
            MaterializedFrame prevFrame = JSFrameUtil.castMaterializedFrame(blockScopeSlot.getObject(bytecode, frame));
            MaterializedFrame nextFrame = Truffle.getRuntime().createVirtualFrame(prevFrame.getArguments(), frameDescriptor).materialize();
            assert prevFrame.getFrameDescriptor() == frameDescriptor;
            assert nextFrame.getFrameDescriptor() == frameDescriptor;
            copyParentSlot(nextFrame, prevFrame);
            copySlots(nextFrame, prevFrame, frameDescriptor);
            blockScopeSlot.setObject(bytecode, frame, nextFrame);
        }

        private static void copyParentSlot(MaterializedFrame nextFrame, MaterializedFrame prevFrame) {
            nextFrame.setObject(ScopeFrameNode.PARENT_SCOPE_SLOT_INDEX, prevFrame.getObject(ScopeFrameNode.PARENT_SCOPE_SLOT_INDEX));
        }

        private static void copySlots(MaterializedFrame nextFrame, MaterializedFrame prevFrame, FrameDescriptor frameDescriptor) {
            prevFrame.copyTo(0, nextFrame, 0, frameDescriptor.getNumberOfSlots());
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    @ConstantOperand(type = FrameDescriptor.class)
    public static final class ExitIterationScope {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor blockScopeSlot, FrameDescriptor frameDescriptor, Object prevFrameObj,
                        @Bind BytecodeNode bytecode) {
            MaterializedFrame prevFrame = JSFrameUtil.castMaterializedFrame(prevFrameObj);
            MaterializedFrame currFrame = JSFrameUtil.castMaterializedFrame(blockScopeSlot.getObject(bytecode, frame));
            currFrame.copyTo(1, prevFrame, 1, frameDescriptor.getNumberOfSlots() - 1);
            blockScopeSlot.setObject(bytecode, frame, prevFrame);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class RestoreIterationScope {
        @Specialization
        public static void perform(VirtualFrame frame, LocalAccessor blockScopeSlot, Object prevFrameObj,
                        @Bind BytecodeNode bytecode) {
            MaterializedFrame prevFrame = JSFrameUtil.castMaterializedFrame(prevFrameObj);
            blockScopeSlot.setObject(bytecode, frame, prevFrame);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "frameLevel")
    public static final class GetEnclosingFunctionScope {
        @ExplodeLoop
        @Specialization
        public static Object perform(VirtualFrame frame, int frameLevel) {
            MaterializedFrame retFrame = JSFrameUtil.castMaterializedFrame(JSFrameUtil.getParentFrame(frame));
            int level = frameLevel;
            if (level > 1) {
                for (int i = 1; i < level; i++) {
                    retFrame = JSFrameUtil.castMaterializedFrame(JSFrameUtil.getParentFrame(retFrame));
                }
            }
            return retFrame;
        }
    }

    @ImportStatic(FrameSlotKind.class)
    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    public static final class GetScopeLocal {
        @Specialization(guards = "frame.isBoolean(slot)")
        public static boolean doBoolean(int slot, MaterializedFrame frame) {
            return frame.getBoolean(slot);
        }

        @Specialization(guards = "frame.isInt(slot)")
        public static int doInt(int slot, MaterializedFrame frame) {
            return frame.getInt(slot);
        }

        @Specialization(guards = "frame.isDouble(slot) || frame.isInt(slot)")
        public static double doDouble(int slot, MaterializedFrame frame) {
            return frame.isInt(slot) ? frame.getInt(slot) : frame.getDouble(slot);
        }

        @Specialization(guards = "frame.isObject(slot)")
        public static Object doObject(int slot, MaterializedFrame frame) {
            return frame.getObject(slot);
        }

        @Specialization(guards = "frame.isLong(slot)")
        public static SafeInteger doSafeInteger(int slot, MaterializedFrame frame) {
            return SafeInteger.valueOf(frame.getLong(slot));
        }

        @Specialization(guards = "frame.getTag(slot) == Illegal.tag")
        public static Object doIllegal(int slot, MaterializedFrame frame) {
            return frame.getValue(slot);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    public static final class SetScopeLocal {
        @Specialization(guards = "acceptsBooleanKind(kind)")
        public static void doBoolean(int slot, boolean value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Boolean);
            frame.setBoolean(slot, value);
        }

        @Specialization(guards = "acceptsDoubleKind(kind)")
        public static void doInteger(int slot, int value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            checkScopeFrameDescriptor(frame, descriptor);
            if (kind == FrameSlotKind.Illegal) {
                setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Int);
                frame.setInt(slot, value);
            } else if (kind == FrameSlotKind.Int) {
                frame.setInt(slot, value);
            } else if (kind == FrameSlotKind.Long) {
                frame.setLong(slot, value);
            } else {
                assert kind == FrameSlotKind.Double;
                frame.setDouble(slot, value);
            }
        }

        @Specialization(guards = "acceptsLongKind(kind)")
        public static void doSafeInteger(int slot, SafeInteger value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Long);
            frame.setLong(slot, value.longValue());
        }

        @Specialization
        public static void doLong(int slot, long value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Object);
            frame.setObject(slot, value);
        }

        @Specialization(guards = "acceptsDoubleKind(kind)", replaces = {"doInteger", "doSafeInteger"})
        public static void doDouble(int slot, double value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Double);
            frame.setDouble(slot, value);
        }

        @Specialization(replaces = {"doBoolean", "doInteger", "doSafeInteger", "doLong", "doDouble"})
        public static void doObject(int slot, Object value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Object);
            frame.setObject(slot, value);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "slot")
    public static final class TeeScopeLocal {
        @Specialization(guards = "acceptsBooleanKind(kind)")
        public static boolean doBoolean(int slot, boolean value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Boolean);
            frame.setBoolean(slot, value);
            return value;
        }

        @Specialization(guards = "acceptsDoubleKind(kind)")
        public static int doInteger(int slot, int value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            checkScopeFrameDescriptor(frame, descriptor);
            if (kind == FrameSlotKind.Illegal) {
                setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Int);
                frame.setInt(slot, value);
            } else if (kind == FrameSlotKind.Int) {
                frame.setInt(slot, value);
            } else if (kind == FrameSlotKind.Long) {
                frame.setLong(slot, value);
            } else {
                assert kind == FrameSlotKind.Double;
                frame.setDouble(slot, value);
            }
            return value;
        }

        @Specialization(guards = "acceptsLongKind(kind)")
        public static SafeInteger doSafeInteger(int slot, SafeInteger value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Long);
            frame.setLong(slot, value.longValue());
            return value;
        }

        @Specialization
        public static long doLong(int slot, long value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Object);
            frame.setObject(slot, value);
            return value;
        }

        @Specialization(guards = "acceptsDoubleKind(kind)", replaces = {"doInteger", "doSafeInteger"})
        public static double doDouble(int slot, double value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor,
                        @Bind("getScopeFrameSlotKind(descriptor, slot)") FrameSlotKind kind) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Double);
            frame.setDouble(slot, value);
            return value;
        }

        @Specialization(replaces = {"doBoolean", "doInteger", "doSafeInteger", "doLong", "doDouble"})
        public static Object doObject(int slot, Object value, MaterializedFrame frame,
                        @Shared @Cached("frame.getFrameDescriptor()") FrameDescriptor descriptor) {
            setScopeFrameSlotKind(frame, descriptor, slot, FrameSlotKind.Object);
            frame.setObject(slot, value);
            return value;
        }
    }

    @Operation
    public static final class GetIterator {
        @Specialization
        public static Object perform(Object iteratedObject,
                        @Bind Node node,
                        @Cached(inline = true) GetIteratorNode getIterator) {
            return getIterator.execute(node, iteratedObject);
        }
    }

    @Operation
    public static final class GetAsyncIterator {
        @Specialization
        public static Object perform(Object iteratedObject,
                        @Cached("create()") GetAsyncIteratorNode getAsyncIterator) {
            return getAsyncIterator.execute(iteratedObject);
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "enumerateValues")
    public static final class Enumerate {
        @Specialization
        public static Object perform(boolean values, Object iteratedObject,
                        @Cached("create($rootNode.getJSContext(), values, false)") EnumerateNode enumerateNode) {
            return enumerateNode.execute(iteratedObject);
        }
    }

    @Operation
    public static final class IteratorIsDone {
        @Specialization
        public static Object perform(IteratorRecord iteratorRecord) {
            return iteratorRecord.isDone();
        }
    }

    @Operation
    public static final class IteratorGetObject {
        @Specialization
        public static Object perform(IteratorRecord iteratorRecord) {
            return iteratorRecord.getIterator();
        }
    }

    @Operation
    public static final class IteratorComplete {
        @Specialization
        public static Object perform(Object iteratorResult,
                        @Cached IteratorCompleteNode iteratorComplete) {
            return iteratorComplete.execute(iteratorResult);
        }
    }

    @Operation
    public static final class IteratorValue {
        @Specialization
        public static Object perform(Object iteratorResult,
                        @Cached IteratorValueNode iteratorValue) {
            return iteratorValue.execute(iteratorResult);
        }
    }

    @Operation
    public static final class IteratorNext {
        @Specialization
        public static Object perform(IteratorRecord iteratorRecord,
                        @Cached IteratorNextNode iteratorNext) {
            return iteratorNext.execute(iteratorRecord);
        }
    }

    @Operation
    @ConstantOperand(type = LocalAccessor.class)
    public static final class ForOfNext {
        @Specialization
        public static boolean perform(VirtualFrame frame, LocalAccessor nextValueLocal, IteratorRecord iteratorRecord, Object nextResult,
                        @Bind BytecodeNode bytecode,
                        @Cached IteratorCompleteNode iteratorComplete,
                        @Cached IteratorValueNode iteratorValue) {
            boolean done = iteratorComplete.execute(nextResult);
            if (done) {
                iteratorRecord.setDone(true);
                return false;
            }
            nextValueLocal.setObject(bytecode, frame, iteratorValue.execute(nextResult));
            return true;
        }
    }

    @Operation
    public static final class IteratorNextWithValue {
        @Specialization
        public static Object perform(IteratorRecord iteratorRecord, Object value,
                        @Cached IteratorNextNode iteratorNext) {
            return iteratorNext.execute(iteratorRecord, value);
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "readValue")
    public static final class IteratorGetNextValue {
        @Specialization
        public static Object perform(boolean readValue, IteratorRecord iteratorRecord, Object doneResult,
                        @Cached IteratorNextNode iteratorNext,
                        @Cached IteratorCompleteNode iteratorComplete,
                        @Cached IteratorValueNode iteratorValue) {
            try {
                Object result = iteratorNext.execute(iteratorRecord);
                boolean done = iteratorComplete.execute(result);
                if (!done) {
                    return readValue ? iteratorValue.execute(result) : Undefined.instance;
                }
                iteratorRecord.setDone(true);
                return doneResult;
            } catch (Exception ex) {
                iteratorRecord.setDone(true);
                throw ex;
            }
        }
    }

    @Operation
    public static final class IteratorToArray {
        @Specialization
        public static Object perform(VirtualFrame frame, IteratorRecord iteratorRecord,
                        @Cached(parameters = {"$rootNode.getJSContext()"}) IteratorToArrayNode iteratorToArray) {
            return iteratorToArray.execute(frame, iteratorRecord);
        }
    }

    @Operation
    @ConstantOperand(type = ModuleRequest.class)
    public static final class ResolveStarImport {
        @Specialization
        public static Object doResolve(ModuleRequest moduleRequest, JSModuleRecord referrer,
                        @Cached("create($rootNode.getJSContext(), moduleRequest)") ResolveStarImportNode resolveStarImportNode) {
            return resolveStarImportNode.execute(referrer, moduleRequest);
        }
    }

    @Operation
    @ConstantOperand(type = ModuleRequest.class)
    @ConstantOperand(type = TruffleString.class, name = "importName")
    public static final class ResolveNamedImport {
        @Specialization
        public static Object doResolve(ModuleRequest moduleRequest, TruffleString importName, JSModuleRecord referrer,
                        @Cached("create($rootNode.getJSContext(), moduleRequest, importName)") ResolveNamedImportNode resolveNamedImportNode) {
            return resolveNamedImportNode.execute(referrer, moduleRequest, importName);
        }
    }

    @Operation
    @ConstantOperand(type = ImportPhase.class)
    @ConstantOperand(type = ScriptOrModule.class)
    public static final class ImportCall {
        @Specialization
        public static Object doImport(ImportPhase phase, ScriptOrModule activeScriptOrModule, Object specifier, Object options,
                        @Cached("createImportCallNode($rootNode.getJSContext(), phase, activeScriptOrModule)") ImportCallNode importCallNode) {
            return importCallNode.executeEvaluated(specifier, options);
        }

        @NeverDefault
        protected static ImportCallNode createImportCallNode(JSContext context, ImportPhase phase, ScriptOrModule activeScriptOrModule) {
            return ImportCallNode.create(context, phase, null, null, activeScriptOrModule);
        }
    }

    @Operation
    @ConstantOperand(type = ModuleRequest.class)
    public static final class ResolveSourceImport {
        @Specialization
        public static Object doResolve(ModuleRequest moduleRequest, JSModuleRecord referrer,
                        @Cached("create($rootNode.getJSContext(), moduleRequest)") ResolveSourceImportNode resolveSourceImportNode) {
            return resolveSourceImportNode.execute(referrer, moduleRequest);
        }
    }

    @Operation
    public static final class SetModuleEnvironment {
        @Specialization
        public static void doResolve(VirtualFrame frame, Object blockScopeFrame) {
            JSModuleRecord moduleRecord = (JSModuleRecord) JSArguments.getUserArgument(frame.getArguments(), 0);
            assert moduleRecord.getEnvironment() == null;
            moduleRecord.setEnvironment(JSFrameUtil.castMaterializedFrame(blockScopeFrame));
        }
    }

    @Operation
    public static final class GetModuleEnvironment {
        @Specialization
        public static MaterializedFrame doGet(VirtualFrame frame) {
            JSModuleRecord moduleRecord = (JSModuleRecord) JSArguments.getUserArgument(frame.getArguments(), 0);
            return JSFrameUtil.castMaterializedFrame(moduleRecord.getEnvironment());
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "abrupt")
    public static final class IteratorClose {
        @Specialization
        public static void perform(boolean abrupt, IteratorRecord iteratorRecord,
                        @Cached(parameters = {"$rootNode.getJSContext()"}) IteratorCloseNode iteratorClose) {
            if (abrupt) {
                iteratorClose.executeAbrupt(iteratorRecord);
            } else {
                iteratorClose.executeVoid(iteratorRecord);
            }
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "doThrow")
    @ConstantOperand(type = Object.class, name = "name")
    public static final class WriteConstantVariable {
        @Specialization
        public static Object perform(boolean doThrow, Object name, Object value,
                        @Bind Node node) {
            if (doThrow) {
                throw Errors.createTypeErrorConstReassignment(name, node);
            }
            return value;
        }
    }

    @Operation
    public static final class CreateObject {
        @Specialization
        public static Object perform(
                        @Cached(parameters = "$rootNode.getJSContext()") CreateObjectNode createObject) {
            return createObject.execute(JSRealm.get(createObject));
        }
    }

    @Operation
    public static final class CheckClassHeritagePrototype {
        @Specialization
        public static Object doIt(Object prototype,
                        @Bind Node node,
                        @Cached IsObjectNode isObjectNode,
                        @Cached InlinedBranchProfile errorBranch) {
            if (prototype == Null.instance || isObjectNode.executeBoolean(prototype)) {
                return prototype;
            }
            errorBranch.enter(node);
            throw Errors.createTypeError("protoParent is neither Object nor Null", node);
        }
    }

    @ImportStatic(CreateObjectNode.class)
    @Operation
    public static final class CreateObjectWithPrototype {
        @Specialization
        public static Object perform(Object prototype,
                        @Cached("createOrdinaryWithPrototype($rootNode.getJSContext())") CreateObjectNode.CreateObjectWithPrototypeNode createObject) {
            return createObject.executeWithPrototype(JSRealm.get(createObject), prototype);
        }
    }

    @Operation
    public static final class RestObject {
        @Specialization
        public static Object perform(Object source,
                        @Cached(parameters = "$rootNode.getJSContext()") CreateObjectNode createObject,
                        @Cached(parameters = "$rootNode.getJSContext()") CopyDataPropertiesNode copyDataProperties,
                        @Cached JSToObjectNode toObjectNode) {
            JSObject restObj = createObject.execute(JSRealm.get(createObject));
            Object from = toCopyDataPropertiesSource(source, toObjectNode);
            if (from != null) {
                copyDataProperties.execute(restObj, from);
            }
            return restObj;
        }
    }

    @Operation
    public static final class CopyDataProperties {
        @Specialization
        public static void perform(Object source, Object target,
                        @Cached(parameters = "$rootNode.getJSContext()") CopyDataPropertiesNode copyDataProperties,
                        @Cached JSToObjectNode toObjectNode) {
            Object from = toCopyDataPropertiesSource(source, toObjectNode);
            if (from != null) {
                copyDataProperties.execute(target, from);
            }
        }
    }

    @Operation
    public static final class RestObjectExcluded {
        @Specialization
        public static Object perform(Object source, Object excluded,
                        @Bind JSContext context,
                        @Cached(parameters = "$rootNode.getJSContext()") CreateObjectNode createObject,
                        @Cached(parameters = "$rootNode.getJSContext()") CopyDataPropertiesNode copyDataProperties,
                        @Cached JSToObjectNode toObjectNode,
                        @Cached JSToObjectArrayNode toObjectArray) {
            JSObject restObj = createObject.execute(JSRealm.get(createObject));
            Object from = toCopyDataPropertiesSource(source, toObjectNode);
            if (from != null) {
                copyDataProperties.execute(restObj, from, toObjectArray.executeObjectArray(excluded, context.getLanguageOptions().maxApplyArgumentLength()));
            }
            return restObj;
        }
    }

    @Operation
    public static final class GetPrototype {
        @Specialization
        public static Object doIt(Object object,
                        @Cached GetPrototypeNode getPrototype) {
            return getPrototype.execute(object);
        }
    }

    @Operation
    public static final class LoadObjectPrototype {
        @Specialization
        public static Object doIt(
                        @Bind Node node) {
            return JSRealm.get(node).getObjectPrototype();
        }
    }

    @Operation
    public static final class LoadFunctionPrototype {
        @Specialization
        public static Object doIt(
                        @Bind Node node) {
            return JSRealm.get(node).getFunctionPrototype();
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "length")
    public static final class NewClassElementList {
        @Specialization
        public static ClassElementDefinitionRecord[] doIt(int length) {
            return new ClassElementDefinitionRecord[length];
        }
    }

    @Operation
    public static final class NewSimpleArrayList {
        @Specialization
        public static SimpleArrayList<?> doIt() {
            return SimpleArrayList.createEmpty();
        }
    }

    @Operation
    public static final class DecoratorListEvaluation {
        @Specialization
        public static Object[] doIt(@Variadic Object[] values) {
            Object[] decorators = new Object[values.length];
            for (int i = 0; i < values.length; i++) {
                decorators[values.length - i - 1] = values[i];
            }
            return decorators;
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    @ConstantOperand(type = boolean.class, name = "isStatic")
    public static final class ApplyElementDecorators {
        @Specialization
        public static void doIt(VirtualFrame frame, int i, boolean isStatic, ClassElementDefinitionRecord[] elements, Object homeObject, SimpleArrayList<?> extraInitializers,
                        @Cached("create($rootNode.getJSContext(), isStatic)") ApplyDecoratorsToElementDefinition applyDecorators) {
            applyDecorators.executeDecorator(frame, (JSDynamicObject) homeObject, elements[i], asObjectList(extraInitializers));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    @ConstantOperand(type = boolean.class, name = "isStatic")
    public static final class ApplyPrivateElementDecorators {
        @Specialization
        public static void doIt(VirtualFrame frame, int i, boolean isStatic, ClassElementDefinitionRecord[] elements, Object homeObject, Object privateBrand, SimpleArrayList<?> extraInitializers,
                        @Cached("createForPrivateElement($rootNode.getJSContext(), isStatic)") ApplyDecoratorsToElementDefinition applyDecorators) {
            ClassElementDefinitionRecord record = elements[i];
            if (record.isMethod() || record.isAccessor() || record.isAutoAccessor()) {
                record.setDecoratorPrivateBrand(privateBrand);
            }
            applyDecorators.executeDecorator(frame, (JSDynamicObject) homeObject, record, asObjectList(extraInitializers));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassElementValue {
        @Specialization
        public static Object doIt(int i, ClassElementDefinitionRecord[] elements) {
            return elements[i].getValue();
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassElementAccessor {
        @Specialization
        public static Accessor doIt(int i, Object previous, ClassElementDefinitionRecord[] elements) {
            ClassElementDefinitionRecord element = elements[i];
            Object getter = element.getGetter();
            Object setter = element.getSetter();
            if (previous instanceof Accessor previousAccessor) {
                getter = getter == null ? previousAccessor.getGetter() : getter;
                setter = setter == null ? previousAccessor.getSetter() : setter;
            }
            return new Accessor(getter, setter);
        }
    }

    @Operation
    public static final class ApplyClassDecorators {
        @Specialization
        public static Object doIt(Object className, Object constructor, Object decorators, SimpleArrayList<?> extraInitializers,
                        @Cached("create($rootNode.getJSContext())") ApplyDecoratorsToClassDefinitionNode applyDecorators) {
            return applyDecorators.executeDecorators(className, (JSObject) constructor, (Object[]) decorators, asObjectList(extraInitializers));
        }
    }

    @Operation
    public static final class SimpleArrayListToArray {
        @Specialization
        public static Object[] doIt(SimpleArrayList<?> list) {
            return list.toArray();
        }
    }

    @Operation
    public static final class RunInitializers {
        @Specialization
        public static void doIt(Object target, SimpleArrayList<?> initializers,
                        @Cached("createCall()") JSFunctionCallNode callNode) {
            for (Object initializer : initializers.toArray()) {
                callNode.executeCall(JSArguments.createZeroArg(target, initializer));
            }
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassStaticBlock {
        @Specialization
        public static void doIt(int i, ClassElementDefinitionRecord[] staticElements, Object staticInitializer) {
            staticElements[i] = ClassElementDefinitionRecord.createStaticBlock(staticInitializer);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    @ConstantOperand(type = boolean.class, name = "anonymousFunctionDefinition")
    public static final class ClassField {
        @Specialization
        public static void doIt(int i, boolean anonymousFunctionDefinition, ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName, Object initializer) {
            elements[i] = ClassElementDefinitionRecord.createPublicField(classElementName, initializer, anonymousFunctionDefinition, decoratorsOrNull(decorators));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassPrivateField {
        @Specialization
        public static void doIt(int i, ClassElementDefinitionRecord[] elements, HiddenKey privateName, Object decorators, Object initializer) {
            elements[i] = ClassElementDefinitionRecord.createPrivateField(privateName, initializer, decoratorsOrNull(decorators));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    @ConstantOperand(type = boolean.class, name = "setFunctionName")
    public static final class ClassMethod {
        @Specialization(guards = "!setFunctionName")
        public static void doUnnamed(int i, @SuppressWarnings("unused") boolean setFunctionName, ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName, Object method) {
            elements[i] = ClassElementDefinitionRecord.createPublicMethod(classElementName, method, false, decoratorsOrNull(decorators));
        }

        @Specialization(guards = "setFunctionName")
        public static void doNamed(int i, boolean setFunctionName, ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName, Object method,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            setFunctionNameNode.execute(method, classElementName);
            elements[i] = ClassElementDefinitionRecord.createPublicMethod(classElementName, method, false, decoratorsOrNull(decorators));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassAutoAccessor {
        @Specialization
        public static void doIt(int i, ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName, Object initializer,
                        @Bind JSRealm realm,
                        @Cached DynamicObject.PutNode backingStorageMagicSetNode,
                        @Cached("createAutoAccessorGetterFunctionData($rootNode.getJSContext())") JSFunctionData getterFunctionData,
                        @Cached("createAutoAccessorSetterFunctionData($rootNode.getJSContext())") JSFunctionData setterFunctionData) {
            elements[i] = ObjectLiteralNode.createPublicAutoAccessor(realm, classElementName, initializer,
                            backingStorageMagicSetNode, getterFunctionData, setterFunctionData, decoratorsOrNull(decorators));
        }

        @NeverDefault
        static JSFunctionData createAutoAccessorGetterFunctionData(JSContext context) {
            return ObjectLiteralNode.createAutoAccessorGetterFunctionData(context);
        }

        @NeverDefault
        static JSFunctionData createAutoAccessorSetterFunctionData(JSContext context) {
            return ObjectLiteralNode.createAutoAccessorSetterFunctionData(context);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassPrivateAutoAccessor {
        @Specialization
        public static Accessor doIt(int i, ClassElementDefinitionRecord[] elements, Object privateName, HiddenKey backingStorageKey, Object decorators, Object initializer,
                        @Bind JSRealm realm,
                        @Cached DynamicObject.PutNode backingStorageMagicSetNode,
                        @Cached("createAutoAccessorGetterFunctionData($rootNode.getJSContext())") JSFunctionData getterFunctionData,
                        @Cached("createAutoAccessorSetterFunctionData($rootNode.getJSContext())") JSFunctionData setterFunctionData) {
            ClassElementDefinitionRecord element = ObjectLiteralNode.createPrivateAutoAccessor(realm, privateName, backingStorageKey, initializer,
                            backingStorageMagicSetNode, getterFunctionData, setterFunctionData, decoratorsOrNull(decorators));
            elements[i] = element;
            return new Accessor(element.getGetter(), element.getSetter());
        }

        @NeverDefault
        static JSFunctionData createAutoAccessorGetterFunctionData(JSContext context) {
            return ObjectLiteralNode.createAutoAccessorGetterFunctionData(context);
        }

        @NeverDefault
        static JSFunctionData createAutoAccessorSetterFunctionData(JSContext context) {
            return ObjectLiteralNode.createAutoAccessorSetterFunctionData(context);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassPrivateMethod {
        @Specialization
        public static void doIt(int i, ClassElementDefinitionRecord[] elements, Object privateName, Object decorators, Object method) {
            elements[i] = ClassElementDefinitionRecord.createPrivateMethod(privateName, method, decoratorsOrNull(decorators));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    @ConstantOperand(type = boolean.class, name = "setGetterFunctionName")
    @ConstantOperand(type = boolean.class, name = "setSetterFunctionName")
    public static final class ClassAccessor {
        @Specialization(guards = {"!setGetterFunctionName", "!setSetterFunctionName"})
        public static void doUnnamed(int i, @SuppressWarnings("unused") boolean setGetterFunctionName, @SuppressWarnings("unused") boolean setSetterFunctionName,
                        ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName, Object getter, Object setter) {
            if (getter == Undefined.instance) {
                elements[i] = ClassElementDefinitionRecord.createPublicSetter(classElementName, setter, false, decoratorsOrNull(decorators));
            } else if (setter == Undefined.instance) {
                elements[i] = ClassElementDefinitionRecord.createPublicGetter(classElementName, getter, false, decoratorsOrNull(decorators));
            } else {
                elements[i] = ClassElementDefinitionRecord.createPublicAccessor(classElementName, getter, setter, false, decoratorsOrNull(decorators));
            }
        }

        @Specialization(guards = "setGetterFunctionName || setSetterFunctionName")
        public static void doNamed(int i, boolean setGetterFunctionName, boolean setSetterFunctionName, ClassElementDefinitionRecord[] elements, Object decorators, Object classElementName,
                        Object getter, Object setter,
                        @Cached SetFunctionNameNode setFunctionNameNode) {
            if (getter == Undefined.instance) {
                if (setSetterFunctionName) {
                    setFunctionNameNode.execute(setter, classElementName, Strings.SET);
                }
                elements[i] = ClassElementDefinitionRecord.createPublicSetter(classElementName, setter, false, decoratorsOrNull(decorators));
            } else if (setter == Undefined.instance) {
                if (setGetterFunctionName) {
                    setFunctionNameNode.execute(getter, classElementName, Strings.GET);
                }
                elements[i] = ClassElementDefinitionRecord.createPublicGetter(classElementName, getter, false, decoratorsOrNull(decorators));
            } else {
                if (setGetterFunctionName) {
                    setFunctionNameNode.execute(getter, classElementName, Strings.GET);
                }
                if (setSetterFunctionName) {
                    setFunctionNameNode.execute(setter, classElementName, Strings.SET);
                }
                elements[i] = ClassElementDefinitionRecord.createPublicAccessor(classElementName, getter, setter, false, decoratorsOrNull(decorators));
            }
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class ClassPrivateAccessor {
        @Specialization
        public static Accessor doIt(int i, ClassElementDefinitionRecord[] elements, Object previous, Object classElementName, Object decorators, Object getter, Object setter) {
            ClassElementDefinitionRecord element;
            if (getter == Undefined.instance) {
                element = ClassElementDefinitionRecord.createPrivateSetter(classElementName, setter, decoratorsOrNull(decorators));
            } else if (setter == Undefined.instance) {
                element = ClassElementDefinitionRecord.createPrivateGetter(classElementName, getter, decoratorsOrNull(decorators));
            } else {
                element = ClassElementDefinitionRecord.createPrivateAccessor(classElementName, getter, setter, decoratorsOrNull(decorators));
            }
            elements[i] = element;
            Object mergedGetter = element.getGetter();
            Object mergedSetter = element.getSetter();
            if (previous instanceof Accessor previousAccessor) {
                mergedGetter = mergedGetter == null ? previousAccessor.getGetter() : mergedGetter;
                mergedSetter = mergedSetter == null ? previousAccessor.getSetter() : mergedSetter;
            }
            return new Accessor(mergedGetter, mergedSetter);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "elementIndex")
    public static final class DefineClassElement {
        @Specialization
        public static void doIt(int i, ClassElementDefinitionRecord[] elements, Object homeObject) {
            ClassElementDefinitionRecord element = elements[i];
            Object key = element.getKey();
            if (element.isMethod()) {
                JSRuntime.definePropertyOrThrow((JSDynamicObject) homeObject, key, PropertyDescriptor.createData(element.getValue(), JSAttributes.getDefaultNotEnumerable()));
            } else if (element.isAccessor() || element.isAutoAccessor()) {
                JSRuntime.definePropertyOrThrow((JSDynamicObject) homeObject, key,
                                PropertyDescriptor.createAccessor(element.getGetter(), element.getSetter(), JSAttributes.fromConfigurableEnumerable(true, false)));
            }
        }
    }

    @Operation
    public static final class SetClassPrototype {
        @Specialization
        public static Object doIt(Object constructor, Object prototype) {
            JSFunction.setClassPrototype((JSFunctionObject) constructor, prototype);
            return constructor;
        }
    }

    @Operation
    public static final class DefineClassConstructor {
        @Specialization
        public static Object doIt(Object prototype, Object constructor) {
            JSRuntime.definePropertyOrThrow((JSDynamicObject) prototype, JSObject.CONSTRUCTOR, PropertyDescriptor.createData(constructor, JSAttributes.configurableNotEnumerableWritable()));
            return prototype;
        }
    }

    @ImportStatic(JSFunction.class)
    @Operation
    public static final class MakeMethod {
        @Specialization
        public static Object doIt(Object function, Object homeObject,
                        @Cached("createSetHidden(HOME_OBJECT_ID, $rootNode.getJSContext())") PropertySetNode makeMethod) {
            makeMethod.setValue(function, homeObject);
            return function;
        }
    }

    @ConstantOperand(type = JSFunctionData.class)
    @Operation
    public static final class FunctionCreate {
        @Specialization
        public static Object doIt(VirtualFrame frame, JSFunctionData functionData, Object prototype, Object scope,
                        @Cached("create($rootNode.getJSContext(), functionData)") DefineMethodNode.FunctionCreateNode functionCreate) {
            return functionCreate.executeWithPrototype(frame, prototype, scope);
        }
    }

    @ImportStatic(JSGenerator.class)
    @Operation
    public static final class NewGeneratorObject {
        @Specialization
        public static Object perform(VirtualFrame frame,
                        @Bind Node node,
                        @Cached(parameters = {"$rootNode.getJSContext()", "false", "true", "true", "false", "INSTANCE"}) SpecializedNewObjectNode createGeneratorObject) {
            JSGeneratorObject generatorObject = (JSGeneratorObject) createGeneratorObject.execute(frame, JSFrameUtil.getFunctionObject(frame));
            generatorObject.setGeneratorState(JSFunction.GeneratorState.SuspendedStart);
            generatorObject.setAsyncContextMapping(JSRealm.get(node).getAgent().getAsyncContextMapping());
            return generatorObject;
        }
    }

    @ImportStatic(JSAsyncGenerator.class)
    @Operation
    public static final class NewAsyncGeneratorObject {
        @Specialization
        public static Object perform(VirtualFrame frame,
                        @Bind Node node,
                        @Cached(parameters = {"$rootNode.getJSContext()", "false", "true", "true", "true", "INSTANCE"}) SpecializedNewObjectNode createGeneratorObject) {
            var asyncGeneratorObject = (JSAsyncGeneratorObject) createGeneratorObject.execute(frame, JSFrameUtil.getFunctionObject(frame));
            asyncGeneratorObject.setAsyncGeneratorState(JSFunction.AsyncGeneratorState.SuspendedStart);
            asyncGeneratorObject.setAsyncGeneratorQueue(new ArrayDeque<>(4));
            asyncGeneratorObject.setAsyncContextMapping(JSRealm.get(node).getAgent().getAsyncContextMapping());
            return asyncGeneratorObject;
        }
    }

    @Operation
    public static final class NewPromiseCapability {
        @Specialization
        public static PromiseCapabilityRecord doIt(
                        @Bind JSContext context,
                        @Cached("create(context)") NewPromiseCapabilityNode newPromiseCapabilityNode) {
            return newPromiseCapabilityNode.executeDefault();
        }
    }

    @Operation
    public static final class CreateAsyncContext {
        @Specialization
        public static Object[] doIt(VirtualFrame frame, Object generatorOrCapability) {
            return AsyncRootNode.createAsyncContext(null, generatorOrCapability, null);
        }
    }

    @Return(resultOperandIndex = 1)
    public static final class AsyncFunctionReject {
        @Specialization
        @InliningCutoff
        public static Object doReject(Object[] asyncContext, Object error,
                        @Cached("createCall()") JSFunctionCallNode callNode) {
            if (asyncContext[AsyncRootNode.GENERATOR_OBJECT_OR_PROMISE_CAPABILITY_INDEX] instanceof PromiseCapabilityRecord promiseCapability) {
                callNode.executeCall(JSArguments.createOneArg(Undefined.instance, promiseCapability.getReject(), error));
                return promiseCapability.getPromise();
            }
            return Undefined.instance;
        }
    }

    @Return(resultOperandIndex = 1)
    public static final class AsyncFunctionReturn {
        @Specialization
        @InliningCutoff
        public static Object doReturn(Object[] asyncContext, Object value,
                        @Cached("createCall()") JSFunctionCallNode callNode) {
            if (asyncContext[AsyncRootNode.GENERATOR_OBJECT_OR_PROMISE_CAPABILITY_INDEX] instanceof PromiseCapabilityRecord promiseCapability) {
                callNode.executeCall(JSArguments.createOneArg(Undefined.instance, promiseCapability.getResolve(), value));
                return promiseCapability.getPromise();
            }
            return Undefined.instance;
        }
    }

    @Operation
    public static final class CreateDisposeCapability {
        @Specialization
        public static DisposeCapability doIt() {
            return new DisposeCapability();
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "asyncDispose")
    public static final class RegisterDisposableResource {
        @Specialization
        public static Object doIt(boolean asyncDispose, DisposeCapability capability, Object value,
                        @Cached("create($rootNode.getJSContext(), asyncDispose)") AddDisposableResourceNode addDisposableResourceNode) {
            addDisposableResourceNode.execute(capability, value);
            return Undefined.instance;
        }
    }

    @Operation
    public static final class DisposeResources {
        @Specialization
        public static Object doIt(DisposeCapability capability, Object error,
                        @Cached("create()") DisposeResourcesNode disposeResourcesNode) {
            disposeResourcesNode.execute(capability, error);
            return Undefined.instance;
        }
    }

    @Operation
    public static final class CreateAsyncDisposeState {
        @Specialization
        public static AsyncDisposeResourcesNode.AsyncDisposeState doIt(DisposeCapability capability, Object error) {
            return AsyncDisposeResourcesNode.createState(capability, error);
        }
    }

    @Operation
    public static final class AsyncDisposeResourcesNext {
        @Specialization
        public static Object doIt(AsyncDisposeResourcesNode.AsyncDisposeState state,
                        @Cached("create($rootNode.getJSContext())") AsyncDisposeResourcesNode asyncDisposeResourcesNode) {
            return asyncDisposeResourcesNode.disposeUntilAwait(state);
        }
    }

    @Operation
    public static final class AsyncDisposeResourcesHasAwait {
        @Specialization
        public static boolean doIt(Object awaitValue) {
            return awaitValue != null;
        }
    }

    @Operation
    public static final class AsyncDisposeResourcesResume {
        @Specialization
        public static void doIt(AsyncDisposeResourcesNode.AsyncDisposeState state, Completion completion,
                        @Cached("create($rootNode.getJSContext())") AsyncDisposeResourcesNode asyncDisposeResourcesNode) {
            if (completion.isThrow()) {
                asyncDisposeResourcesNode.rejectAwait(state, completion.getValue());
            } else {
                assert completion.isNormal();
            }
        }
    }

    @Operation
    public static final class AsyncDisposeResourcesComplete {
        @Specialization
        public static void doIt(AsyncDisposeResourcesNode.AsyncDisposeState state,
                        @Cached("create($rootNode.getJSContext())") AsyncDisposeResourcesNode asyncDisposeResourcesNode) {
            asyncDisposeResourcesNode.complete(state);
        }
    }

    @Yield(resultOperandIndex = 1)
    public static final class Await {
        @Specialization
        @InliningCutoff
        public static Object doAwait(
                        Object[] asyncContext,
                        Object value,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode,
                        @Cached("create($rootNode.getJSContext())") AwaitNode awaitNode) {
            asyncContext[AsyncRootNode.ASYNC_FRAME_INDEX] = continuationFrame;
            asyncContext[AsyncRootNode.CALL_TARGET_INDEX] = continuationRootNode.getCallTarget();
            Object generatorOrCapability = awaitNode.executePrepareAwait(asyncContext, value);
            if (generatorOrCapability instanceof PromiseCapabilityRecord promiseCapability) {
                return promiseCapability.getPromise();
            }
            return Undefined.instance;
        }
    }

    @Operation
    public static final class ResumeAwait {
        @Specialization
        public static Object doResume(Completion result,
                        @Bind Node node) {
            if (result.isNormal()) {
                return result.getValue();
            }
            assert result.isThrow();
            throw JSRuntime.getException(result.getValue(), node);
        }
    }

    @Operation
    public static final class CompletionIsNormal {
        @Specialization
        public static boolean doIt(Completion completion) {
            return completion.isNormal();
        }
    }

    @Operation
    public static final class CompletionIsThrow {
        @Specialization
        public static boolean doIt(Completion completion) {
            return completion.isThrow();
        }
    }

    @Operation
    public static final class CompletionIsReturn {
        @Specialization
        public static boolean doIt(Completion completion) {
            return completion.isReturn();
        }
    }

    @Operation
    public static final class CompletionValue {
        @Specialization
        public static Object doIt(Completion completion) {
            return completion.getValue();
        }
    }

    @Operation
    public static final class CompletionForNormal {
        @Specialization
        public static Completion doIt(Object value) {
            return Completion.forNormal(value);
        }
    }

    @Operation
    public static final class CompletionForReturn {
        @Specialization
        public static Completion doIt(Object value) {
            return Completion.forReturn(value);
        }
    }

    @Operation
    public static final class CheckIterResultObject {
        @Specialization
        public static Object doIt(Object iterResult,
                        @Bind Node node,
                        @Cached IsObjectNode isObjectNode) {
            if (!isObjectNode.executeBoolean(iterResult)) {
                throw Errors.createTypeErrorIterResultNotAnObject(iterResult, node);
            }
            return iterResult;
        }
    }

    @Operation
    public static final class ThrowYieldStarThrowMethodMissing {
        @Specialization
        public static void doIt(@Bind Node node) {
            throw Errors.createTypeErrorYieldStarThrowMethodMissing(node);
        }
    }

    @Yield(resultOperandIndex = 1)
    public static final class AsyncGeneratorSuspendYield {
        @Specialization
        @InliningCutoff
        public static Object doYield(
                        Object[] asyncContext,
                        Object value,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode,
                        @Bind JSBytecodeRootNode rootNode,
                        @Cached("create($rootNode.getJSContext())") AsyncGeneratorResolveNode asyncGeneratorResolveNode,
                        @Cached("create($rootNode.getJSContext())") AsyncGeneratorResumeNextNode asyncGeneratorResumeNextNode) {
            JSAsyncGeneratorObject generatorObject = (JSAsyncGeneratorObject) asyncContext[AsyncRootNode.GENERATOR_OBJECT_OR_PROMISE_CAPABILITY_INDEX];
            CallTarget resumeTarget = continuationRootNode.getCallTarget();
            MaterializedFrame resumeFrame = copyContinuationFrame(continuationFrame, rootNode.getFrameDescriptor());
            generatorObject.setAsyncGeneratorContext(resumeFrame);
            generatorObject.setAsyncGeneratorTarget(resumeTarget);
            asyncContext[AsyncRootNode.ASYNC_FRAME_INDEX] = resumeFrame;
            asyncContext[AsyncRootNode.CALL_TARGET_INDEX] = resumeTarget;
            // Promise resolution can synchronously invoke a user-defined then getter. It must
            // observe the generator as suspended so a re-entrant next() resumes it immediately.
            generatorObject.setAsyncGeneratorState(JSFunction.AsyncGeneratorState.SuspendedYield);
            asyncGeneratorResolveNode.performResolve(generatorObject, value, false);
            // Resolving may have re-entered next() and resumed the generator. Its nested
            // resumption owns the queue drain while the generator is executing.
            if (generatorObject.getAsyncGeneratorState() != JSFunction.AsyncGeneratorState.Executing) {
                asyncGeneratorResumeNextNode.execute(generatorObject);
            }
            return Undefined.instance;
        }
    }

    @Return(resultOperandIndex = 1)
    public static final class AsyncGeneratorReturn {
        @Specialization
        @InliningCutoff
        public static Object doReturn(Object[] asyncContext,
                        Object value,
                        @Cached("create($rootNode.getJSContext())") AsyncGeneratorResolveNode asyncGeneratorResolveNode,
                        @Cached("create($rootNode.getJSContext())") AsyncGeneratorResumeNextNode asyncGeneratorResumeNextNode) {
            JSAsyncGeneratorObject generatorObject = (JSAsyncGeneratorObject) asyncContext[AsyncRootNode.GENERATOR_OBJECT_OR_PROMISE_CAPABILITY_INDEX];
            generatorObject.setAsyncGeneratorState(JSFunction.AsyncGeneratorState.Completed);
            asyncGeneratorResolveNode.performResolve(generatorObject, value, true);
            asyncGeneratorResumeNextNode.execute(generatorObject);
            return Undefined.instance;
        }
    }

    @Operation
    public static final class AsyncGeneratorReject {
        @Specialization
        @InliningCutoff
        public static Object doIt(Object[] asyncContext,
                        Object error,
                        @Cached("create()") AsyncGeneratorRejectNode asyncGeneratorRejectNode,
                        @Cached("create($rootNode.getJSContext())") AsyncGeneratorResumeNextNode asyncGeneratorResumeNextNode) {
            JSAsyncGeneratorObject generatorObject = (JSAsyncGeneratorObject) asyncContext[AsyncRootNode.GENERATOR_OBJECT_OR_PROMISE_CAPABILITY_INDEX];
            generatorObject.setAsyncGeneratorState(JSFunction.AsyncGeneratorState.Completed);
            asyncGeneratorRejectNode.performReject(generatorObject, error);
            asyncGeneratorResumeNextNode.execute(generatorObject);
            return Undefined.instance;
        }
    }

    @Yield(resultOperandIndex = 0)
    @ConstantOperand(type = LocalAccessor.class)
    public static final class AsyncGeneratorStartYield {
        @Specialization
        public static Object doYield(VirtualFrame frame,
                        LocalAccessor asyncContextLocal,
                        JSAsyncGeneratorObject generatorObject,
                        @Bind BytecodeNode bytecode,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode) {
            assert generatorObject.getAsyncGeneratorState() == JSFunction.AsyncGeneratorState.SuspendedStart;
            CallTarget resumeTarget = continuationRootNode.getCallTarget();
            generatorObject.setAsyncGeneratorContext(continuationFrame);
            generatorObject.setAsyncGeneratorTarget(resumeTarget);
            asyncContextLocal.setObject(bytecode, frame, AsyncRootNode.createAsyncContext(resumeTarget, generatorObject, continuationFrame));
            return generatorObject;
        }
    }

    @Yield(resultOperandIndex = 0)
    public static final class GeneratorStartYield {
        @Specialization
        public static Object doYield(
                        JSGeneratorObject generatorObject,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode) {
            assert generatorObject.getGeneratorState() == JSFunction.GeneratorState.SuspendedStart;
            generatorObject.setGeneratorContext(continuationFrame);
            generatorObject.setGeneratorTarget(continuationRootNode.getCallTarget());
            return generatorObject;
        }
    }

    @Operation
    public static final class GeneratorResumeStart {
        @Specialization
        public static void doResumeStart(
                        JSGeneratorObject generatorObject,
                        @Bind Node node,
                        @Cached InlinedBranchProfile errorBranch) {
            var generatorState = generatorObject.getGeneratorState();
            if (generatorState == JSFunction.GeneratorState.Executing) {
                errorBranch.enter(node);
                throw Errors.createTypeError("generator is already executing", node);
            }
            assert generatorState == JSFunction.GeneratorState.SuspendedStart;
            generatorObject.setGeneratorState(JSFunction.GeneratorState.Executing);
        }
    }

    @Operation
    public static final class GeneratorPrepareYield {
        @Specialization
        public static Object doYield(
                        Object value,
                        @Cached(parameters = "$rootNode.getJSContext()") CreateIterResultObjectNode createIterResultObject) {
            return createIterResultObject.execute(value, false);
        }
    }

    @Return(resultOperandIndex = 1)
    public static final class GeneratorReturn {
        @Specialization
        public static Object doReturn(JSGeneratorObject generatorObject, Object value) {
            generatorObject.setGeneratorState(JSFunction.GeneratorState.Completed);
            return value;
        }
    }

    @Operation
    public static final class GeneratorReject {
        @Specialization
        public static Object doReject(JSGeneratorObject generatorObject) {
            generatorObject.setGeneratorState(JSFunction.GeneratorState.Completed);
            return Undefined.instance;
        }
    }

    @Yield(resultOperandIndex = 1)
    public static final class GeneratorSuspendYield {
        @Specialization
        public static Object doYield(
                        JSGeneratorObject generatorObject,
                        Object value,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode) {
            generatorObject.setGeneratorState(JSFunction.GeneratorState.SuspendedYield);
            generatorObject.setGeneratorContext(continuationFrame);
            generatorObject.setGeneratorTarget(continuationRootNode.getCallTarget());
            return value;
        }
    }

    @Operation
    public static final class GeneratorResumeCompletion {
        @Specialization
        public static Completion doYield(
                        JSGeneratorObject generatorObject,
                        Completion value,
                        @Bind Node node,
                        @Cached InlinedBranchProfile errorBranch) {
            var generatorState = generatorObject.getGeneratorState();
            if (generatorState == JSFunction.GeneratorState.Executing || generatorState == JSFunction.GeneratorState.Completed) {
                errorBranch.enter(node);
                throw Errors.createTypeError("generator is already executing", node);
            }
            generatorObject.setGeneratorState(JSFunction.GeneratorState.Executing);
            return value;
        }
    }

    @Operation
    public static final class GeneratorResumeNormalValue {
        @Specialization
        public static Object doYield(
                        JSGeneratorObject generatorObject,
                        Completion value) {
            assert value.isNormal() &&
                            generatorObject.getGeneratorState() != JSFunction.GeneratorState.Executing &&
                            generatorObject.getGeneratorState() != JSFunction.GeneratorState.Completed;
            generatorObject.setGeneratorState(JSFunction.GeneratorState.Executing);
            return value.getValue();
        }
    }

    @Operation
    public static final class GeneratorResumeIsAbrupt {
        @Specialization
        public static boolean doYield(
                        JSGeneratorObject generatorObject,
                        Completion value,
                        @Bind Node node,
                        @Bind JSContext context,
                        @Cached InlinedConditionProfile throwBranch,
                        @Cached InlinedBranchProfile errorBranch) {
            var generatorState = generatorObject.getGeneratorState();
            if (generatorState == JSFunction.GeneratorState.Executing) {
                errorBranch.enter(node);
                throw Errors.createTypeError("generator is already executing", node);
            }
            if (generatorState == JSFunction.GeneratorState.SuspendedStart && value.isAbrupt()) {
                generatorState = JSFunction.GeneratorState.Completed;
                generatorObject.setGeneratorState(generatorState);
            }
            if (throwBranch.profile(node, value.isThrow())) {
                throw UserScriptException.create(value.getValue(), node, context.getLanguageOptions().stackTraceLimit());
            }
            if (value.isReturn()) {
                generatorObject.setGeneratorState(JSFunction.GeneratorState.Completed);
                return true;
            }
            return generatorState == JSFunction.GeneratorState.Completed;
        }
    }

    @Operation
    public static final class GeneratorResumeReturnValue {
        @Specialization
        public static Object doYield(
                        Completion value) {
            return value.isReturn() ? value.getValue() : Undefined.instance;
        }
    }

    @Operation
    public static final class IsGenerator {
        @Specialization
        public static boolean doIt(Object a) {
            return JSRuntime.isGenerator(a);
        }
    }

    @Operation
    @ConstantOperand(type = boolean.class, name = "unmapped")
    @ConstantOperand(type = int.class, name = "leadingArgumentCount")
    @ConstantOperand(type = int.class, name = "parameterCount")
    public static final class ArgumentsObject {
        @Specialization
        public static JSArgumentsObject doIt(VirtualFrame frame, boolean unmapped, int leadingArgumentCount, int parameterCount,
                        @Cached("create($rootNode.getJSContext(), unmapped, leadingArgumentCount, parameterCount)") ArgumentsObjectNode argumentsObjectNode) {
            return (JSArgumentsObject) argumentsObjectNode.execute(frame);
        }
    }

    @Yield(resultOperandIndex = 0)
    public static final class ModuleYield {
        @Specialization
        public static Object doYield(JSModuleRecord moduleRecord, Object blockScopeFrame,
                        @Bind MaterializedFrame continuationFrame,
                        @Bind ContinuationRootNode continuationRootNode) {
            setModuleEvalCallTarget(moduleRecord, continuationRootNode);
            MaterializedFrame moduleFrame = JSFrameUtil.castMaterializedFrame(moduleRecord.getEnvironment() != null
                            ? moduleRecord.getEnvironment()
                            : blockScopeFrame);
            moduleRecord.setEnvironment(moduleFrame);
            moduleRecord.setContinuationFrame(continuationFrame);
            return Undefined.instance;
        }

        @TruffleBoundary
        private static void setModuleEvalCallTarget(JSModuleRecord moduleRecord, ContinuationRootNode continuationRootNode) {
            moduleRecord.getFunctionData().setConstructNewTarget(continuationRootNode.getCallTarget());
        }
    }

    @Operation
    public static final class ModuleResume {
        @Specialization
        @InliningCutoff
        public static Object doCall(JSModuleRecord moduleRecord, Object promiseCapability) {
            return moduleRecord.getFunctionData().getConstructNewTarget().call(moduleRecord.getContinuationFrame(), promiseCapability);
        }
    }

    @Operation
    public static final class HasDisconnectIndices {
        @Specialization
        public static boolean doBoolean(
                        JSArgumentsObject argumentsObject) {
            return JSArgumentsArray.hasDisconnectedIndices(argumentsObject);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "index")
    public static final class IsIndexDisconnected {
        @Specialization
        public static boolean doBoolean(int index,
                        JSArgumentsObject argumentsObject) {
            return JSArgumentsArray.wasIndexDisconnected(argumentsObject, index);
        }
    }

    @Operation
    public static final class GetConnectedArgumentCount {
        @Specialization
        public static int doIt(
                        JSArgumentsObject argumentsObject) {
            return JSArgumentsArray.getConnectedArgumentCount(argumentsObject);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "index")
    public static final class GetDisconnectedArgumentsValue {
        @Specialization
        public static Object doIt(int index,
                        JSArgumentsObject argumentsObject) {
            return JSArgumentsArray.getDisconnectedIndexValue(argumentsObject, index);
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "index")
    public static final class SetDisconnectedIndexValue {
        @Specialization
        public static Object doIt(int index,
                        JSArgumentsObject argumentsObject, Object value) {
            JSArgumentsArray.setDisconnectedIndexValue(argumentsObject, index, value);
            return value;
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewNullaryNashorn {
        @Specialization
        @InliningCutoff
        public static Object doJSAdapter(int functionSourceIndex, int functionSourceLength, JSAdapterObject callable,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return JSNewNode.callJSAdapterNew(callable, JSArguments.EMPTY_ARGUMENTS_ARRAY, callNode);
        }

        @Fallback
        @InliningCutoff
        public static Object doOther(int functionSourceIndex, int functionSourceLength, Object callable,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createZeroArg(JSFunction.CONSTRUCT, callable));
        }
    }

    @ImportStatic({JSConfig.class, JSGuards.class})
    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewUnaryNashorn {
        @Specialization
        @InliningCutoff
        public static Object doJSAdapter(int functionSourceIndex, int functionSourceLength, JSAdapterObject callable, Object arg0,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return JSNewNode.callJSAdapterNew(callable, new Object[]{arg0}, callNode);
        }

        @Specialization(guards = "isForeignObject(callable)")
        @InliningCutoff
        public static Object doForeign(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0,
                        @Bind Node node,
                        @Bind JSRealm realm,
                        @CachedLibrary(limit = "InteropLibraryLimit") InteropLibrary interop,
                        @Cached InlinedBranchProfile hostClassBranch,
                        @Cached InlinedConditionProfile isAbstractProf,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            Object constructor = callable;
            if (!JSConfig.SubstrateVM && interop.isHostObject(callable) && interop.isMetaObject(callable)) {
                try {
                    Class<?> javaType = (Class<?>) interop.asHostObject(callable);
                    hostClassBranch.enter(node);
                    if (isAbstractProf.profile(node, Modifier.isAbstract(javaType.getModifiers()) && !javaType.isArray())) {
                        constructor = JSNewNode.createNashornHostAdapter(javaType, realm.getEnv(), node);
                    }
                } catch (UnsupportedMessageException | HeapIsolationException e) {
                    throw Errors.createTypeErrorInteropException(callable, e, "asHostObject", node);
                }
            }
            return callNode.executeCall(JSArguments.createOneArg(JSFunction.CONSTRUCT, constructor, arg0));
        }

        @Fallback
        @InliningCutoff
        public static Object doOther(int functionSourceIndex, int functionSourceLength, Object callable, Object arg0,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.createOneArg(JSFunction.CONSTRUCT, callable, arg0));
        }
    }

    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewVariadicNashorn {
        @Specialization
        @InliningCutoff
        public static Object doJSAdapter(int functionSourceIndex, int functionSourceLength, JSAdapterObject callable, @Variadic Object[] args,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return JSNewNode.callJSAdapterNew(callable, args, callNode);
        }

        @Fallback
        @InliningCutoff
        public static Object doOther(int functionSourceIndex, int functionSourceLength, Object callable, @Variadic Object[] args,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(JSFunction.CONSTRUCT, callable, args));
        }
    }

    @ImportStatic(JSGuards.class)
    @Operation
    @ConstantOperand(type = int.class, name = "functionSourceIndex")
    @ConstantOperand(type = int.class, name = "functionSourceLength")
    public static final class NewVarargsNashorn {
        @Specialization
        @InliningCutoff
        public static Object doJSAdapter(int functionSourceIndex, int functionSourceLength, JSAdapterObject callable, Object[] args,
                        @Cached("createCallWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return JSNewNode.callJSAdapterNew(callable, args, callNode);
        }

        @Specialization(guards = "!isJSAdapter(callable)")
        @InliningCutoff
        public static Object doOther(int functionSourceIndex, int functionSourceLength, Object callable, Object[] args,
                        @Cached("createNewWithSource($rootNode, functionSourceIndex, functionSourceLength)") JSFunctionCallNode callNode) {
            return callNode.executeCall(JSArguments.create(JSFunction.CONSTRUCT, callable, args));
        }
    }
}
