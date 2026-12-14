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
package com.oracle.truffle.js.test.runtime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.graalvm.polyglot.PolyglotException;
import org.junit.Test;

import com.oracle.truffle.api.bytecode.BytecodeConfig;
import com.oracle.truffle.api.RootCallTarget;
import com.oracle.truffle.api.bytecode.BytecodeRootNodes;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.NodeFactory;
import com.oracle.truffle.js.nodes.ScriptNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.function.EvalNode;
import com.oracle.truffle.js.parser.JavaScriptTranslator;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.JSRealm;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.builtins.JSFunctionObject;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.JSModuleData;
import com.oracle.truffle.js.runtime.objects.JSModuleRecord;
import com.oracle.truffle.js.runtime.objects.JSObject;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;

public class BytecodeSourceUnitTest extends JSTest {

    @Test
    public void testOptionalCallLoweringIsLinear() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "default"))) {
            helper.enterContext();
            try {
                for (String access : new String[]{".f", "['f']"}) {
                    for (int depth : new int[]{1, 6, 12}) {
                        String expression = "42";
                        for (int i = 0; i < depth; i++) {
                            expression = "({f:()=>" + expression + "})" + access + "?.()";
                        }
                        ScriptNode script = helper.parse(expression);
                        var roots = ((JSBytecodeRootNode) script.getRootNode()).getRootNodes();
                        assertEquals(expression, depth + 1, roots.count());
                        assertEquals(42, script.run(helper.getRealm()));
                        roots.update(BytecodeConfig.COMPLETE);
                        assertEquals(depth + 1, roots.count());
                        assertEquals(42, script.run(helper.getRealm()));
                    }
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testCallErrorSourceLocations() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            for (String call : new String[]{"func()", "obj.foo(42)", "obj[key](...[])", "new func()", "new obj[key](42)"}) {
                var source = org.graalvm.polyglot.Source.newBuilder("js", "var func; var obj = {}; var key = 'foo';\n" + call + ";\n//# sourceURL=renamed-call.js", "original-call.js").buildLiteral();
                try {
                    helper.getPolyglotContext().eval(source);
                    fail("TypeError expected");
                } catch (PolyglotException e) {
                    assertTrue(e.isGuestException());
                    assertEquals("renamed-call.js", e.getSourceLocation().getSource().getName());
                    assertEquals(call, e.getSourceLocation().getCharacters().toString());
                    assertEquals(2, e.getSourceLocation().getStartLine());
                    assertEquals(1, e.getSourceLocation().getStartColumn());
                }
            }
        }
    }

    @Test
    public void testEvalEntryCallTargetInitializedBeforeExecution() throws ReflectiveOperationException {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                JSContext context = helper.getJSContext();
                for (String code : List.of("21 * 2;", "'use strict'; 21 * 2;")) {
                    Source source = Source.newBuilder(JavaScriptLanguage.ID, code, "eager-eval.js").build();
                    ScriptNode script = context.getEvaluator().parseEval(context, null, source, null);
                    assertEntryCallTargetInitialized(script);
                    assertEquals(42, script.run(helper.getRealm()));
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testFunctionConstructorEntryCallTargetInitializedBeforeExecution() throws ReflectiveOperationException {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                JSContext context = helper.getJSContext();
                for (boolean generator : new boolean[]{false, true}) {
                    for (boolean async : new boolean[]{false, true}) {
                        ScriptNode script = context.getEvaluator().parseFunction(context, "value", "return value + 2;", generator, async,
                                        "eager-function.js", null);
                        assertEntryCallTargetInitialized(script);
                        Object function = script.run(helper.getRealm());
                        assertTrue(function instanceof JSFunctionObject);
                        JSFunctionData functionData = JSFunction.getFunctionData((JSFunctionObject) function);
                        assertEquals(generator, functionData.isGenerator());
                        assertEquals(async, functionData.isAsync());
                    }
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    private static void assertEntryCallTargetInitialized(ScriptNode script) throws ReflectiveOperationException {
        JSFunctionData functionData = script.getFunctionData();
        assertTrue(functionData.getRootNode() instanceof JSBytecodeRootNode);
        // Read the field directly: getCallTarget() would initialize it and hide a regression.
        var callTargetField = JSFunctionData.class.getDeclaredField("callTarget");
        callTargetField.setAccessible(true);
        Object callTarget = callTargetField.get(functionData);
        assertNotNull("Entry call target must be initialized before executing the script", callTarget);
        assertSame(script.getCallTarget(), callTarget);
    }

    @Test
    public void testBytecodeInterpreterOption() {
        for (String configuration : List.of("false", "true", "default", "with_source", "complete")) {
            try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, configuration))) {
                helper.enterContext();
                try {
                    boolean enabled = !configuration.equals("false");
                    assertEquals(configuration, enabled, helper.getJSContext().getLanguageOptions().bytecodeInterpreter());
                    ScriptNode script = helper.parse("42;");
                    assertEquals(configuration, enabled, script.getRootNode() instanceof JSBytecodeRootNode);
                    assertEquals(42, script.run(helper.getRealm()));
                } finally {
                    helper.leaveContext();
                }
            }
        }
    }

    @Test
    public void testSharedRootsAcrossRealms() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("async function a() { await 0; } function* g() { yield 0; } 42;");
                JSFunctionData mainRealmFunctionData = script.getFunctionData();
                JSBytecodeRootNode mainRealmRoot = (JSBytecodeRootNode) mainRealmFunctionData.getRootNode();
                for (var bytecodeRoot : mainRealmRoot.getRootNodes().getNodes()) {
                    JSBytecodeRootNode root = (JSBytecodeRootNode) bytecodeRoot;
                    assertFalse(root.dump().contains("EnterRealm"));
                    assertFalse(root.dump().contains("LeaveRealm"));
                    assertFalse(root.dump().contains("<prev realm>"));
                }

                JSRealm secondaryRealm = helper.getRealm().createChildRealm();
                Object[] arguments = script.argumentsToRun(secondaryRealm);
                JSFunctionData secondaryFunctionData = ((JSFunctionObject) JSArguments.getFunctionObject(arguments)).getFunctionData();
                JSBytecodeRootNode secondaryRoot = (JSBytecodeRootNode) secondaryFunctionData.getRootNode();
                assertSame(mainRealmFunctionData, secondaryFunctionData);
                assertSame(mainRealmRoot, secondaryRoot);
                assertSame(mainRealmRoot.getRootNodes(), secondaryRoot.getRootNodes());
                for (var bytecodeRoot : secondaryRoot.getRootNodes().getNodes()) {
                    JSBytecodeRootNode root = (JSBytecodeRootNode) bytecodeRoot;
                    JSFunctionData rootFunctionData = root.getFunctionData();
                    assertSame(root, ((RootCallTarget) rootFunctionData.getCallTarget()).getRootNode());
                    assertFalse(root.dump().contains("EnterRealm"));
                    assertFalse(root.dump().contains("LeaveRealm"));
                    assertFalse(root.dump().contains("<prev realm>"));
                }
                assertSame(secondaryRoot, ((RootCallTarget) secondaryFunctionData.getCallTarget()).getRootNode());
                assertEquals(42, script.run(arguments));

                JSRealm anotherSecondaryRealm = helper.getRealm().createChildRealm();
                Object[] anotherArguments = script.argumentsToRun(anotherSecondaryRealm);
                assertSame(secondaryFunctionData, ((JSFunctionObject) JSArguments.getFunctionObject(anotherArguments)).getFunctionData());
                assertEquals(42, script.run(anotherArguments));

                secondaryRoot.getRootNodes().update(BytecodeConfig.COMPLETE);
                assertEquals(42, script.run(helper.getRealm()));
                assertEquals(42, script.run(arguments));
                assertEquals(42, script.run(anotherArguments));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testMainRealmFunctionCalledFromSecondaryRealm() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                JSRealm mainRealm = helper.getRealm();
                ScriptNode functionScript = helper.parse("(function escaped() { return globalThis; });");
                JSFunctionObject escapedFunction = (JSFunctionObject) functionScript.run(functionScript.argumentsToRun(mainRealm));
                JSFunctionObject boundEscapedFunction = JSFunction.bind(mainRealm, escapedFunction, Undefined.instance, JSArguments.EMPTY_ARGUMENTS_ARRAY);
                JSFunctionObject deeplyBoundEscapedFunction = escapedFunction;
                for (int i = 0; i <= JSConfig.BoundFunctionUnpackLimit; i++) {
                    deeplyBoundEscapedFunction = JSFunction.bind(mainRealm, deeplyBoundEscapedFunction, Undefined.instance, JSArguments.EMPTY_ARGUMENTS_ARRAY);
                }

                ScriptNode constructorScript = helper.parse("(function Constructor() { this.realm = globalThis; });");
                JSFunctionObject deeplyBoundConstructor = (JSFunctionObject) constructorScript.run(constructorScript.argumentsToRun(mainRealm));
                for (int i = 0; i <= JSConfig.BoundFunctionUnpackLimit; i++) {
                    deeplyBoundConstructor = JSFunction.bind(mainRealm, deeplyBoundConstructor, Undefined.instance, JSArguments.EMPTY_ARGUMENTS_ARRAY);
                }

                JSRealm secondaryRealm = mainRealm.createChildRealm();
                JSObject.set(secondaryRealm.getGlobalObject(), Strings.constant("escaped"), escapedFunction);
                JSObject.set(secondaryRealm.getGlobalObject(), Strings.constant("boundEscaped"), boundEscapedFunction);
                JSObject.set(secondaryRealm.getGlobalObject(), Strings.constant("deeplyBoundEscaped"), deeplyBoundEscapedFunction);
                JSObject.set(secondaryRealm.getGlobalObject(), Strings.constant("deeplyBoundConstructor"), deeplyBoundConstructor);
                ScriptNode callerScript = helper.parse("[escaped(), boundEscaped(), deeplyBoundEscaped(), new deeplyBoundConstructor().realm, " +
                                "Reflect.construct(deeplyBoundConstructor, [], function NewTarget() {}).realm];");
                JSDynamicObject result = (JSDynamicObject) callerScript.run(callerScript.argumentsToRun(secondaryRealm));
                assertSame(mainRealm.getGlobalObject(), JSObject.get(result, 0));
                assertSame(mainRealm.getGlobalObject(), JSObject.get(result, 1));
                assertSame(mainRealm.getGlobalObject(), JSObject.get(result, 2));
                assertSame(mainRealm.getGlobalObject(), JSObject.get(result, 3));
                assertSame(mainRealm.getGlobalObject(), JSObject.get(result, 4));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testEscapedSecondaryRealmFunctionUsesSharedRoot() throws UnsupportedMessageException {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("(function nested() { return globalThis; });");
                JSRealm secondaryRealm = helper.getRealm().createChildRealm();
                JSFunctionObject nestedFunction = (JSFunctionObject) script.run(script.argumentsToRun(secondaryRealm));
                JSFunctionData nestedFunctionData = nestedFunction.getFunctionData();
                JSFunctionObject mainRealmFunction = (JSFunctionObject) script.run(helper.getRealm());
                assertSame(mainRealmFunction.getFunctionData(), nestedFunctionData);

                JSBytecodeRootNode nestedRoot = (JSBytecodeRootNode) nestedFunctionData.getRootNode();
                assertSame(nestedFunctionData, nestedRoot.getFunctionData());
                assertSame(nestedRoot, ((RootCallTarget) nestedFunctionData.getCallTarget()).getRootNode());
                assertTrue(nestedFunction.getSourceLocation().getCharacters().toString().contains("function nested()"));
                assertSame(secondaryRealm.getGlobalObject(), JSFunction.call(JSArguments.createZeroArg(Undefined.instance, nestedFunction)));
                JSFunctionObject boundNestedFunction = JSFunction.bind(secondaryRealm, nestedFunction, Undefined.instance, JSArguments.EMPTY_ARGUMENTS_ARRAY);
                assertSame(secondaryRealm.getGlobalObject(), JSFunction.call(JSArguments.createZeroArg(Undefined.instance, boundNestedFunction)));

                ScriptNode toStringScript = helper.parse("Function.prototype.toString.call(function visible() { return globalThis; });");
                Object functionSource = toStringScript.run(toStringScript.argumentsToRun(secondaryRealm));
                assertTrue(Strings.toJavaString((TruffleString) functionSource).contains("function visible()"));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testSourceWideRootsAndReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("function outer(x) { return function inner(y) { return x + y; }; } outer(40)(2);");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                BytecodeRootNodes<?> rootNodes = entry.getRootNodes();
                List<?> rootsBefore = List.copyOf(rootNodes.getNodes());
                List<JSFunctionData> functionDataBefore = rootNodes.getNodes().stream().map(root -> ((JSBytecodeRootNode) root).getFunctionData()).toList();

                assertEquals(3, rootsBefore.size());
                assertEquals(42, script.run(helper.getRealm()));

                rootNodes.update(BytecodeConfig.COMPLETE);

                assertEquals(rootsBefore.size(), rootNodes.count());
                for (int i = 0; i < rootsBefore.size(); i++) {
                    assertSame(rootsBefore.get(i), rootNodes.getNode(i));
                    assertSame(functionDataBefore.get(i), ((JSBytecodeRootNode) rootNodes.getNode(i)).getFunctionData());
                }
                assertEquals(42, script.run(helper.getRealm()));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testDeclarationWriteSourceAcrossReparse() {
        String declaration = "function declared() {}";
        assertInstructionSourceAcrossReparse(declaration + " 42;", i -> i.getDescriptor().getOperationClass() == JSBytecodeRootNode.SetGlobalPropertyCheckedVoid.class, declaration);
    }

    @Test
    public void testForInAndOfLoopSourceAcrossReparse() {
        String forIn = "for (var key in {a: 1}) { result++; }";
        assertInstructionSourceAcrossReparse("var result = 41; " + forIn + " result;", i -> i.getName().startsWith("branch.backward"), forIn);
        String forOf = "for (var value of [42]) { result = value; }";
        assertInstructionSourceAcrossReparse("var result; " + forOf + " result;", i -> i.getName().startsWith("branch.backward"), forOf);
    }

    @Test
    public void testCatchSourceAcrossReparse() {
        String tryCatch = "try { throw 42; } catch (error) { result = error; }";
        assertInstructionSourceAcrossReparse("var result; " + tryCatch + " result;", i -> i.getDescriptor().getOperationClass() == JSBytecodeRootNode.GetErrorObject.class, tryCatch);
    }

    private static void assertInstructionSourceAcrossReparse(String code, Predicate<Instruction> matches, String expectedSource) {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "with_source"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse(code);
                JSBytecodeRootNode root = (JSBytecodeRootNode) script.getRootNode();
                for (int pass = 0; pass < 2; pass++) {
                    assertEquals(42, script.run(helper.getRealm()));
                    boolean found = false;
                    for (var instruction : root.getBytecodeNode().getInstructions()) {
                        if (matches.test(instruction)) {
                            var section = root.getBytecodeNode().getSourceLocation(instruction.getBytecodeIndex());
                            assertEquals(expectedSource, section.getCharacters().toString());
                            found = true;
                        }
                    }
                    assertTrue(code, found);
                    root.getRootNodes().update(BytecodeConfig.COMPLETE);
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testFunctionBodySourceSectionsAcrossReparse() {
        String functionSource = "function add(a, b) { return a + b; }";
        for (String configuration : List.of("default", "with_source", "complete")) {
            try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, configuration))) {
                helper.enterContext();
                try {
                    ScriptNode script = helper.parse(functionSource + " add(20, 22);");
                    JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                    BytecodeRootNodes<?> roots = entry.getRootNodes();
                    assertEquals(2, roots.count());
                    JSBytecodeRootNode functionRoot = (JSBytecodeRootNode) roots.getNode(1);
                    assertEquals(42, script.run(helper.getRealm()));
                    if (!configuration.equals("default")) {
                        assertFunctionBodySourceSections(functionRoot, functionSource);
                    }

                    roots.update(BytecodeConfig.WITH_SOURCE);
                    assertSame(functionRoot, roots.getNode(1));
                    assertFunctionBodySourceSections(functionRoot, functionSource);

                    roots.update(BytecodeConfig.COMPLETE);
                    assertSame(functionRoot, roots.getNode(1));
                    assertFunctionBodySourceSections(functionRoot, functionSource);
                    assertEquals(42, script.run(helper.getRealm()));
                } finally {
                    helper.leaveContext();
                }
            }
        }
    }

    private static void assertFunctionBodySourceSections(JSBytecodeRootNode root, String functionSource) {
        var functionSection = root.getSourceSection();
        assertEquals(functionSource, functionSection.getCharacters().toString());
        var bytecode = root.getBytecodeNode();
        assertEquals(functionSection, bytecode.getSourceInformationTree().getSourceSection());
        var sections = bytecode.getSourceInformation().stream().map(info -> info.getSourceSection()).toList();
        assertEquals(1L, sections.stream().filter(functionSection::equals).count());
        for (String text : List.of("{ return a + b; }", "return a + b;", "a + b")) {
            var section = functionSection.getSource().createSection(functionSource.indexOf(text), text.length());
            assertTrue(text, sections.contains(section));
        }
    }

    @Test
    public void testReparseWithRegExpWithoutEnteredContext() throws InterruptedException {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            BytecodeRootNodes<?> rootNodes;
            try {
                ScriptNode script = helper.parse("/regexp/.test('regexp');");
                rootNodes = ((JSBytecodeRootNode) script.getRootNode()).getRootNodes();
                assertEquals(true, script.run(helper.getRealm()));
            } finally {
                helper.leaveContext();
            }

            AtomicReference<Throwable> failure = new AtomicReference<>();
            Thread updateThread = new Thread(() -> {
                try {
                    rootNodes.update(BytecodeConfig.COMPLETE);
                } catch (Throwable throwable) {
                    failure.set(throwable);
                }
            });
            updateThread.start();
            updateThread.join();
            assertNull(failure.get());
        }
    }

    @Test
    public void testDirectEvalSourceAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("var evalFunction; (function() { let value = 40; evalFunction = eval('(function() { return value + 2; })'); })();");
                script.run(helper.getRealm());
                JSFunctionObject functionObject = (JSFunctionObject) helper.getBinding(Strings.fromJavaString("evalFunction"));
                JSBytecodeRootNode functionRoot = (JSBytecodeRootNode) functionObject.getFunctionData().getRootNode();

                assertEquals(2, functionRoot.getRootNodes().count());
                functionRoot.getRootNodes().update(BytecodeConfig.COMPLETE);

                assertEquals(42, helper.runNoPolyglot("evalFunction();"));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testLazyStackTraceSourceInformation() {
        assertLazyStackTraceSourceInformation(null);
    }

    @Test
    public void testLazyStackTraceSourceURL() {
        assertLazyStackTraceSourceInformation("renamed-stack.js");
    }

    @Test
    public void testLazyStackTraceInternalSourceURL() {
        assertLazyStackTraceSourceInformation("internal:hidden-stack.js");
    }

    private static void assertLazyStackTraceSourceInformation(String explicitURL) {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "default"))) {
            helper.enterContext();
            try {
                String code = "function capture() {\n  return new Error('lazy').stack;\n}\ncapture();" +
                                (explicitURL == null ? "" : "\n//# sourceURL=" + explicitURL);
                Source source = Source.newBuilder(JavaScriptLanguage.ID, code, "original-stack.js").build();
                var context = helper.getJSContext();
                ScriptNode script = JavaScriptTranslator.translateScript(NodeFactory.getInstance(context), context, source, false, "", "");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                for (var root : entry.getRootNodes().getNodes()) {
                    assertNull(root.getSourceSection());
                }

                String stack = Strings.toJavaString((TruffleString) script.run(helper.getRealm()));
                String expectedName = explicitURL == null ? source.getName() : explicitURL;
                boolean internal = expectedName.startsWith("internal:");
                if (internal) {
                    assertEquals("Error: lazy", stack);
                } else {
                    assertTrue(stack, stack.contains("capture (" + expectedName + ":2:10)"));
                    assertTrue(stack, stack.contains(expectedName + ":4:1"));
                }
                for (var root : entry.getRootNodes().getNodes()) {
                    assertEquals(expectedName, root.getSourceSection().getSource().getName());
                    assertEquals(internal, root.getSourceSection().getSource().isInternal());
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testExplicitSourceURLAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("42;\n//# sourceURL=source-unit.js");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                assertEquals("source-unit.js", entry.getSourceSection().getSource().getName());

                entry.getRootNodes().update(BytecodeConfig.COMPLETE);

                assertEquals("source-unit.js", entry.getSourceSection().getSource().getName());
                assertEquals(42, script.run(helper.getRealm()));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testModuleRootsAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                Source source = Source.newBuilder(JavaScriptLanguage.ID, "export function answer() { return 42; }", "source-unit.mjs").build();
                JSModuleData moduleData = JavaScriptTranslator.translateModule(NodeFactory.getInstance(helper.getJSContext()), helper.getJSContext(), source);
                JSFunctionData functionData = moduleData.getFunctionData();
                JSModuleRecord moduleRecord = new JSModuleRecord(moduleData, helper.getRealm().getModuleLoader());
                assertSame(moduleData, moduleRecord.getModuleData());
                assertSame(functionData, moduleRecord.getFunctionData());
                JSBytecodeRootNode linkRoot = (JSBytecodeRootNode) functionData.getRootNode();
                JSBytecodeRootNode evalRoot = (JSBytecodeRootNode) linkRoot.getRootNodes().getNode(1);
                BytecodeRootNodes<?> rootNodes = linkRoot.getRootNodes();

                assertModuleRootMetadata(rootNodes, moduleData);
                assertTrue(functionData.isModule());
                assertFalse(((JSBytecodeRootNode) rootNodes.getNode(2)).getFunctionData().isModule());
                assertFalse(linkRoot.dump().contains("EnterRealm"));
                assertFalse(evalRoot.dump().contains("EnterRealm"));
                assertEquals(3, rootNodes.count());
                assertSame(linkRoot, rootNodes.getNode(0));
                assertSame(evalRoot, rootNodes.getNode(1));
                RootCallTarget evalTarget = (RootCallTarget) functionData.getCallTarget();
                RootCallTarget linkTarget = (RootCallTarget) functionData.getConstructTarget();
                assertSame(evalRoot, evalTarget.getRootNode());
                assertSame(linkRoot, linkTarget.getRootNode());

                rootNodes.update(BytecodeConfig.COMPLETE);

                assertModuleRootMetadata(rootNodes, moduleData);
                assertSame(linkRoot, rootNodes.getNode(0));
                assertSame(evalRoot, rootNodes.getNode(1));
                assertSame(evalTarget, functionData.getCallTarget());
                assertSame(linkTarget, functionData.getConstructTarget());

                JSRealm secondaryRealm = helper.getRealm().createChildRealm();
                JSModuleRecord secondaryModuleRecord = new JSModuleRecord(moduleData, secondaryRealm.getModuleLoader());
                JSFunctionData secondaryFunctionData = secondaryModuleRecord.getFunctionData();
                JSBytecodeRootNode secondaryLinkRoot = (JSBytecodeRootNode) secondaryFunctionData.getRootNode();
                JSBytecodeRootNode secondaryEvalRoot = (JSBytecodeRootNode) secondaryLinkRoot.getRootNodes().getNode(1);
                assertSame(moduleData, secondaryModuleRecord.getModuleData());
                assertSame(functionData, secondaryFunctionData);
                assertSame(linkRoot, secondaryLinkRoot);
                assertSame(evalRoot, secondaryEvalRoot);
                assertModuleRootMetadata(secondaryLinkRoot.getRootNodes(), moduleData);
                assertSame(secondaryLinkRoot.getFrameDescriptor(), secondaryModuleRecord.getFrameDescriptor());
                assertTrue(secondaryFunctionData.isModule());
                assertFalse(((JSBytecodeRootNode) secondaryLinkRoot.getRootNodes().getNode(2)).getFunctionData().isModule());
                assertFalse(secondaryLinkRoot.dump().contains("EnterRealm"));
                assertFalse(secondaryEvalRoot.dump().contains("EnterRealm"));
                assertSame(secondaryEvalRoot, ((RootCallTarget) secondaryFunctionData.getCallTarget()).getRootNode());
                assertSame(secondaryLinkRoot, ((RootCallTarget) secondaryFunctionData.getConstructTarget()).getRootNode());

                JSRealm anotherSecondaryRealm = helper.getRealm().createChildRealm();
                JSModuleRecord anotherSecondaryModuleRecord = new JSModuleRecord(moduleData, anotherSecondaryRealm.getModuleLoader());
                assertSame(moduleData, anotherSecondaryModuleRecord.getModuleData());
                assertSame(secondaryFunctionData, anotherSecondaryModuleRecord.getFunctionData());
            } finally {
                helper.leaveContext();
            }
        }
    }

    private static void assertModuleRootMetadata(BytecodeRootNodes<?> rootNodes, JSModuleData moduleData) {
        for (var bytecodeRoot : rootNodes.getNodes()) {
            JSBytecodeRootNode root = (JSBytecodeRootNode) bytecodeRoot;
            assertSame(moduleData, root.getActiveScriptOrModule());
            assertSame(moduleData, EvalNode.findActiveScriptOrModule(root));
        }
    }

    @Test
    public void testTemplateIdentityAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("var first; function tag(template) { if (first === undefined) first = template; return first === template; } function f() { return tag`x`; } f();");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                assertEquals(true, script.run(helper.getRealm()));

                entry.getRootNodes().update(BytecodeConfig.COMPLETE);

                assertTrue((boolean) helper.runNoPolyglot("f();"));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testRepeatableReceiverLocalsAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("function add(obj) { return obj.x += 1; } function direct(obj) { return obj.x = obj.x + 1; } add({x: 41});");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                BytecodeRootNodes<?> roots = entry.getRootNodes();
                for (int pass = 0; pass < 2; pass++) {
                    assertEquals(42, script.run(helper.getRealm()));
                    JSBytecodeRootNode add = (JSBytecodeRootNode) roots.getNode(1);
                    JSBytecodeRootNode direct = (JSBytecodeRootNode) roots.getNode(2);
                    assertEquals(direct.getBytecodeNode().getLocals().size(), add.getBytecodeNode().getLocals().size());
                    roots.update(BytecodeConfig.COMPLETE);
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testRepeatableReceiverAssignmentAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function () {
                            function update(operator) {
                                let target;
                                const replacement = {x: 99};
                                let written, receiver, gets = 0, conversions = 0;
                                const original = {
                                    get x() {
                                        gets++;
                                        target = replacement;
                                        return {valueOf() { conversions++; return 1; }};
                                    },
                                    set x(value) { receiver = this; written = value; }
                                };
                                target = original;
                                let result;
                                switch (operator) {
                                    case '+=': result = target.x += 41; break;
                                    case 'prefix': result = ++target.x; break;
                                    case 'postfix': result = target.x++; break;
                                }
                                return receiver === original && replacement.x === 99 && gets === 1 && conversions === 1 &&
                                    written === (operator === '+=' ? 42 : 2) &&
                                    result === (operator === '+=' ? 42 : operator === 'prefix' ? 2 : 1);
                            }
                            let calls = 0;
                            const target = {x: 1};
                            function getTarget() { calls++; return target; }
                            getTarget().x += 41;
                            return update('+=') && update('prefix') && update('postfix') && calls === 1 && target.x === 42;
                        })();
                        """);
    }

    @Test
    public void testConstantFalseLoopsAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                for (String condition : List.of("false", "0", "0.0", "0n", "''", "null")) {
                    for (String loop : List.of("while (%s) { count++; }", "do { count++; } while (%s);")) {
                        String code = "var count = 0; " + loop.formatted(condition) + " count;";
                        ScriptNode script = helper.parse(code);
                        JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                        for (int pass = 0; pass < 2; pass++) {
                            assertEquals(code, loop.startsWith("do") ? 1 : 0, script.run(helper.getRealm()));
                            for (var instruction : entry.getBytecodeNode().getInstructions()) {
                                assertFalse(code + ": " + instruction, instruction.getName().startsWith("branch"));
                            }
                            entry.getRootNodes().update(BytecodeConfig.COMPLETE);
                        }
                    }
                }
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testLoopConditionEffectsAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function () {
                            let count = 0;
                            let tests = 0;
                            while ((tests++, false)) { count += 100; }
                            do { count++; } while ((tests++, false));
                            do { count++; continue; count += 100; } while (false);
                            do { count++; break; count += 100; } while (0);
                            outer: do {
                                do { count++; continue outer; } while (true);
                            } while ('');
                            while (true) { count++; break; }
                            do { count++; break; } while (true);
                            let iterations = 0;
                            while (iterations < 2) { iterations++; }
                            return count === 6 && tests === 2 && iterations === 2;
                        })();
                        """);
    }

    @Test
    public void testSuspendedIterationScopeAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse(
                                "var iterator = (function* () { let closures = []; for (let i = 0; i < 2; i++) { closures.push(() => i); yield i; } return closures[0]() * 10 + closures[1](); })(); iterator.next().value;");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                assertEquals(0, script.run(helper.getRealm()));

                entry.getRootNodes().update(BytecodeConfig.COMPLETE);

                assertEquals(1, helper.runNoPolyglot("iterator.next().value;"));
                assertEquals(1, helper.runNoPolyglot("iterator.next().value;"));
            } finally {
                helper.leaveContext();
            }
        }
    }

    @Test
    public void testFunctionEntryPreparationAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function () {
                            let b = 11;
                            function parameterScopes(a = () => b) {
                                var b = 99;
                                return a;
                            }
                            function mapped(a) {
                                arguments[0] = 7;
                                return a;
                            }
                            const named = function self(n) {
                                return n === 0 ? 1 : n * self(n - 1);
                            };
                            return parameterScopes()() === 11 && mapped(1) === 7 && named(4) === 24;
                        })();
                        """);
    }

    @Test
    public void testBlockPreparationWithTemporariesAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function () {
                            let closure;
                            let calls = 0;
                            let tdz = false;
                            {
                                let value = 10;
                                closure = () => value;
                                const object = {x: 1};
                                function key() { calls++; return 'x'; }
                                object[key()] += 3;
                                for (const item of [object.x, 2]) {
                                    value += item;
                                }
                                try {
                                    let value = value;
                                } catch (error) {
                                    tdz = error instanceof ReferenceError;
                                }
                            }
                            return closure() === 16 && calls === 1 && tdz;
                        })();
                        """);
    }

    @Test
    public void testEvalPreparationAndCompletionAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function () {
                            function outer(value) {
                                return function middle() {
                                    return function inner() { return eval('value'); };
                                };
                            }
                            function dynamicScope() {
                                eval('var introduced = 21');
                                return introduced * 2;
                            }
                            return outer(42)()() === 42 && dynamicScope() === 42 &&
                                eval('1; var untouched;') === 1 &&
                                eval('1; if (false) 2;') === undefined &&
                                eval('7; try { 8; } finally { 9; }') === 8;
                        })();
                        """);
    }

    @Test
    public void testFrameAccessEmissionAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function() {
                            let effects = 0;
                            function rhs() { effects++; return 40; }
                            function local() {
                                let value = 0;
                                const assigned = (value = rhs());
                                const post = value++;
                                const pre = ++value;
                                value += 2;
                                value--;
                                --value;
                                return assigned === 40 && post === 40 && pre === 42 && value === 42;
                            }
                            function captured() {
                                let mutate;
                                {
                                    let value = 10;
                                    mutate = function() {
                                        const post = value++;
                                        const assigned = (value += 2);
                                        const pre = --value;
                                        return post === 10 && assigned === 13 && pre === 12;
                                    };
                                }
                                return mutate();
                            }
                            let localTDZ = false;
                            try { ++value; let value = 0; } catch (e) { localTDZ = e instanceof ReferenceError; }
                            let capturedTDZ = false;
                            let initialized = false;
                            {
                                const increment = () => ++value;
                                try { increment(); } catch (e) { capturedTDZ = e instanceof ReferenceError; }
                                let value = 0;
                                initialized = increment() === 1;
                            }
                            let constError = false;
                            try { const value = 1; value++; } catch (e) { constError = e instanceof TypeError; }
                            return local() && captured() && effects === 1 && localTDZ && capturedTDZ && initialized && constError;
                        })();
                        """);
    }

    @Test
    public void testPropertyAndDynamicWriteEmissionAcrossReparse() {
        assertPreparationAcrossReparse("""
                        var emitterGlobal = 0;
                        (function() {
                            const log = [];
                            const object = { set value(value) { log.push(value); } };
                            function target() { log.push('target'); return object; }
                            function rhs() { log.push('rhs'); return 42; }
                            const assigned = (target().value = rhs());
                            target().value = rhs();
                            if (assigned !== 42 || log.join(',') !== 'target,rhs,42,target,rhs,42') return false;

                            const globalResult = (emitterGlobal = 1);
                            emitterGlobal = 2;
                            function strictGlobal() {
                                'use strict';
                                const result = (emitterGlobal = 3);
                                emitterGlobal = 4;
                                return result === 3 && emitterGlobal === 4;
                            }
                            if (globalResult !== 1 || emitterGlobal !== 2 || !strictGlobal()) return false;

                            let outside = 0;
                            const scope = { inside: 0 };
                            with (scope) {
                                const result = (inside = 5);
                                inside = 6;
                                outside = 7;
                                if (result !== 5) return false;
                            }
                            if (scope.inside !== 6 || outside !== 7) return false;

                            function dynamic() {
                                eval('var value = 0;');
                                const result = (value = 8);
                                value = 9;
                                return result === 8 && value === 9;
                            }
                            return dynamic();
                        })();
                        """);
    }

    @Test
    public void testVoidSequenceLoweringAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function() {
                            const log = [];
                            class Base {
                                set value(value) { log.push('set:' + value); this.stored = value; }
                            }
                            class Derived extends Base {
                                run() {
                                    const named = (super.value = (log.push('named-rhs'), 41));
                                    const computed = (super[(log.push('key'), 'value')] = (log.push('computed-rhs'), 42));
                                    return named === 41 && computed === 42 && this.stored === 42;
                                }
                            }
                            if (!new Derived().run() || log.join(',') !== 'named-rhs,set:41,key,computed-rhs,set:42') return false;
                            log.length = 0;
                            const iterable = {
                                [Symbol.iterator]() {
                                    let value = 0;
                                    return {
                                        next() { log.push('next'); return { value: ++value, done: false }; },
                                        return() { log.push('close'); return { done: true }; }
                                    };
                                }
                            };
                            let first, second;
                            const result = ([first, second] = iterable);
                            if (result !== iterable || first !== 1 || second !== 2 || log.join(',') !== 'next,next,close') return false;
                            log.length = 0;
                            const object = {
                                get a() { log.push('a'); return 3; },
                                get b() { log.push('b'); return 4; }
                            };
                            const objectResult = ({ a: first, b: second } = object);
                            if (objectResult !== object || first !== 3 || second !== 4 || log.join(',') !== 'a,b') return false;
                            const closures = [];
                            for (let value of [1, 2, 3, 4]) {
                                if (value === 2) continue;
                                closures.push(() => value);
                                if (value === 3) break;
                            }
                            return closures.length === 2 && closures[0]() === 1 && closures[1]() === 3;
                        })();
                        """);
    }

    @Test
    public void testForInitializationSequenceAcrossReparse() {
        assertPreparationAcrossReparse("""
                        (function() {
                            let initializations = 0;
                            const closures = [];
                            for (let value = (++initializations, 0); value < 4; value++) {
                                if (value === 1) continue;
                                closures.push(() => value);
                                if (value === 3) break;
                            }
                            return initializations === 1 && closures.map(fn => fn()).join(',') === '0,2,3';
                        })();
                        """);
    }

    private static void assertPreparationAcrossReparse(String code) {
        for (String configuration : List.of("default", "with_source", "complete")) {
            try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, configuration))) {
                helper.enterContext();
                try {
                    ScriptNode script = helper.parse(code);
                    JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                    BytecodeRootNodes<?> roots = entry.getRootNodes();
                    List<?> rootsBefore = List.copyOf(roots.getNodes());
                    List<JSFunctionData> functionDataBefore = roots.getNodes().stream().map(root -> ((JSBytecodeRootNode) root).getFunctionData()).toList();
                    assertEquals(configuration, true, script.run(helper.getRealm()));

                    roots.update(BytecodeConfig.COMPLETE);

                    assertEquals(configuration, rootsBefore.size(), roots.count());
                    for (int i = 0; i < rootsBefore.size(); i++) {
                        assertSame(rootsBefore.get(i), roots.getNode(i));
                        assertSame(functionDataBefore.get(i), ((JSBytecodeRootNode) roots.getNode(i)).getFunctionData());
                    }
                    assertEquals(configuration, true, script.run(helper.getRealm()));
                } finally {
                    helper.leaveContext();
                }
            }
        }
    }

    @Test
    public void testSuspendedBlockScopeAcrossReparse() {
        try (TestHelper helper = new TestHelper(newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "true"))) {
            helper.enterContext();
            try {
                ScriptNode script = helper.parse("var iterator = (function* () { { let value = 40; yield 1; return value + 2; } })(); iterator.next().value;");
                JSBytecodeRootNode entry = (JSBytecodeRootNode) script.getRootNode();
                assertEquals(1, script.run(helper.getRealm()));

                entry.getRootNodes().update(BytecodeConfig.COMPLETE);

                assertEquals(42, helper.runNoPolyglot("iterator.next().value;"));
            } finally {
                helper.leaveContext();
            }
        }
    }
}
