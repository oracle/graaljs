/*
 * Copyright (c) 2022, 2026, Oracle and/or its affiliates. All rights reserved.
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

import java.util.stream.IntStream;

import org.junit.Assert;
import org.junit.Test;

import com.oracle.truffle.api.Truffle;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.TagTree;
import com.oracle.truffle.api.bytecode.TagTreeNode;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.MaterializedFrame;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.NodeLibrary;
import com.oracle.truffle.api.nodes.NodeUtil;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.function.BlockScopeNode;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSContextOptions;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.test.JSTest;
import com.oracle.truffle.js.test.TestHelper;
import com.oracle.truffle.js.test.TestHelper.ParsedFunction;

public class NodeLibraryTest extends JSTest {

    private static final String BLOCK_SCOPE_SOURCE = """
                    function testBlock(p) {
                        for (let i = 8; i <= 10; i++) {
                            let f = fac(i);
                            console.log(`fac(${i}) = ${f}`);
                        }
                    }
                    function fac(n) {
                      if (n <= 1) {
                        return 1;
                      } else {
                        return n * fac(n - 1);
                      }
                    }
                    testBlock(42);
                    """;

    @Test
    public void testBlockScopeEnterAST() throws Exception {
        try (TestHelper astHelper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "false"))) {
            astHelper.enterContext();
            try {
                ParsedFunction parsedFunction = astHelper.parseFirstFunction(BLOCK_SCOPE_SOURCE);
                RootNode rootNode = parsedFunction.getRootNode();
                BlockScopeNode blockScopeNode = NodeUtil.findFirstNodeInstance(rootNode, BlockScopeNode.class);
                Object[] args = JSArguments.createZeroArg(Undefined.instance, parsedFunction.createFunctionObject());
                FrameDescriptor frameDesc = rootNode.getFrameDescriptor();
                MaterializedFrame frame = Truffle.getRuntime().createMaterializedFrame(args, frameDesc);
                int pSlot = IntStream.range(0, frameDesc.getNumberOfSlots()).filter(i -> String.valueOf(frameDesc.getSlotName(i)).equals("p")).findFirst().orElseThrow(
                                () -> new AssertionError("frame slot 'p' not found"));
                frame.setInt(pSlot, 42);
                assertParameterValue(NodeLibrary.getUncached().getScope(blockScopeNode, frame, true));
            } finally {
                astHelper.leaveContext();
            }
        }
    }

    @Test
    public void testBlockScopeEnterBytecode() throws Exception {
        try (TestHelper bytecodeHelper = new TestHelper(JSTest.newContextBuilder().option(JSContextOptions.USE_BCI_NAME, "complete"))) {
            bytecodeHelper.enterContext();
            try {
                ParsedFunction parsedFunction = bytecodeHelper.parseFirstFunction(BLOCK_SCOPE_SOURCE);
                RootNode rootNode = parsedFunction.getRootNode();
                Assert.assertTrue(rootNode instanceof JSBytecodeRootNode);
                BytecodeNode bytecode = ((JSBytecodeRootNode) rootNode).getBytecodeNode();
                TagTreeNode tagNode = findTagNode(bytecode.getTagTree(), 3);
                Assert.assertNotNull("tag on line 3", tagNode);

                Object[] args = JSArguments.createZeroArg(Undefined.instance, parsedFunction.createFunctionObject());
                MaterializedFrame frame = Truffle.getRuntime().createMaterializedFrame(args, rootNode.getFrameDescriptor());
                int bci = tagNode.getEnterBytecodeIndex();
                int pOffset = IntStream.range(0, bytecode.getLocalCount(bci)).filter(i -> String.valueOf(bytecode.getLocalName(bci, i)).equals("p")).findFirst().orElseThrow(
                                () -> new AssertionError("bytecode local 'p' not found"));
                bytecode.setLocalValue(bci, frame, pOffset, 42);
                Object scope = NodeLibrary.getUncached().getScope(tagNode, frame, true);
                assertParameterValue(scope);
                bytecode.setLocalValue(bci, frame, pOffset, BytecodeNode.INVALID);
                Assert.assertSame(Undefined.instance, InteropLibrary.getUncached().readMember(scope, "p"));
            } finally {
                bytecodeHelper.leaveContext();
            }
        }
    }

    private static TagTreeNode findTagNode(TagTree tree, int line) {
        if (tree == null) {
            return null;
        }
        SourceSection section = tree.getSourceSection();
        if (tree instanceof TagTreeNode node && section != null && section.getStartLine() == line) {
            return node;
        }
        for (TagTree child : tree.getTreeChildren()) {
            TagTreeNode result = findTagNode(child, line);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private static void assertParameterValue(Object scope) throws Exception {
        InteropLibrary interop = InteropLibrary.getUncached();
        Assert.assertTrue(interop.isMemberReadable(scope, "p"));
        Object pValue = interop.readMember(scope, "p");
        Assert.assertTrue(String.valueOf(pValue), interop.fitsInInt(pValue));
        Assert.assertEquals(42, interop.asInt(pValue));
    }
}
