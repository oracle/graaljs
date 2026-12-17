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
package com.oracle.truffle.js.decorators;

import java.util.Objects;
import java.util.Set;

import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.instrumentation.Tag;
import com.oracle.truffle.api.nodes.ExplodeLoop;
import com.oracle.truffle.js.nodes.JavaScriptNode;
import com.oracle.truffle.js.nodes.control.ResumableNode;
import com.oracle.truffle.js.nodes.control.YieldException;

public class DecoratorListEvaluationNode extends JavaScriptNode implements ResumableNode.WithObjectState {

    @Children private JavaScriptNode[] decorators;

    public static DecoratorListEvaluationNode create(JavaScriptNode[] decorators) {
        return new DecoratorListEvaluationNode(decorators);
    }

    DecoratorListEvaluationNode(JavaScriptNode[] decorators) {
        this.decorators = Objects.requireNonNull(decorators);
    }

    @Override
    public Object[] execute(VirtualFrame frame) {
        return evaluate(frame, new Object[decorators.length], 0, -1);
    }

    @Override
    public Object[] resume(VirtualFrame frame, int stateSlot) {
        if (getStateAndReset(frame, stateSlot) instanceof State state) {
            return evaluate(frame, state.values, state.index, stateSlot);
        }
        return evaluate(frame, new Object[decorators.length], 0, stateSlot);
    }

    @ExplodeLoop
    private Object[] evaluate(VirtualFrame frame, Object[] values, int startIndex, int stateSlot) {
        int i = 0;
        try {
            for (; i < decorators.length; i++) {
                if (i >= startIndex) {
                    values[decorators.length - i - 1] = decorators[i].execute(frame);
                }
            }
        } catch (YieldException e) {
            setState(frame, stateSlot, new State(values, i));
            throw e;
        }
        return values;
    }

    @Override
    protected JavaScriptNode copyUninitialized(Set<Class<? extends Tag>> materializedTags) {
        return new DecoratorListEvaluationNode(cloneUninitialized(decorators, materializedTags));
    }

    private record State(Object[] values, int index) {
    }
}
