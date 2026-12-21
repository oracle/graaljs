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
package com.oracle.truffle.js.nodes.function;

import java.util.Set;

import com.oracle.truffle.api.dsl.Cached;
import com.oracle.truffle.api.dsl.Specialization;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.api.profiles.InlinedBranchProfile;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.control.ResumableNode.WithObjectState;
import com.oracle.truffle.js.nodes.control.YieldException;
import com.oracle.truffle.js.nodes.instrumentation.JSInputGeneratingNodeWrapper;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.util.SimpleArrayList;

public class JSFunctionArgumentsNode extends AbstractFunctionArgumentsNode {

    @Children protected final JavaScriptNode[] args;

    public static AbstractFunctionArgumentsNode create(JSContext context, JavaScriptNode[] args) {
        assert args.length <= context.getFunctionArgumentsLimit();
        for (JavaScriptNode arg : args) {
            if (arg instanceof SpreadArgumentNode) {
                return SpreadFunctionArgumentsNodeGen.create(args);
            }
        }
        if (args.length == 0) {
            return new JSFunctionZeroArgumentsNode();
        } else if (args.length == 1) {
            return JSFunctionOneArgumentNode.create(args[0]);
        }
        return new JSFunctionArgumentsNode(args);
    }

    protected JSFunctionArgumentsNode(JavaScriptNode[] args) {
        this.args = args;
    }

    @Override
    public int getCount(VirtualFrame frame) {
        return args.length;
    }

    @Override
    JavaScriptNode getArgumentNode(int index) {
        return args[index];
    }

    @Override
    @ExplodeLoop
    public Object[] executeFillObjectArray(VirtualFrame frame, Object[] arguments, int delta) {
        for (int i = 0; i < args.length; i++) {
            arguments[i + delta] = args[i].execute(frame);
        }
        return arguments;
    }

    @ExplodeLoop
    @SuppressWarnings("unchecked")
    static Object[] resumeSpreadArguments(VirtualFrame frame, JavaScriptNode[] argumentNodes, Object function, Object receiver, int offset,
                    WithObjectState resumable, int stateSlot, ArgumentsState state) {
        assert offset == 0 || offset == JSArguments.RUNTIME_ARGUMENT_COUNT;
        SimpleArrayList<Object> args;
        int start;
        if (state == null) {
            args = SimpleArrayList.create((long) offset + argumentNodes.length + JSConfig.SpreadArgumentPlaceholderCount);
            if (offset != 0) {
                args.addUnchecked(receiver);
                args.addUnchecked(function);
            }
            start = 0;
        } else {
            args = (SimpleArrayList<Object>) state.arguments();
            start = state.argumentIndex();
        }
        for (int i = 0; i < argumentNodes.length; i++) {
            if (i >= start) {
                try {
                    JavaScriptNode argument = argumentNodes[i];
                    if (argument instanceof SpreadArgumentNode spread) {
                        spread.executeToList(frame, args);
                    } else {
                        args.addUncached(argument.execute(frame));
                    }
                } catch (YieldException e) {
                    resumable.setState(frame, stateSlot, new ArgumentsState(function, receiver, i, args));
                    throw e;
                }
            }
        }
        return args.toArray();
    }

    record ArgumentsState(Object function, Object receiver, int argumentIndex, Object arguments) {
    }

    @Override
    protected AbstractFunctionArgumentsNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return new JSFunctionArgumentsNode(JavaScriptNode.cloneUninitialized(args, materializedTags));
    }

    @Override
    public void materializeInstrumentableArguments() {
        for (int i = 0; i < args.length; i++) {
            if (!(args[i] instanceof SpreadArgumentNode) && !args[i].isInstrumentable()) {
                args[i] = insert(JSInputGeneratingNodeWrapper.create(args[i]));
            }
        }
    }

}

class JSFunctionZeroArgumentsNode extends AbstractFunctionArgumentsNode {
    protected JSFunctionZeroArgumentsNode() {
    }

    @Override
    public int getCount(VirtualFrame frame) {
        return 0;
    }

    @Override
    JavaScriptNode getArgumentNode(int index) {
        throw Errors.shouldNotReachHere();
    }

    @Override
    public Object[] executeFillObjectArray(VirtualFrame frame, Object[] arguments, int delta) {
        return arguments;
    }

    @Override
    protected AbstractFunctionArgumentsNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return new JSFunctionZeroArgumentsNode();
    }

    @Override
    public void materializeInstrumentableArguments() {
        // No-op
    }

}

class JSFunctionOneArgumentNode extends AbstractFunctionArgumentsNode {
    @Child private JavaScriptNode child;

    protected JSFunctionOneArgumentNode(JavaScriptNode child) {
        this.child = child;
    }

    public static AbstractFunctionArgumentsNode create(JavaScriptNode child) {
        return new JSFunctionOneArgumentNode(child);
    }

    @Override
    public int getCount(VirtualFrame frame) {
        return 1;
    }

    @Override
    JavaScriptNode getArgumentNode(int index) {
        assert index == 0;
        return child;
    }

    @Override
    public Object[] executeFillObjectArray(VirtualFrame frame, Object[] arguments, int delta) {
        arguments[delta] = child.execute(frame);
        return arguments;
    }

    @Override
    protected AbstractFunctionArgumentsNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return new JSFunctionOneArgumentNode(JavaScriptNode.cloneUninitialized(child, materializedTags));
    }

    @Override
    public void materializeInstrumentableArguments() {
        if (!child.isInstrumentable()) {
            child = insert(JSInputGeneratingNodeWrapper.create(child));
        }
    }
}

abstract class SpreadFunctionArgumentsNode extends JSFunctionArgumentsNode {

    protected SpreadFunctionArgumentsNode(JavaScriptNode[] args) {
        super(args);
    }

    @Override
    public int getCount(VirtualFrame frame) {
        return args.length;
    }

    @Override
    JavaScriptNode[] getSpreadArgumentNodes() {
        return args;
    }

    @ExplodeLoop
    @Specialization
    protected final Object[] fillObjectArray(VirtualFrame frame, Object[] arguments, int fixedArgumentsLength,
                    @Cached InlinedBranchProfile growBranch) {
        // assume size that avoids growing
        SimpleArrayList<Object> argList = SimpleArrayList.create((long) fixedArgumentsLength + args.length + JSConfig.SpreadArgumentPlaceholderCount);
        for (int i = 0; i < fixedArgumentsLength; i++) {
            argList.addUnchecked(arguments[i]);
        }
        for (int i = 0; i < args.length; i++) {
            if (args[i] instanceof SpreadArgumentNode) {
                ((SpreadArgumentNode) args[i]).executeToList(frame, argList);
            } else {
                argList.add(args[i].execute(frame), this, growBranch);
            }
        }
        return argList.toArray();
    }

    @Override
    protected AbstractFunctionArgumentsNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return SpreadFunctionArgumentsNodeGen.create(JavaScriptNode.cloneUninitialized(args, materializedTags));
    }
}
