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

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.stream.IntStream;

import com.oracle.js.parser.ir.Module.ImportPhase;
import com.oracle.js.parser.ir.Module.ModuleRequest;
import com.oracle.truffle.api.bytecode.BytecodeLabel;
import com.oracle.truffle.api.bytecode.BytecodeLocal;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.object.HiddenKey;
import com.oracle.truffle.api.source.Source;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.nodes.JSFrameDescriptor;
import com.oracle.truffle.js.nodes.JSFrameSlot;
import com.oracle.truffle.js.nodes.NodeFactory.BinaryOperation;
import com.oracle.truffle.js.nodes.NodeFactory.UnaryOperation;
import com.oracle.truffle.js.nodes.access.ArrayLiteralNode;
import com.oracle.truffle.js.nodes.access.ArrayLiteralNode.ArrayContentType;
import com.oracle.truffle.js.nodes.access.DeclareGlobalFunctionNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalLexicalVariableNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalNode;
import com.oracle.truffle.js.nodes.access.DeclareGlobalVariableNode;
import com.oracle.truffle.js.nodes.access.GlobalDeclarationInstantiationNode;
import com.oracle.truffle.js.nodes.access.PropertyNode;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNodeGen;
import com.oracle.truffle.js.nodes.control.BreakTarget;
import com.oracle.truffle.js.nodes.control.ContinueTarget;
import com.oracle.truffle.js.nodes.function.AbstractBodyNode;
import com.oracle.truffle.js.nodes.function.FunctionRootNode;
import com.oracle.truffle.js.nodes.function.JSFunctionExpressionNode;
import com.oracle.truffle.js.parser.env.FunctionEnvironment.JumpTargetCloseable;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSConfig;
import com.oracle.truffle.js.runtime.JSContext;
import com.oracle.truffle.js.runtime.JSErrorType;
import com.oracle.truffle.js.runtime.JavaScriptRootNode;
import com.oracle.truffle.js.runtime.SafeInteger;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionData;
import com.oracle.truffle.js.runtime.objects.Null;
import com.oracle.truffle.js.runtime.objects.ScriptOrModule;
import com.oracle.truffle.js.runtime.objects.Undefined;
import com.oracle.truffle.js.runtime.util.InternalSlotId;

@SuppressWarnings({"static-method", "unused"})
public final class BytecodeFactory {

    private static final BytecodeFactory FACTORY = new BytecodeFactory();
    static boolean UseTeeLocal = false;

    private BytecodeFactory() {
    }

    record SpreadExpr(ParseResult.Expr delegate) implements ParseResult.Expr {
        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            delegate.accept(b);
        }
    }

    public ParseResult.Expr createUnary(UnaryOperation operation, ParseResult.Expr operand) {
        switch (operation) {
            case BITWISE_COMPLEMENT:
                return b -> {
                    b.beginComplement();
                    operand.accept(b);
                    b.endComplement();
                };
            case MINUS:
                return b -> {
                    b.beginUnaryMinus();
                    operand.accept(b);
                    b.endUnaryMinus();
                };
            case PLUS:
                return b -> {
                    b.beginUnaryPlus();
                    operand.accept(b);
                    b.endUnaryPlus();
                };
            case NOT:
                return b -> {
                    b.beginNot();
                    operand.accept(b);
                    b.endNot();
                };
            case TYPE_OF:
                return b -> {
                    b.beginTypeof();
                    operand.accept(b);
                    b.endTypeof();
                };
            case VOID:
                return createDual(operand, createConstantUndefined());
            default:
                throw new IllegalArgumentException();
        }
    }

    public ParseResult.Expr createLocalVarInc(UnaryOperation operation, JSFrameSlot frameSlot, boolean hasTemporalDeadZone, LoadScopeFrame scopeFrameNode) {
        boolean isPostfix;
        boolean isAddition;
        switch (operation) {
            case POSTFIX_LOCAL_INCREMENT -> {
                isPostfix = true;
                isAddition = true;
            }
            case POSTFIX_LOCAL_DECREMENT -> {
                isPostfix = true;
                isAddition = false;
            }
            case PREFIX_LOCAL_INCREMENT -> {
                isPostfix = false;
                isAddition = true;
            }
            case PREFIX_LOCAL_DECREMENT -> {
                isPostfix = false;
                isAddition = false;
            }
            default -> throw Errors.shouldNotReachHereUnexpectedValue(operation);
        }
        if (scopeFrameNode == LoadScopeFrame.current()) {
            return createCurrentLocalVarInc(frameSlot, hasTemporalDeadZone, isAddition, isPostfix);
        } else {
            return createScopeVarInc(frameSlot, hasTemporalDeadZone, scopeFrameNode, isAddition, isPostfix);
        }
    }

    private ParseResult.Expr createCurrentLocalVarInc(JSFrameSlot frameSlot, boolean hasTemporalDeadZone, boolean isAddition, boolean isPostfix) {
        return b -> {
            b.beginLocalVarInc(frameSlot.getBytecodeLocal(), isAddition, isPostfix);
            emitReadFrameSlot(b, frameSlot, LoadScopeFrame.current(), hasTemporalDeadZone);
            b.endLocalVarInc();
        };
    }

    private ParseResult.Expr createScopeVarInc(JSFrameSlot frameSlot, boolean hasTemporalDeadZone, LoadScopeFrame scopeFrameNode, boolean isAddition, boolean isPostfix) {
        return b -> {
            b.beginScopeVarInc(frameSlot.getIndex(), isAddition, isPostfix);
            scopeFrameNode.accept(b);
            emitReadFrameSlot(b, frameSlot, scopeFrameNode, hasTemporalDeadZone);
            b.endScopeVarInc();
        };
    }

    public ParseResult.Expr createToNumericOperand(ParseResult.Expr operand) {
        return b -> {
            b.beginToNumeric();
            operand.accept(b);
            b.endToNumeric();
        };
    }

    public ParseResult.Expr createDual(ParseResult.Expr left, ParseResult.Expr right) {
        return b -> {
            b.beginBlock();
            // Let the block discard the value after expression tags have observed it.
            left.accept(b);
            right.accept(b);
            b.endBlock();
        };
    }

    public ParseResult.Expr createDual(ParseResult.Void left, ParseResult.Expr right) {
        return left.andThen(right);
    }

    public ParseResult.Expr createTruncatedBinary(BinaryOperation operation, ParseResult.Expr left, ParseResult.Expr right) {
        return switch (operation) {
            case ADD -> b -> {
                b.beginAddTrunc();
                left.accept(b);
                right.accept(b);
                b.endAddTrunc();
            };
            case SUBTRACT -> b -> {
                b.beginSubtractTrunc();
                left.accept(b);
                right.accept(b);
                b.endSubtractTrunc();
            };
            default -> throw new IllegalArgumentException("Operation cannot be truncated: " + operation);
        };
    }

    public ParseResult.Expr createBinary(BinaryOperation operation, ParseResult.Expr left, ParseResult.Expr right) {
        switch (operation) {
            case ADD:
                return b -> {
                    b.beginAdd();
                    left.accept(b);
                    right.accept(b);
                    b.endAdd();
                };
            case SUBTRACT:
                return b -> {
                    b.beginSubtract();
                    left.accept(b);
                    right.accept(b);
                    b.endSubtract();
                };
            case MULTIPLY:
                return b -> {
                    b.beginMultiply();
                    left.accept(b);
                    right.accept(b);
                    b.endMultiply();
                };
            case EXPONENTIATE:
                return b -> {
                    b.beginExp();
                    left.accept(b);
                    right.accept(b);
                    b.endExp();
                };
            case DIVIDE:
                return b -> {
                    b.beginDivide();
                    left.accept(b);
                    right.accept(b);
                    b.endDivide();
                };
            case MODULO:
                return b -> {
                    b.beginModulo();
                    left.accept(b);
                    right.accept(b);
                    b.endModulo();
                };
            case EQUAL:
                return ParseResult.bool(b -> {
                    b.beginEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endEqual();
                });
            case NOT_EQUAL:
                return ParseResult.bool(b -> {
                    b.beginNot();
                    b.beginEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endEqual();
                    b.endNot();
                });
            case IDENTICAL:
                return ParseResult.bool(b -> {
                    b.beginStrictEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endStrictEqual();
                });
            case NOT_IDENTICAL:
                return ParseResult.bool(b -> {
                    b.beginNot();
                    b.beginStrictEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endStrictEqual();
                    b.endNot();
                });
            case GREATER:
                return ParseResult.bool(b -> {
                    b.beginGreaterThan();
                    left.accept(b);
                    right.accept(b);
                    b.endGreaterThan();
                });
            case GREATER_OR_EQUAL:
                return ParseResult.bool(b -> {
                    b.beginGreaterOrEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endGreaterOrEqual();
                });
            case LESS:
                return ParseResult.bool(b -> {
                    b.beginLessThan();
                    left.accept(b);
                    right.accept(b);
                    b.endLessThan();
                });
            case LESS_OR_EQUAL:
                return ParseResult.bool(b -> {
                    b.beginLessOrEqual();
                    left.accept(b);
                    right.accept(b);
                    b.endLessOrEqual();
                });
            case LOGICAL_AND:
                return b -> {
                    b.beginBoolAnd();
                    left.accept(b);
                    right.accept(b);
                    b.endBoolAnd();
                };
            case LOGICAL_OR:
                return b -> {
                    b.beginBoolOr();
                    left.accept(b);
                    right.accept(b);
                    b.endBoolOr();
                };
            case NULLISH_COALESCING:
                return b -> {
                    b.beginNullishCoalescing();
                    left.accept(b);
                    right.accept(b);
                    b.endNullishCoalescing();
                };
            case BITWISE_AND:
                return b -> {
                    b.beginBitwiseAnd();
                    left.accept(b);
                    right.accept(b);
                    b.endBitwiseAnd();
                };
            case BITWISE_OR:
                return b -> {
                    b.beginBitwiseOr();
                    left.accept(b);
                    right.accept(b);
                    b.endBitwiseOr();
                };
            case BITWISE_XOR:
                return b -> {
                    b.beginBitwiseXor();
                    left.accept(b);
                    right.accept(b);
                    b.endBitwiseXor();
                };
            case BITWISE_LEFT_SHIFT:
                return b -> {
                    b.beginLeftShift();
                    left.accept(b);
                    right.accept(b);
                    b.endLeftShift();
                };
            case BITWISE_RIGHT_SHIFT:
                return b -> {
                    b.beginRightShift();
                    left.accept(b);
                    right.accept(b);
                    b.endRightShift();
                };
            case BITWISE_UNSIGNED_RIGHT_SHIFT:
                if (right.constantValue() instanceof Integer rightValue) {
                    int shiftValue = rightValue & 0x1f;
                    if (shiftValue == 0) {
                        return b -> {
                            b.beginUnsignedRightShift0(rightValue);
                            left.accept(b);
                            b.endUnsignedRightShift0();
                        };
                    } else {
                        return b -> {
                            b.beginUnsignedRightShiftConst(shiftValue, rightValue);
                            left.accept(b);
                            b.endUnsignedRightShiftConst();
                        };
                    }
                }
                return b -> {
                    b.beginUnsignedRightShift();
                    left.accept(b);
                    right.accept(b);
                    b.endUnsignedRightShift();
                };
            case INSTANCEOF:
                return ParseResult.bool(b -> {
                    b.beginInstanceof();
                    left.accept(b);
                    right.accept(b);
                    b.endInstanceof();
                });
            case IN:
                return ParseResult.bool(b -> {
                    b.beginIn();
                    left.accept(b);
                    right.accept(b);
                    b.endIn();
                });
            case DUAL:
                return createDual(left, right);
            case INCREMENT:
                return b -> {
                    b.beginAddSubNumericUnit(true, false);
                    left.accept(b);
                    b.endAddSubNumericUnit();
                };
            case DECREMENT:
                return b -> {
                    b.beginAddSubNumericUnit(false, false);
                    left.accept(b);
                    b.endAddSubNumericUnit();
                };
            default:
                throw new IllegalArgumentException();
        }
    }

    public ParseResult.Expr createTypeofEquals(ParseResult.Expr subject, TruffleString typeString) {
        return (b) -> {
            b.beginTypeofEquals(typeString);
            subject.accept(b);
            b.endTypeofEquals();
        };
    }

    public ParseResult.Expr createNotUndefinedOr(ParseResult.Expr left, ParseResult.Expr right) {
        return (b) -> {
            b.beginNotUndefinedOr();
            left.accept(b);
            right.accept(b);
            b.endNotUndefinedOr();
        };
    }

    public ParseResult.Expr createConstant(Object value) {
        return ParseResult.Expr.ofConstant(b -> b.emitLoadConstant(value), value);
    }

    public ParseResult.Bool createConstantBoolean(boolean value) {
        return ParseResult.bool(createConstant(value));
    }

    public ParseResult.Expr createConstantInteger(int value) {
        return createConstant(value);
    }

    public ParseResult.Expr createConstantSafeInteger(long value) {
        return ParseResult.Expr.ofConstant(b -> b.emitConstSafeInteger(value), SafeInteger.valueOf(value));
    }

    public ParseResult.Expr createConstantDouble(double value) {
        return createConstant(value);
    }

    public ParseResult.Expr createConstantString(TruffleString value) {
        return createConstant(value);
    }

    public ParseResult.Expr createConstantUndefined() {
        return loadUndefined();
    }

    public ParseResult.Expr createConstantNull() {
        return loadNull();
    }

    private ParseResult.Expr loadUndefined() {
        return ParseResult.undefined();
    }

    private ParseResult.Expr loadNull() {
        return ParseResult.Expr.ofConstant(b -> b.emitLoadJSNull(), Null.instance);
    }

    public ParseResult.Expr loadJavaNull() {
        return ParseResult.Expr.ofConstant(b -> b.emitLoadNull(), null);
    }

    public ParseResult.Expr createIf(ParseResult.Expr condition, ParseResult.Expr pass, ParseResult.Expr fail) {
        if (fail == null) {
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginConditional();
                    createToBoolean(condition).accept(b);
                    pass.accept(b);
                    loadUndefined().accept(b);
                    b.endConditional();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginIfThen();
                    createToBoolean(condition).accept(b);
                    pass.accept(b);
                    b.endIfThen();
                }
            };
        } else {
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginConditional();
                    createToBoolean(condition).accept(b);
                    pass.accept(b);
                    fail.accept(b);
                    b.endConditional();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginIfThenElse();
                    createToBoolean(condition).accept(b);
                    pass.accept(b);
                    fail.accept(b);
                    b.endIfThenElse();
                }
            };
        }
    }

    // ##### Control nodes

    public ParseResult.Void createSwitch(ParseResult.Expr[] declarations, ParseResult.Expr[] caseExpressions, int[] jumptable, ParseResult.Expr[] statements) {
        return (b) -> {
            b.beginBlock();
            for (ParseResult.Expr expr : declarations) {
                expr.accept(b);
            }
            BytecodeLabel[] caseLabels = IntStream.range(0, caseExpressions.length).mapToObj(i -> b.createLabel()).toArray(BytecodeLabel[]::new);
            BytecodeLabel defaultLabel = b.createLabel();
            for (int i = 0; i < caseExpressions.length; i++) {
                ParseResult.Expr caseExpr = caseExpressions[i];
                BytecodeLabel caseLabel = caseLabels[i];
                b.beginIfThen();
                caseExpr.accept(b); // always boolean
                b.emitBranch(caseLabel);
                b.endIfThen();
            }
            b.emitBranch(defaultLabel);

            int defaultFrom = jumptable[jumptable.length - 1];
            int caseLabelsEmitted = 0;
            for (int statementIndex = 0; statementIndex < statements.length; statementIndex++) {
                if (statementIndex == defaultFrom) {
                    b.emitLabel(defaultLabel);
                    defaultFrom = -1;
                }
                while (caseLabelsEmitted < caseExpressions.length && jumptable[caseLabelsEmitted] == statementIndex) {
                    b.emitLabel(caseLabels[caseLabelsEmitted]);
                    caseLabelsEmitted++;
                }
                statements[statementIndex].accept(b);
            }
            // Emit any leftover labels for empty cases at the end.
            if (defaultFrom != -1) {
                b.emitLabel(defaultLabel);
            }
            while (caseLabelsEmitted < caseExpressions.length) {
                assert jumptable[caseLabelsEmitted] == statements.length : jumptable[caseLabelsEmitted];
                b.emitLabel(caseLabels[caseLabelsEmitted]);
                caseLabelsEmitted++;
            }
            assert caseLabelsEmitted == caseExpressions.length : caseLabelsEmitted;
            b.endBlock();
        };
    }

    public ParseResult.Void createLoopNode(ParseResult.Void repeatingNode) {
        return repeatingNode;
    }

    public ParseResult.Void createWhileDoRepeatingNode(ParseResult.Expr condition, ParseResult.Void body) {
        return b -> {
            b.beginWhile();
            createToBoolean(condition).accept(b);
            body.acceptVoid(b);
            b.endWhile();
        };
    }

    public ParseResult.Void createForOfRepeatingNode(ParseResult.Expr next, ParseResult.Void body) {
        return b -> {
            b.beginWhile();
            next.accept(b);
            body.acceptVoid(b);
            b.endWhile();
        };
    }

    public ParseResult.Void createWhileDo(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createDoWhileRepeatingNode(ParseResult.Expr condition, ParseResult.Void body) {
        return b -> {
            b.beginBlock();
            BytecodeLabel breakLabel = b.createLabel();
            b.beginWhile();
            createConstantBoolean(true).accept(b);
            b.beginBlock();
            body.acceptVoid(b);
            b.beginIfThen();
            b.beginNot();
            createToBoolean(condition).accept(b);
            b.endNot();
            b.emitBranch(breakLabel);
            b.endIfThen();
            b.endBlock();
            b.endWhile();
            b.emitLabel(breakLabel);
            b.endBlock();
        };
    }

    public ParseResult.Void createDoWhile(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createDesugaredFor(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createDesugaredForOf(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createDesugaredForIn(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createDesugaredForAwaitOf(ParseResult.Void loopNode) {
        return loopNode;
    }

    /**
     * Emits a for loop with per-iteration scope.
     */
    public ParseResult.Void createForRepeatingNode(ParseResult.Expr condition, ParseResult.Void body, ParseResult.Expr modify, FrameDescriptor frameDescriptor, ParseResult.Expr isFirstNode,
                    ParseResult.Expr setNotFirstNode, JSFrameSlot blockScopeSlot) {
        return b -> {
            b.beginBlock();
            BytecodeLocal blockScopeLocal = blockScopeSlot.getBytecodeLocal();

            BytecodeLocal outerPrevScopeLocal = b.createLocal("(outer-prev-scope)", null);
            b.beginStoreLocal(outerPrevScopeLocal);
            b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            b.endStoreLocal();
            b.emitCopyIterationScope(blockScopeLocal, frameDescriptor);
            b.beginTryFinally(() -> {
                b.beginRestoreIterationScope(blockScopeLocal);
                b.emitLoadLocal(outerPrevScopeLocal);
                b.endRestoreIterationScope();
            });
            b.beginBlock();
            BytecodeLabel loopExit = b.createLabel();

            b.beginWhile();
            createConstantBoolean(true).accept(b);
            b.beginBlock(); // while

            BytecodeLocal prevScopeLocal = b.createLocal("(prev-scope)", null);
            b.beginStoreLocal(prevScopeLocal);
            b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            b.endStoreLocal();
            b.emitCopyIterationScope(blockScopeLocal, frameDescriptor);
            b.beginTryFinally(() -> {
                b.beginExitIterationScope(blockScopeLocal, frameDescriptor);
                b.emitLoadLocal(prevScopeLocal);
                b.endExitIterationScope();
            });
            b.beginBlock(); // try-finally

            b.beginIfThenElse();
            isFirstNode.accept(b);
            setNotFirstNode.acceptVoid(b);
            modify.acceptVoid(b);
            b.endIfThenElse();

            b.beginIfThen();
            b.beginNot();
            createToBoolean(condition).accept(b);
            b.endNot();
            b.emitBranch(loopExit);
            b.endIfThen();

            body.acceptVoid(b);

            b.endBlock(); // try-finally
            b.endTryFinally();

            b.endBlock(); // while
            b.endWhile();

            b.emitLabel(loopExit);
            b.endBlock();
            b.endTryFinally();
            b.endBlock();
        };
    }

    public ParseResult.Void createFor(ParseResult.Void loopNode) {
        return loopNode;
    }

    public ParseResult.Void createBreak(JumpTargetCloseable<? extends BreakTarget> target) {
        return b -> b.emitBranch(target.getBreakLabel());
    }

    public ParseResult.Void createContinue(JumpTargetCloseable<? extends ContinueTarget> target) {
        return b -> b.emitBranch(target.getContinueLabel());
    }

    public ParseResult.Expr createLabel(ParseResult.Expr block, JumpTargetCloseable<?> target, BiConsumer<JumpTargetCloseable<?>, BytecodeLabel> setter) {
        return b -> {
            b.beginBlock();
            BytecodeLabel label = b.createLabel();
            setter.accept(target, label);
            BreakTarget semanticTarget = target.getTarget();
            String debugDesc = "(label:" + Objects.requireNonNullElse(semanticTarget.getLabel(), semanticTarget instanceof ContinueTarget ? "loop" : "switch") + ")";
            BytecodeLocal tempLocal = b.createLocal(debugDesc, null);
            try {
                b.beginStoreLocal(tempLocal);
                block.accept(b);
                b.endStoreLocal();
            } finally {
                setter.accept(target, null);
            }
            b.emitLabel(label);
            b.emitLoadLocal(tempLocal);
            b.endBlock();
        };
    }

    public ParseResult.Void createLabel(ParseResult.Void block, JumpTargetCloseable<?> target, BiConsumer<JumpTargetCloseable<?>, BytecodeLabel> setter) {
        return b -> {
            b.beginBlock();
            BytecodeLabel label = b.createLabel();
            setter.accept(target, label);
            try {
                block.acceptVoid(b);
            } finally {
                setter.accept(target, null);
            }
            b.emitLabel(label);
            b.endBlock();
        };
    }

    public ParseResult.Expr createEmpty() {
        return ParseResult.undefined();
    }

    public ParseResult.Expr createArrayHole() {
        return b -> b.emitLoadNull();
    }

    public ParseResult.Expr createBreakTarget(ParseResult.Expr block, JumpTargetCloseable<?> target) {
        return createLabel(block, target, JumpTargetCloseable::setBreakLabel);
    }

    public ParseResult.Void createBreakTarget(ParseResult.Void block, JumpTargetCloseable<?> target) {
        return createLabel(block, target, JumpTargetCloseable::setBreakLabel);
    }

    public ParseResult.Expr createContinueTarget(ParseResult.Expr block, JumpTargetCloseable<?> target) {
        return createLabel(block, target, JumpTargetCloseable::setContinueLabel);
    }

    public ParseResult.Void createContinueTarget(ParseResult.Void block, JumpTargetCloseable<?> target) {
        return createLabel(block, target, JumpTargetCloseable::setContinueLabel);
    }

    public ParseResult.Expr createDebugger() {
        return b -> b.emitDebugger();
    }

    public ParseResult.RepeatableExpr createLocal(JSFrameSlot frameSlot, int frameLevel, int scopeLevel) {
        return createReadFrameSlot(frameSlot, createScopeFrame(frameLevel, scopeLevel, null), false);
    }

    public ParseResult.RepeatableExpr createReadFrameSlot(JSFrameSlot frameSlot, LoadScopeFrame scope) {
        return createReadFrameSlot(frameSlot, scope, false);
    }

    public ParseResult.RepeatableExpr createReadFrameSlot(JSFrameSlot frameSlot, LoadScopeFrame scope, boolean hasTemporalDeadZone) {
        return b -> emitReadFrameSlot(b, frameSlot, scope, hasTemporalDeadZone);
    }

    private void emitReadFrameSlot(JSBytecodeRootNodeGen.Builder b, JSFrameSlot frameSlot, LoadScopeFrame scope, boolean hasTemporalDeadZone) {
        if (scope == LoadScopeFrame.current()) {
            if (hasTemporalDeadZone) {
                b.beginBlock();
                b.emitTemporalDeadZoneCheck(frameSlot.getBytecodeLocal());
            }
            b.emitLoadLocal(frameSlot.getBytecodeLocal());
            if (hasTemporalDeadZone) {
                b.endBlock();
            }
        } else {
            b.beginGetScopeLocal(frameSlot.getIndex());
            emitScopeFrame(b, frameSlot, scope, hasTemporalDeadZone);
            b.endGetScopeLocal();
        }
    }

    private static void emitScopeFrame(JSBytecodeRootNodeGen.Builder b, JSFrameSlot frameSlot, LoadScopeFrame scope, boolean hasTemporalDeadZone) {
        if (hasTemporalDeadZone) {
            b.beginScopeTemporalDeadZoneCheck(frameSlot.getIndex(), frameSlot.getIdentifier());
        }
        scope.accept(b);
        if (hasTemporalDeadZone) {
            b.endScopeTemporalDeadZoneCheck();
        }
    }

    public ParseResult.Expr createReadCurrentFrameSlot(JSFrameSlot frameSlot) {
        return b -> {
            b.emitLoadLocal(frameSlot.getBytecodeLocal());
        };
    }

    public ParseResult.Expr createWriteFrameSlot(JSFrameSlot frameSlot, LoadScopeFrame scope, ParseResult.Expr rhs) {
        return createWriteFrameSlot(frameSlot, scope, rhs, false);
    }

    public ParseResult.Expr createWriteFrameSlot(JSFrameSlot frameSlot, LoadScopeFrame scope, ParseResult.Expr rhs, boolean hasTemporalDeadZone) {
        if (scope == LoadScopeFrame.current()) {
            return emitTeeLocal(frameSlot, hasTemporalDeadZone ? b -> {
                b.beginCheckTDZValue(frameSlot.getBytecodeLocal());
                rhs.accept(b);
                b.endCheckTDZValue();
            } : rhs);
        }
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginTeeScopeLocal(frameSlot.getIndex());
                rhs.accept(b);
                emitScopeFrame(b, frameSlot, scope, hasTemporalDeadZone);
                b.endTeeScopeLocal();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetScopeLocal(frameSlot.getIndex());
                rhs.accept(b);
                emitScopeFrame(b, frameSlot, scope, hasTemporalDeadZone);
                b.endSetScopeLocal();
            }
        };
    }

    public ParseResult.Void emitStoreLocal(JSFrameSlot frameSlot, ParseResult.Expr rhs) {
        return b -> emitStoreLocal(b, frameSlot, rhs);
    }

    private void emitStoreLocal(JSBytecodeRootNodeGen.Builder b, JSFrameSlot frameSlot, ParseResult.Expr rhs) {
        b.beginStoreLocal(frameSlot.getBytecodeLocal());
        rhs.accept(b);
        b.endStoreLocal();
    }

    public ParseResult.Expr emitTeeLocal(JSFrameSlot frameSlot, ParseResult.Expr rhs) {
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                emitTeeLocal(b, frameSlot, rhs);
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                emitStoreLocal(b, frameSlot, rhs);
            }
        };
    }

    private void emitTeeLocal(JSBytecodeRootNodeGen.Builder b, JSFrameSlot frameSlot, ParseResult.Expr rhs) {
        if (UseTeeLocal) {
            b.beginTeeLocal(frameSlot.getBytecodeLocal());
            rhs.accept(b);
            b.endTeeLocal();
        } else {
            b.beginBlock();
            BytecodeLocal local = frameSlot.getBytecodeLocal();
            b.beginStoreLocal(local);
            rhs.accept(b);
            b.endStoreLocal();
            b.emitLoadLocal(local);
            b.endBlock();
        }
    }

    public ParseResult.Expr createWriteCurrentFrameSlot(JSFrameSlot frameSlot, ParseResult.Expr rhs) {
        return emitTeeLocal(frameSlot, rhs);
    }

    public record LoadScopeFrame(int frameLevel, int scopeLevel, JSFrameSlot blockScopeSlot, ParseResult.Expr loadScope) implements ParseResult.Expr {

        private static final LoadScopeFrame CURRENT = new LoadScopeFrame(0, 0, null, null);

        public static LoadScopeFrame current() {
            return CURRENT;
        }

        @Override
        public void accept(JSBytecodeRootNodeGen.Builder b) {
            Objects.requireNonNull(loadScope, "currentFrame").accept(b);
        }
    }

    public LoadScopeFrame createScopeFrame(int frameLevel, int scopeLevel, JSFrameSlot blockScopeSlot) {
        if (frameLevel == 0) {
            if (scopeLevel == 0) {
                if (blockScopeSlot != null) {
                    return new LoadScopeFrame(frameLevel, scopeLevel, blockScopeSlot, b -> {
                        b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
                    });
                }
                return LoadScopeFrame.current();
            }
            if (blockScopeSlot != null) {
                return new LoadScopeFrame(frameLevel, scopeLevel, blockScopeSlot, b -> {
                    for (int i = 0; i < scopeLevel; i++) {
                        b.beginGetScopeLocal(ScopeFrameNode.PARENT_SCOPE_SLOT_INDEX);
                    }
                    b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
                    for (int i = 0; i < scopeLevel; i++) {
                        b.endGetScopeLocal();
                    }
                });
            }
        } else if (scopeLevel == 0) {
            assert frameLevel > 0;
            return new LoadScopeFrame(frameLevel, scopeLevel, blockScopeSlot, b -> {
                b.emitGetEnclosingFunctionScope(frameLevel);
            });
        }
        return new LoadScopeFrame(frameLevel, scopeLevel, blockScopeSlot, b -> {
            for (int i = 0; i < scopeLevel; i++) {
                b.beginGetScopeLocal(ScopeFrameNode.PARENT_SCOPE_SLOT_INDEX);
            }
            if (frameLevel == 0) {
                b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            } else {
                b.emitGetEnclosingFunctionScope(frameLevel);
            }
            for (int i = 0; i < scopeLevel; i++) {
                b.endGetScopeLocal();
            }
        });
    }

    /** Check if the indices can be represented as closed range [slots[from], slots[to - 1]]. */
    private static boolean isIndexRange(int[] slots, int from, int to) {
        if (to - from >= 2) {
            for (int i = from + 1; i < to; i++) {
                if (slots[i - 1] != slots[i] - 1) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    /** Check if the indices can be represented as closed range [slots[from], slots[to - 1]]. */
    private static boolean isIndexRange(JSFrameSlot[] slots, int from, int to) {
        if (to - from >= 2) {
            for (int i = from + 1; i < to; i++) {
                if (slots[i - 1].getIndex() != slots[i].getIndex() - 1) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    public ParseResult.Void createClearScopeFrameSlots(LoadScopeFrame scope, int[] slots) {
        assert scope != LoadScopeFrame.current() : scope;
        return switch (slots.length) {
            case 0 -> ParseResult.empty();
            case 1 -> b -> {
                b.beginClearScopeFrameSlot(slots[0]);
                scope.accept(b);
                b.endClearScopeFrameSlot();
            };
            default -> b -> {
                for (int slot : slots) {
                    b.beginClearScopeFrameSlot(slot);
                    scope.accept(b);
                    b.endClearScopeFrameSlot();
                }
            };
        };
    }

    public ParseResult.Void createClearScopeFrameSlotRange(LoadScopeFrame scope, int start, int end) {
        assert scope != LoadScopeFrame.current() : scope;
        return switch (end - start) {
            case 0 -> ParseResult.empty();
            case 1 -> b -> {
                b.beginClearScopeFrameSlot(start);
                scope.accept(b);
                b.endClearScopeFrameSlot();
            };
            default -> b -> {
                b.beginClearScopeFrameSlotRange(start, end);
                scope.accept(b);
                b.endClearScopeFrameSlotRange();
            };
        };
    }

    public ParseResult.Void createClearScopeFrameSlots(LoadScopeFrame scope, int[] slots, int from, int to) {
        if (isIndexRange(slots, from, to)) {
            return createClearScopeFrameSlotRange(scope, slots[from], slots[to - 1] + 1);
        }
        return createClearScopeFrameSlots(scope, (from == 0 && to == slots.length) ? slots : Arrays.copyOfRange(slots, from, to));
    }

    public ParseResult.Void createClearFrameSlot(JSFrameSlot slot) {
        return b -> b.emitClearLocalFrameSlot(slot.getBytecodeLocal());
    }

    public ParseResult.Void createClearFrameSlots(LoadScopeFrame scope, JSFrameSlot[] slots, int from, int to) {
        assert scope == LoadScopeFrame.current() : scope;
        if (isIndexRange(slots, from, to)) {
            return switch (to - from) {
                case 0 -> ParseResult.empty();
                case 1 -> createClearFrameSlot(slots[0]);
                default -> b -> b.emitClearLocalFrameSlotRange(Arrays.stream(slots, from, to).map(JSFrameSlot::getBytecodeLocal).toArray(BytecodeLocal[]::new));
            };
        }
        return switch (to - from) {
            case 0 -> ParseResult.empty();
            case 1 -> createClearFrameSlot(slots[from]);
            default -> b -> {
                for (int i = from; i < to; i++) {
                    b.emitClearLocalFrameSlot(slots[i].getBytecodeLocal());
                }
            };
        };
    }

    public ParseResult.Void createThrow(ParseResult.Expr expression) {
        return b -> {
            b.beginThrow();
            expression.accept(b);
            b.endThrow();
        };
    }

    public ParseResult.Expr emitLoadException() {
        return b -> b.emitLoadException();
    }

    public ParseResult.Expr emitLoadExceptionAsErrorObject() {
        return emitGetErrorObject(emitLoadException());
    }

    public ParseResult.Expr emitGetErrorObject(ParseResult.Expr exception) {
        return b -> {
            b.beginGetErrorObject();
            exception.accept(b);
            b.endGetErrorObject();
        };
    }

    public ParseResult.Void createTryCatch(ParseResult.Void tryNode, ParseResult.Void catchBlock, ParseResult.Void writeErrorVar,
                    Function<ParseResult.Void, ParseResult.Void> blockScope,
                    ParseResult.Void destructuring, ParseResult.Expr conditionExpression) {
        ParseResult.Void catchHandler = blockScope.apply(b -> {
            b.beginBlock();
            if (writeErrorVar != null) {
                writeErrorVar.acceptVoid(b);
            }
            if (destructuring != null) {
                destructuring.acceptVoid(b);
            }
            if (conditionExpression == null) {
                catchBlock.acceptVoid(b);
            } else {
                b.beginIfThenElse();
                createToBoolean(conditionExpression).accept(b);
                catchBlock.acceptVoid(b);
                createThrow(emitLoadException()).acceptVoid(b); // rethrow
                b.endIfThenElse();
            }
            b.endBlock();
        });

        return b -> {
            b.beginTryCatch();
            tryNode.acceptVoid(b);
            catchHandler.acceptVoid(b);
            b.endTryCatch();
        };
    }

    public ParseResult.Void createTryFinally(ParseResult.Void tryNode, ParseResult.Void finallyBlock) {
        return b -> {
            b.beginTryFinally(() -> finallyBlock.acceptVoid(b));
            tryNode.acceptVoid(b);
            b.endTryFinally();
        };
    }

    public ParseResult.Expr createFunctionCall(ParseResult.Expr function, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength) {
        return emitFunctionCall(function, arguments, functionSourceIndex, functionSourceLength);
    }

    public ParseResult.Expr createFunctionInvoke(ParseResult.Expr function, ParseResult.Expr receiver, ParseResult.Expr[] arguments,
                    int functionSourceIndex, int functionSourceLength) {
        return createFunctionInvoke(function, receiver, arguments, Undefined.instance, functionSourceIndex, functionSourceLength);
    }

    public ParseResult.Expr createFunctionInvoke(ParseResult.Expr function, ParseResult.Expr receiver, ParseResult.Expr[] arguments, Object propertyKey,
                    int functionSourceIndex, int functionSourceLength) {
        return emitFunctionInvoke(function, receiver, arguments, propertyKey, functionSourceIndex, functionSourceLength);
    }

    private ParseResult.Expr emitFunctionCall(ParseResult.Expr function, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength) {
        return b -> {
            if (hasSpreadArgument(arguments)) {
                b.beginCallVarargsMethod(functionSourceIndex, functionSourceLength);
                function.accept(b);
                createFunctionArguments(arguments).accept(b);
                b.endCallVarargsMethod();
                return;
            }
            switch (arguments.length) {
                case 0 -> {
                    b.beginCallNullaryMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallNullaryMethod();
                }
                case 1 -> {
                    b.beginCallUnaryMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallUnaryMethod();
                }
                case 2 -> {
                    b.beginCallBinaryMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallBinaryMethod();
                }
                case 3 -> {
                    b.beginCallTernaryMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallTernaryMethod();
                }
                case 4 -> {
                    b.beginCallQuaternaryMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallQuaternaryMethod();
                }
                default -> {
                    b.beginCallVariadicMethod(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endCallVariadicMethod();
                }
            }
        };
    }

    private ParseResult.Expr emitFunctionInvoke(ParseResult.Expr function, ParseResult.Expr target, ParseResult.Expr[] arguments, Object propertyKey,
                    int functionSourceIndex, int functionSourceLength) {
        return b -> {
            if (hasSpreadArgument(arguments)) {
                b.beginInvokeVarargsMethod(propertyKey, functionSourceIndex, functionSourceLength);
                function.accept(b);
                target.accept(b);
                createFunctionArguments(arguments).accept(b);
                b.endInvokeVarargsMethod();
                return;
            }
            switch (arguments.length) {
                case 0 -> {
                    b.beginInvokeNullaryMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeNullaryMethod();
                }
                case 1 -> {
                    b.beginInvokeUnaryMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeUnaryMethod();
                }
                case 2 -> {
                    b.beginInvokeBinaryMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeBinaryMethod();
                }
                case 3 -> {
                    b.beginInvokeTernaryMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeTernaryMethod();
                }
                case 4 -> {
                    b.beginInvokeQuaternaryMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeQuaternaryMethod();
                }
                default -> {
                    b.beginInvokeVariadicMethod(propertyKey, functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endInvokeVariadicMethod();
                }
            }
        };
    }

    public ParseResult.Expr createDirectEvalCall(Object currEnv, JSFrameSlot blockScopeSlot, ParseResult.Expr function, ParseResult.Expr receiver, ParseResult.Expr thisNode,
                    ParseResult.Expr[] arguments) {
        return b -> {
            b.beginDirectEvalCall(currEnv);
            function.accept(b);
            receiver.accept(b);
            thisNode.accept(b);
            if (blockScopeSlot == null) {
                loadJavaNull().accept(b);
            } else {
                b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            }
            emitVariadicOperands(arguments, b);
            b.endDirectEvalCall();
        };
    }

    public ParseResult.Expr createFunctionCallWithNewTarget(ParseResult.Expr function, ParseResult.Expr target, ParseResult.Expr[] arguments) {
        return createFunctionCallWithNewTarget(function, target, arguments, -1, 0);
    }

    public ParseResult.Expr createFunctionCallWithNewTarget(ParseResult.Expr function, ParseResult.Expr target, ParseResult.Expr[] arguments,
                    int functionSourceIndex, int functionSourceLength) {
        return b -> {
            if (hasSpreadArgument(arguments)) {
                b.beginNewTargetVarargs(functionSourceIndex, functionSourceLength);
                function.accept(b);
                target.accept(b);
                createFunctionArguments(arguments).accept(b);
                b.endNewTargetVarargs();
                return;
            }
            switch (arguments.length) {
                case 0 -> {
                    b.beginNewTargetNullary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewTargetNullary();
                }
                case 1 -> {
                    b.beginNewTargetUnary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewTargetUnary();
                }
                case 2 -> {
                    b.beginNewTargetBinary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewTargetBinary();
                }
                default -> {
                    b.beginNewTargetVariadic(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    target.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewTargetVariadic();
                }
            }
        };
    }

    public ParseResult.Expr createFunctionArguments(ParseResult.Expr[] arguments) {
        if (hasSpreadArgument(arguments)) {
            return createFunctionArgumentsArray(arguments);
        }
        return b -> {
            for (ParseResult.Expr arg : arguments) {
                arg.accept(b);
            }
        };
    }

    public ParseResult.Expr createFunctionArgumentsArray(ParseResult.Expr[] arguments) {
        return b -> {
            b.beginCheckedSpreadArguments();
            emitVariadicOperands(arguments, b);
            b.endCheckedSpreadArguments();
        };
    }

    private static void emitVariadicOperands(ParseResult.Expr[] operands, JSBytecodeRootNodeGen.Builder b) {
        for (ParseResult.Expr operand : operands) {
            // Keep the variadic return immediately inside its consumer, outside source/tag wrappers.
            if (operand.stripTags() instanceof SpreadExpr) {
                b.beginSpread();
                operand.accept(b);
                b.endSpread();
            } else {
                operand.accept(b);
            }
        }
    }

    static boolean hasSpreadArgument(ParseResult.Expr[] arguments) {
        for (ParseResult.Expr arg : arguments) {
            if (arg.stripTags() instanceof SpreadExpr) {
                return true;
            }
        }
        return false;
    }

    public ParseResult.Expr createNew(ParseResult.Expr function, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength) {
        assert !(function instanceof PropertyNode) || !((PropertyNode) function).isMethod();
        return b -> {
            if (hasSpreadArgument(arguments)) {
                b.beginNewVarargs(functionSourceIndex, functionSourceLength);
                function.accept(b);
                createFunctionArguments(arguments).accept(b);
                b.endNewVarargs();
                return;
            }
            switch (arguments.length) {
                case 0 -> {
                    b.beginNewNullary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewNullary();
                }
                case 1 -> {
                    b.beginNewUnary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewUnary();
                }
                case 2 -> {
                    b.beginNewBinary(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewBinary();
                }
                default -> {
                    b.beginNewVariadic(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewVariadic();
                }
            }
        };
    }

    public ParseResult.Expr createNewNashorn(ParseResult.Expr function, ParseResult.Expr[] arguments, int functionSourceIndex, int functionSourceLength) {
        assert !(function instanceof PropertyNode) || !((PropertyNode) function).isMethod();
        return b -> {
            if (hasSpreadArgument(arguments)) {
                b.beginNewVarargsNashorn(functionSourceIndex, functionSourceLength);
                function.accept(b);
                createFunctionArguments(arguments).accept(b);
                b.endNewVarargsNashorn();
                return;
            }
            switch (arguments.length) {
                case 0 -> {
                    b.beginNewNullaryNashorn(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewNullaryNashorn();
                }
                case 1 -> {
                    b.beginNewUnaryNashorn(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewUnaryNashorn();
                }
                default -> {
                    b.beginNewVariadicNashorn(functionSourceIndex, functionSourceLength);
                    function.accept(b);
                    createFunctionArguments(arguments).accept(b);
                    b.endNewVariadicNashorn();
                }
            }
        };
    }

    // ##### Argument nodes

    public ParseResult.RepeatableExpr createAccessThis() {
        return b -> b.emitGetThis();
    }

    public ParseResult.Expr createAccessAndPrepareThis() {
        return b -> b.emitGetAndPrepareThis();
    }

    public ParseResult.RepeatableExpr createAccessCallee(int level) {
        if (level == 0) {
            return b -> b.emitGetCallee();
        } else {
            return b -> {
                b.beginGetScopeCallee();
                createScopeFrame(level, 0, null).accept(b);
                b.endGetScopeCallee();
            };
        }
    }

    public ParseResult.RepeatableExpr createAccessLexicalThis() {
        return b -> b.emitGetLexicalThis();
    }

    public ParseResult.RepeatableExpr createAccessArgument(int index) {
        return b -> b.emitLoadArgumentOptional(index);
    }

    public ParseResult.Expr createAccessRestArgument(int index) {
        return b -> b.emitLoadRestArguments(index);
    }

    public ParseResult.RepeatableExpr createAccessNewTarget() {
        return b -> b.emitGetNewTarget();
    }

    public ParseResult.RepeatableExpr createAccessFrameArgument(LoadScopeFrame accessFrame, int argIndex) {
        return (b) -> {
            if (accessFrame == LoadScopeFrame.current()) {
                b.emitLoadArgument(JSArguments.RUNTIME_ARGUMENT_COUNT + argIndex);
            } else {
                b.beginLoadScopeArgument(argIndex);
                accessFrame.accept(b);
                b.endLoadScopeArgument();
            }
        };
    }

    public ParseResult.Expr createAccessHomeObject() {
        return b -> b.emitGetHomeObject();
    }

    // ##### Element nodes

    public ParseResult.Expr createReadElementNode(@SuppressWarnings("unused") JSContext context, ParseResult.Expr target, ParseResult.Expr element) {
        return (b) -> {
            b.beginReadElement();
            target.accept(b);
            element.accept(b);
            b.endReadElement();
        };
    }

    public ParseResult.Expr createReadElementWithReceiver(ParseResult.Expr target, ParseResult.Expr element, ParseResult.Expr receiver) {
        return (b) -> {
            b.beginReadElementWithReceiver();
            target.accept(b);
            element.accept(b);
            receiver.accept(b);
            b.endReadElementWithReceiver();
        };
    }

    public ParseResult.Expr createWriteElementNode(ParseResult.Expr targetNode, ParseResult.Expr indexNode, ParseResult.Expr valueNode, boolean isStrict) {
        return (b) -> {
            b.beginWriteElement(isStrict);
            targetNode.accept(b);
            indexNode.accept(b);
            valueNode.accept(b);
            b.endWriteElement();
        };
    }

    public ParseResult.Expr createWriteElementWithReceiver(ParseResult.Expr targetNode, ParseResult.Expr indexNode, ParseResult.Expr valueNode, ParseResult.Expr receiverNode, boolean isStrict,
                    boolean superProperty) {
        return (b) -> {
            b.beginWriteElementWithReceiver(isStrict, superProperty);
            targetNode.accept(b);
            indexNode.accept(b);
            receiverNode.accept(b);
            valueNode.accept(b);
            b.endWriteElementWithReceiver();
        };
    }

    // ##### Property nodes

    public ParseResult.Expr createReadProperty(JSContext context, ParseResult.Expr base, TruffleString propertyName) {
        return createReadProperty(context, base, propertyName, false);
    }

    public ParseResult.Expr createReadProperty(@SuppressWarnings("unused") JSContext context, ParseResult.Expr base, TruffleString propertyName, boolean method) {
        if (method) {
            return b -> {
                b.beginGetMethod(propertyName);
                base.accept(b);
                b.endGetMethod();
            };
        } else {
            return b -> {
                b.beginGetProperty(propertyName);
                base.accept(b);
                b.endGetProperty();
            };
        }
    }

    public ParseResult.Expr createReadPropertyWithReceiver(ParseResult.Expr base, TruffleString propertyName, boolean method, ParseResult.Expr receiver) {
        return b -> {
            b.beginGetPropertyWithReceiver(propertyName);
            base.accept(b);
            receiver.accept(b);
            b.endGetPropertyWithReceiver();
        };
    }

    public ParseResult.Expr createReadPropertyForCall(ParseResult.Expr base, TruffleString propertyName) {
        return (b) -> {
            b.beginGetPropertyForCall(propertyName);
            base.accept(b);
            b.endGetPropertyForCall();
        };
    }

    public ParseResult.Expr createWriteProperty(ParseResult.Expr target, TruffleString name, ParseResult.Expr rhs, boolean strictMode) {
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetProperty(name, strictMode);
                target.accept(b);
                rhs.accept(b);
                b.endSetProperty();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetPropertyVoid(name, strictMode);
                target.accept(b);
                rhs.accept(b);
                b.endSetPropertyVoid();
            }
        };
    }

    public ParseResult.Expr createSuperWritePropertyWithReceiver(ParseResult.Expr target, TruffleString name, ParseResult.Expr rhs, ParseResult.Expr receiver, boolean strictMode) {
        return (b) -> {
            b.beginSuperSetPropertyWithReceiver(name, strictMode);
            target.accept(b);
            receiver.accept(b);
            rhs.accept(b);
            b.endSuperSetPropertyWithReceiver();
        };
    }

    public ParseResult.Expr createGetHiddenProperty(ParseResult.Expr target, HiddenKey key) {
        return b -> {
            b.beginGetHiddenProperty(key);
            target.accept(b);
            b.endGetHiddenProperty();
        };
    }

    public ParseResult.Expr createSetHiddenProperty(ParseResult.Expr target, HiddenKey key, ParseResult.Expr rhs) {
        return (b) -> {
            b.beginSetHiddenProperty(key);
            target.accept(b);
            rhs.accept(b);
            b.endSetHiddenProperty();
        };
    }

    public ParseResult.Expr createWriteConstantVariable(ParseResult.Expr rhs, boolean doThrow, Object name) {
        return (b) -> {
            b.beginWriteConstantVariable(doThrow, name);
            rhs.accept(b);
            b.endWriteConstantVariable();
        };
    }

    public ParseResult.Expr createReadGlobalProperty(JSContext context, TruffleString name, boolean required) {
        if (context.isOptionNashornCompatibilityMode()) {
            if (Strings.equals(name, Strings.GLOBAL__LINE__)) {
                return b -> b.emitGetGlobalLine();
            } else if (Strings.equals(name, Strings.GLOBAL__FILE__)) {
                return b -> b.emitGetGlobalFile();
            } else if (Strings.equals(name, Strings.GLOBAL__DIR__)) {
                return b -> b.emitGetGlobalDir();
            }
        }
        return b -> b.emitGetGlobalProperty(name, required);
    }

    public ParseResult.Expr createReadGlobalPropertyForCall(JSContext context, TruffleString name, boolean required) {
        if (context.isOptionNashornCompatibilityMode() && (Strings.equals(name, Strings.GLOBAL__LINE__) || Strings.equals(name, Strings.GLOBAL__FILE__) ||
                        Strings.equals(name, Strings.GLOBAL__DIR__))) {
            return createReadGlobalProperty(context, name, required);
        }
        return b -> b.emitGetGlobalPropertyForCall(name, required);
    }

    public ParseResult.Expr createWriteGlobalProperty(TruffleString name, ParseResult.Expr rhs, boolean strictMode, boolean required) {
        if (required) {
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginSetGlobalPropertyChecked(name, strictMode);
                    b.emitIsGlobalPropertyResolvable(name, strictMode);
                    rhs.accept(b);
                    b.endSetGlobalPropertyChecked();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginSetGlobalPropertyCheckedVoid(name, strictMode);
                    b.emitIsGlobalPropertyResolvable(name, strictMode);
                    rhs.accept(b);
                    b.endSetGlobalPropertyCheckedVoid();
                }
            };
        } else {
            return new ParseResult.Expr() {
                @Override
                public void accept(JSBytecodeRootNodeGen.Builder b) {
                    b.beginSetGlobalProperty(name, strictMode);
                    rhs.accept(b);
                    b.endSetGlobalProperty();
                }

                @Override
                public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                    b.beginSetGlobalPropertyVoid(name, strictMode);
                    rhs.accept(b);
                    b.endSetGlobalPropertyVoid();
                }
            };
        }
    }

    public ParseResult.Expr createDeleteProperty(ParseResult.Expr target, ParseResult.Expr property, boolean strictMode) {
        return b -> {
            b.beginDeleteProperty(strictMode);
            target.accept(b);
            property.accept(b);
            b.endDeleteProperty();
        };
    }

    public ParseResult.Expr createReadLexicalGlobal(TruffleString name, boolean checkTDZ, boolean required) {
        return b -> {
            b.emitGetLexicalGlobalBinding(name, checkTDZ, required);
        };
    }

    public ParseResult.Expr createWriteLexicalGlobal(TruffleString name, ParseResult.Expr rhs, boolean checkTDZ, boolean required) {
        if (checkTDZ) {
            return createCheckedWriteLexicalGlobal(name, rhs, required);
        }
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetLexicalGlobalBinding(name, required);
                rhs.accept(b);
                b.endSetLexicalGlobalBinding();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetLexicalGlobalBindingVoid(name, required);
                rhs.accept(b);
                b.endSetLexicalGlobalBindingVoid();
            }
        };
    }

    public ParseResult.Expr createCheckedWriteLexicalGlobal(TruffleString name, ParseResult.Expr rhs, boolean required) {
        return new ParseResult.Expr() {
            @Override
            public void accept(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetLexicalGlobalBindingChecked(name, required);
                rhs.accept(b);
                b.endSetLexicalGlobalBindingChecked();
            }

            @Override
            public void acceptVoid(JSBytecodeRootNodeGen.Builder b) {
                b.beginSetLexicalGlobalBindingCheckedVoid(name, required);
                rhs.accept(b);
                b.endSetLexicalGlobalBindingCheckedVoid();
            }
        };
    }

    // ##### Function nodes

    public FunctionRootNode createFunctionRootNode(AbstractBodyNode body, FrameDescriptor frameDescriptor, JSFunctionData functionData,
                    SourceSection sourceSection, ScriptOrModule activeScriptOrModule, TruffleString internalFunctionName) {
        FunctionRootNode functionRoot = FunctionRootNode.create(body, frameDescriptor, functionData, sourceSection, activeScriptOrModule, internalFunctionName);
        functionData.setRootNode(functionRoot);

        // Lazy initialization is performed under a lock, so the root node should only be set once.
        assert functionData.getRootNode() == functionRoot : "RootNode created more than once";

        if (!JSConfig.LazyFunctionData) {
            functionRoot.initializeCallTargets(functionData);
        }

        return functionRoot;
    }

    public ParseResult.Expr createFunctionBody(ParseResult.Expr body) {
        return body;
    }

    public JSFunctionExpressionNode createFunctionExpression(JSFunctionData function, JavaScriptRootNode functionNode, JSFrameSlot blockScopeSlot) {
        return JSFunctionExpressionNode.create(function, blockScopeSlot);
    }

    public ParseResult.Expr createGlobalObject() {
        return b -> b.emitGetGlobalObject();
    }

    public ParseResult.Expr createArgumentsObjectNode(boolean unmapped, int leadingArgumentCount, int parameterCount) {
        return b -> {
            b.emitArgumentsObject(unmapped, leadingArgumentCount, parameterCount);
        };
    }

    public ParseResult.Expr createThrowError(JSErrorType errorType, String message) {
        return (b) -> {
            b.emitThrowError(errorType, message);
        };
    }

    public ParseResult.Expr createObject() {
        return (b) -> {
            b.emitCreateObject();
        };
    }

    public ParseResult.Expr createDictionaryObject() {
        return (b) -> {
            b.emitCreateDictionaryObject();
        };
    }

    public ParseResult.Expr createObjectWithPrototype(ParseResult.Expr prototype) {
        return (b) -> {
            b.beginCreateObjectWithPrototype();
            prototype.accept(b);
            b.endCreateObjectWithPrototype();
        };
    }

    public ParseResult.Void createCopyDataProperties(ParseResult.Expr target, ParseResult.Expr source) {
        return (b) -> {
            b.beginCopyDataProperties();
            source.accept(b);
            target.accept(b);
            b.endCopyDataProperties();
        };
    }

    public ParseResult.Expr createEmptyArrayLiteral(int capacity) {
        return b -> b.emitEmptyArrayLiteral(capacity);
    }

    public ParseResult.Expr createArrayLiteral(ParseResult.Expr[] elements) {
        ParseResult.Expr constantArray = createConstantArray(elements);
        if (constantArray != null) {
            return constantArray;
        }
        return b -> {
            b.beginArrayLiteral();
            for (ParseResult.Expr element : elements) {
                element.accept(b);
            }
            b.endArrayLiteral();
        };
    }

    private static ParseResult.Expr createConstantArray(ParseResult.Expr[] elements) {
        Object[] values = new Object[elements.length];
        for (int i = 0; i < elements.length; i++) {
            ParseResult.Expr element = elements[i];
            if (!element.isConstant()) {
                return null;
            }
            values[i] = element.constantValue();
        }
        ArrayContentType type = ArrayLiteralNode.identifyPrimitiveContentType(values, true);
        if (type == ArrayContentType.Byte) {
            byte[] constantElements = ArrayLiteralNode.createByteArray(values);
            return b -> b.emitConstantByteArrayLiteral(constantElements);
        } else if (type == ArrayContentType.Integer) {
            int[] constantElements = ArrayLiteralNode.createIntArray(values);
            return b -> b.emitConstantIntArrayLiteral(constantElements);
        } else if (type == ArrayContentType.Double) {
            double[] constantElements = ArrayLiteralNode.createDoubleArray(values);
            return b -> b.emitConstantDoubleArrayLiteral(constantElements);
        } else {
            return b -> b.emitConstantObjectArrayLiteral(values);
        }
    }

    public ParseResult.Expr createHolesArrayLiteral(ParseResult.Expr[] elements) {
        return b -> {
            b.beginHolesArrayLiteral();
            for (ParseResult.Expr element : elements) {
                element.accept(b);
            }
            b.endHolesArrayLiteral();
        };
    }

    public ParseResult.Expr createArrayLiteralWithSpread(ParseResult.Expr[] elements) {
        return b -> {
            b.beginSpreadArrayLiteral();
            emitVariadicOperands(elements, b);
            b.endSpreadArrayLiteral();
        };
    }

    public ParseResult.Expr createDecoratorListEvaluation(ParseResult.Expr[] decorators) {
        return b -> {
            b.beginDecoratorListEvaluation();
            for (ParseResult.Expr decorator : decorators) {
                decorator.accept(b);
            }
            b.endDecoratorListEvaluation();
        };
    }

    public ParseResult.Expr createFunctionCreate(JSFunctionData constructorFunctionData, ParseResult.Expr prototype, ParseResult.Expr scope) {
        return (b) -> {
            b.beginFunctionCreate(constructorFunctionData);
            prototype.accept(b);
            if (scope != null) {
                scope.accept(b);
            } else {
                b.emitLoadNull();
            }
            b.endFunctionCreate();
        };
    }

    public ParseResult.Expr createSpread(ParseResult.Expr getIterator) {
        return new SpreadExpr(createIteratorToArray(getIterator));
    }

    public ParseResult.Void createReturn(ParseResult.Expr expression) {
        return (b) -> {
            b.beginReturn();
            expression.accept(b);
            b.endReturn();
        };
    }

    public ParseResult.Void createTerminalPositionReturn(ParseResult.Expr expression) {
        return createReturn(expression);
    }

    public ParseResult.Void createGeneratorReturn(ParseResult.Expr expression, ParseResult.Expr generatorObject) {
        return b -> {
            b.beginGeneratorReturn();
            generatorObject.accept(b);
            expression.accept(b);
            b.endGeneratorReturn();
        };
    }

    public ParseResult.Void createAsyncGeneratorReturn(ParseResult.Expr expression, ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginAsyncGeneratorReturn();
            asyncContextNode.accept(b);
            expression.accept(b);
            b.endAsyncGeneratorReturn();
        };
    }

    private ParseResult.Void createAsyncGeneratorComplete(JSFrameSlot asyncContextSlot, ParseResult.Expr value) {
        return b -> {
            b.beginAsyncGeneratorReturn();
            b.emitLoadLocal(asyncContextSlot.getBytecodeLocal());
            value.accept(b);
            b.endAsyncGeneratorReturn();
        };
    }

    public JSFunctionData createFunctionData(JSContext context, int length, TruffleString name, boolean isConstructor, boolean isDerived, boolean isStrict, boolean isBuiltin, boolean needsParentFrame,
                    boolean isGenerator, boolean isAsync, boolean isClassConstructor, boolean strictProperties, boolean needsNewTarget, boolean isModule) {
        return JSFunctionData.create(context, null, null, null, length, name, isConstructor, isDerived, isStrict, isBuiltin, needsParentFrame, isGenerator, isAsync,
                        isClassConstructor, strictProperties, needsNewTarget, false, isModule);
    }

    public ParseResult.Expr createAwait(ParseResult.Expr expression,
                    ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginResumeAwait();
            createAwaitCompletion(expression, asyncContextNode).accept(b);
            b.endResumeAwait();
        };
    }

    public ParseResult.Expr createDisposeCapability() {
        return b -> b.emitCreateDisposeCapability();
    }

    public ParseResult.Expr createRegisterDisposableResource(ParseResult.Expr capability, ParseResult.Expr value, boolean asyncDispose) {
        return b -> {
            b.beginRegisterDisposableResource(asyncDispose);
            capability.accept(b);
            value.accept(b);
            b.endRegisterDisposableResource();
        };
    }

    public ParseResult.Expr createDisposeResources(ParseResult.Expr capability, ParseResult.Expr error) {
        return b -> {
            b.beginDisposeResources();
            capability.accept(b);
            error.accept(b);
            b.endDisposeResources();
        };
    }

    public ParseResult.Expr createAsyncDisposeResources(ParseResult.Expr capability, ParseResult.Expr error,
                    ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginBlock();
            ScopedValue state = ScopedValue.create("(async dispose state)");
            ScopedValue awaitValue = ScopedValue.create("(async dispose await value)");
            ScopedValue completion = ScopedValue.create("(async dispose completion)");

            state.bind(b, b1 -> {
                b1.beginCreateAsyncDisposeState();
                capability.accept(b1);
                error.accept(b1);
                b1.endCreateAsyncDisposeState();
            });
            awaitValue.bind(b, loadJavaNull());

            b.beginWhile();
            b.beginBlock();
            awaitValue.emitStore(b1 -> {
                b1.beginAsyncDisposeResourcesNext();
                state.accept(b1);
                b1.endAsyncDisposeResourcesNext();
            }).acceptVoid(b);
            b.beginAsyncDisposeResourcesHasAwait();
            awaitValue.accept(b);
            b.endAsyncDisposeResourcesHasAwait();
            b.endBlock();
            b.beginBlock();
            completion.bind(b, createAwaitCompletion(awaitValue, asyncContextNode));
            b.beginAsyncDisposeResourcesResume();
            state.accept(b);
            completion.accept(b);
            b.endAsyncDisposeResourcesResume();
            b.endBlock();
            b.endWhile();

            b.beginAsyncDisposeResourcesComplete();
            state.accept(b);
            b.endAsyncDisposeResourcesComplete();
            loadUndefined().accept(b);
            b.endBlock();
        };
    }

    private ParseResult.Expr createAwaitCompletion(ParseResult.Expr expression, ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginAwait();
            asyncContextNode.accept(b);
            expression.accept(b);
            b.endAwait();
        };
    }

    private ParseResult.Expr createCompletionIsNormal(ParseResult.Expr completion) {
        return ParseResult.bool(b -> {
            b.beginCompletionIsNormal();
            completion.accept(b);
            b.endCompletionIsNormal();
        });
    }

    private ParseResult.Expr createCompletionIsThrow(ParseResult.Expr completion) {
        return ParseResult.bool(b -> {
            b.beginCompletionIsThrow();
            completion.accept(b);
            b.endCompletionIsThrow();
        });
    }

    private ParseResult.Expr createCompletionIsReturn(ParseResult.Expr completion) {
        return ParseResult.bool(b -> {
            b.beginCompletionIsReturn();
            completion.accept(b);
            b.endCompletionIsReturn();
        });
    }

    private ParseResult.Expr createCompletionValue(ParseResult.Expr completion) {
        return b -> {
            b.beginCompletionValue();
            completion.accept(b);
            b.endCompletionValue();
        };
    }

    private ParseResult.Expr createNormalCompletion(ParseResult.Expr value) {
        return b -> {
            b.beginCompletionForNormal();
            value.accept(b);
            b.endCompletionForNormal();
        };
    }

    private ParseResult.Expr createReturnCompletion(ParseResult.Expr value) {
        return b -> {
            b.beginCompletionForReturn();
            value.accept(b);
            b.endCompletionForReturn();
        };
    }

    private ParseResult.Expr createAsyncGeneratorSuspendYield(ParseResult.Expr value, ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginAsyncGeneratorSuspendYield();
            asyncContextNode.accept(b);
            value.accept(b);
            b.endAsyncGeneratorSuspendYield();
        };
    }

    private ParseResult.Expr createCheckIterResultObject(ParseResult.Expr iterResult) {
        return b -> {
            b.beginCheckIterResultObject();
            iterResult.accept(b);
            b.endCheckIterResultObject();
        };
    }

    private ParseResult.Expr createIteratorObject(ParseResult.Expr iteratorRecord) {
        return b -> {
            b.beginIteratorGetObject();
            iteratorRecord.accept(b);
            b.endIteratorGetObject();
        };
    }

    private ParseResult.Expr createGetMethod(ParseResult.Expr target, TruffleString propertyName) {
        return b -> {
            b.beginGetMethod(propertyName);
            target.accept(b);
            b.endGetMethod();
        };
    }

    private ParseResult.Expr createIteratorNextWithValue(ParseResult.Expr iteratorRecord, ParseResult.Expr value) {
        return b -> {
            b.beginIteratorNextWithValue();
            iteratorRecord.accept(b);
            value.accept(b);
            b.endIteratorNextWithValue();
        };
    }

    private ParseResult.Expr createInvokeNullaryMethod(ParseResult.Expr function, ParseResult.Expr target) {
        return b -> {
            b.beginInvokeNullaryMethod(Undefined.instance, -1, 0);
            function.accept(b);
            target.accept(b);
            b.endInvokeNullaryMethod();
        };
    }

    private ParseResult.Expr createInvokeUnaryMethod(ParseResult.Expr function, ParseResult.Expr target, ParseResult.Expr argument) {
        return b -> {
            b.beginInvokeUnaryMethod(Undefined.instance, -1, 0);
            function.accept(b);
            target.accept(b);
            argument.accept(b);
            b.endInvokeUnaryMethod();
        };
    }

    private ParseResult.Expr createMethodIsPresent(ParseResult.Expr method) {
        return createBinary(BinaryOperation.NOT_IDENTICAL, method, createConstantUndefined());
    }

    private ParseResult.Void createAsyncGeneratorYieldStarResume(BytecodeLocal receivedLocal, ParseResult.Expr yieldedValue,
                    ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginBlock();
            BytecodeLocal completionLocal = b.createLocal("(async-yieldstar-completion)", null);

            b.beginStoreLocal(completionLocal);
            createAsyncGeneratorSuspendYield(yieldedValue, asyncContextNode).accept(b);
            b.endStoreLocal();

            b.beginIfThenElse();
            createCompletionIsReturn(loadLocal(completionLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(receivedLocal, createAwaitCompletion(createCompletionValue(loadLocal(completionLocal)), asyncContextNode)).acceptVoid(b);
            b.beginIfThen();
            createCompletionIsNormal(loadLocal(receivedLocal)).accept(b);
            emitStoreLocal(receivedLocal, createReturnCompletion(createCompletionValue(loadLocal(receivedLocal)))).acceptVoid(b);
            b.endIfThen();
            b.endBlock();
            emitStoreLocal(receivedLocal, loadLocal(completionLocal)).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
        };
    }

    private ParseResult.Void emitStoreLocal(BytecodeLocal local, ParseResult.Expr rhs) {
        return b -> {
            b.beginStoreLocal(local);
            rhs.accept(b);
            b.endStoreLocal();
        };
    }

    private ParseResult.Expr loadLocal(BytecodeLocal local) {
        return b -> b.emitLoadLocal(local);
    }

    private ParseResult.Expr createNewPromiseCapability() {
        return b -> b.emitNewPromiseCapability();
    }

    private ParseResult.Expr createAsyncContext(ParseResult.Expr promiseCapability) {
        return b -> {
            b.beginCreateAsyncContext();
            promiseCapability.accept(b);
            b.endCreateAsyncContext();
        };
    }

    private ParseResult.Void createAsyncReject(JSFrameSlot asyncContextSlot, ParseResult.Expr error) {
        return b -> {
            b.beginAsyncFunctionReject();
            b.emitLoadLocal(asyncContextSlot.getBytecodeLocal());
            error.accept(b);
            b.endAsyncFunctionReject();
        };
    }

    public ParseResult.Void createAsyncReturn(ParseResult.Expr expression, JSFrameSlot asyncContextSlot) {
        return b -> {
            b.beginAsyncFunctionReturn();
            b.emitLoadLocal(asyncContextSlot.getBytecodeLocal());
            expression.accept(b);
            b.endAsyncFunctionReturn();
        };
    }

    // ##### Generator nodes

    public ParseResult.Expr createYieldStar(ParseResult.Expr expression, ParseResult.Expr generatorObject) {
        /*
         * Bytecode shape for sync yield*:
         *
         * iterator = GetIterator(expression)
         * innerResult = IteratorNext(iterator, undefined)
         * if (IteratorComplete(innerResult)) {
         *     result = IteratorValue(innerResult)
         * } else {
         *     while (true) {
         *         completion = GeneratorResumeCompletion(GeneratorSuspendYield(innerResult))
         *         if (CompletionIsNormal(completion)) {
         *             innerResult = IteratorNext(iterator, CompletionValue(completion))
         *             if (IteratorComplete(innerResult)) {
         *                 result = IteratorValue(innerResult)
         *                 break
         *             }
         *         } else if (CompletionIsThrow(completion)) {
         *             method = GetMethod(IteratorGetObject(iterator), "throw")
         *             if (method is present) {
         *                 innerResult = CheckIterResultObject(Call(method, IteratorGetObject(iterator), CompletionValue(completion)))
         *                 if (IteratorComplete(innerResult)) {
         *                     result = IteratorValue(innerResult)
         *                     break
         *                 }
         *             } else {
         *                 method = GetMethod(IteratorGetObject(iterator), "return")
         *                 if (method is present) {
         *                     CheckIterResultObject(Call(method, IteratorGetObject(iterator)))
         *                 }
         *                 throw TypeError
         *             }
         *         } else { // return completion
         *             method = GetMethod(IteratorGetObject(iterator), "return")
         *             if (method is present) {
         *                 innerResult = CheckIterResultObject(Call(method, IteratorGetObject(iterator), CompletionValue(completion)))
         *                 if (IteratorComplete(innerResult)) {
         *                     return GeneratorComplete(IteratorValue(innerResult))
         *                 }
         *             } else {
         *                 return GeneratorComplete(CompletionValue(completion))
         *             }
         *         }
         *     }
         * }
         * return result
         */
        return (b) -> {
            b.beginBlock();
            BytecodeLocal iteratorLocal = b.createLocal("(yieldstar-iterator)", null);
            BytecodeLocal innerResultLocal = b.createLocal("(yieldstar-inner-result)", null);
            BytecodeLocal completionLocal = b.createLocal("(yieldstar-completion)", null);
            BytecodeLocal resultLocal = b.createLocal("(yieldstar-result)", null);
            BytecodeLocal methodLocal = b.createLocal("(yieldstar-method)", null);

            emitStoreLocal(iteratorLocal, b2 -> {
                b2.beginGetIterator();
                expression.accept(b2);
                b2.endGetIterator();
            }).acceptVoid(b);
            emitStoreLocal(innerResultLocal, createIteratorNextWithValue(loadLocal(iteratorLocal), createConstantUndefined())).acceptVoid(b);

            b.beginIfThenElse();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            emitStoreLocal(resultLocal, createIteratorValue(loadLocal(innerResultLocal))).acceptVoid(b);
            b.beginBlock();
            BytecodeLabel doneLabel = b.createLabel();

            b.beginWhile();
            createConstantBoolean(true).accept(b);
            b.beginBlock();

            emitStoreLocal(completionLocal, b2 -> {
                b2.beginGeneratorSuspendYield();
                generatorObject.accept(b2);
                b2.emitLoadLocal(innerResultLocal);
                b2.endGeneratorSuspendYield();
            }).acceptVoid(b);
            emitStoreLocal(completionLocal, b2 -> {
                b2.beginGeneratorResumeCompletion();
                generatorObject.accept(b2);
                b2.emitLoadLocal(completionLocal);
                b2.endGeneratorResumeCompletion();
            }).acceptVoid(b);

            b.beginIfThenElse();
            createCompletionIsNormal(loadLocal(completionLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal, createIteratorNextWithValue(loadLocal(iteratorLocal), createCompletionValue(loadLocal(completionLocal)))).acceptVoid(b);
            b.beginIfThen();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(resultLocal, createIteratorValue(loadLocal(innerResultLocal))).acceptVoid(b);
            b.emitBranch(doneLabel);
            b.endBlock();
            b.endIfThen();
            b.endBlock();
            b.beginBlock();

            b.beginIfThenElse();
            createCompletionIsThrow(loadLocal(completionLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(methodLocal, createGetMethod(createIteratorObject(loadLocal(iteratorLocal)), Strings.THROW)).acceptVoid(b);
            b.beginIfThenElse();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal, createCheckIterResultObject(createInvokeUnaryMethod(loadLocal(methodLocal), createIteratorObject(loadLocal(iteratorLocal)), createCompletionValue(
                            loadLocal(completionLocal))))).acceptVoid(b);
            b.beginIfThen();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(resultLocal, createIteratorValue(loadLocal(innerResultLocal))).acceptVoid(b);
            b.emitBranch(doneLabel);
            b.endBlock();
            b.endIfThen();
            b.endBlock();
            b.beginBlock();
            emitStoreLocal(methodLocal, createGetMethod(createIteratorObject(loadLocal(iteratorLocal)), Strings.RETURN)).acceptVoid(b);
            b.beginIfThen();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            createCheckIterResultObject(createInvokeNullaryMethod(loadLocal(methodLocal), createIteratorObject(loadLocal(iteratorLocal)))).accept(b);
            b.endIfThen();
            b.emitThrowYieldStarThrowMethodMissing();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.beginBlock();

            emitStoreLocal(methodLocal, createGetMethod(createIteratorObject(loadLocal(iteratorLocal)), Strings.RETURN)).acceptVoid(b);
            b.beginIfThenElse();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal, createCheckIterResultObject(createInvokeUnaryMethod(loadLocal(methodLocal), createIteratorObject(loadLocal(iteratorLocal)), createCompletionValue(
                            loadLocal(completionLocal))))).acceptVoid(b);
            b.beginIfThenElse();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            b.beginBlock();
            b.beginGeneratorReturn();
            generatorObject.accept(b);
            createIteratorValue(loadLocal(innerResultLocal)).accept(b);
            b.endGeneratorReturn();
            b.endBlock();
            b.beginBlock();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.beginBlock();
            b.beginGeneratorReturn();
            generatorObject.accept(b);
            createCompletionValue(loadLocal(completionLocal)).accept(b);
            b.endGeneratorReturn();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.endIfThenElse();

            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.endWhile();
            b.emitLabel(doneLabel);
            b.endBlock();
            b.endIfThenElse();

            b.emitLoadLocal(resultLocal);
            b.endBlock();
        };
    }

    public ParseResult.Expr createYield(ParseResult.Expr expression, ParseResult.Expr generatorObject) {
        return (b) -> {
            b.beginBlock();
            var completionLocal = b.createLocal("(yield-completion)", null);
            b.beginStoreLocal(completionLocal);
            b.beginGeneratorSuspendYield();
            generatorObject.accept(b);
            b.beginGeneratorPrepareYield();
            expression.accept(b);
            b.endGeneratorPrepareYield();
            b.endGeneratorSuspendYield();
            b.endStoreLocal();

            b.beginIfThen();
            b.beginGeneratorResumeIsAbrupt();
            generatorObject.accept(b);
            b.emitLoadLocal(completionLocal);
            b.endGeneratorResumeIsAbrupt();
            // then
            b.beginBlock();
            b.beginGeneratorReturn();
            generatorObject.accept(b);
            b.beginGeneratorResumeReturnValue();
            b.emitLoadLocal(completionLocal);
            b.endGeneratorResumeReturnValue();
            b.endGeneratorReturn();
            b.endBlock();
            b.endIfThen();

            b.beginGeneratorResumeNormalValue();
            generatorObject.accept(b);
            b.emitLoadLocal(completionLocal);
            b.endGeneratorResumeNormalValue();
            b.endBlock();
        };
    }

    public ParseResult.Expr createAsyncGeneratorYield(ParseResult.Expr expression,
                    ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginBlock();
            BytecodeLocal completionLocal = b.createLocal("(async-yield-completion)", null);
            BytecodeLocal resultLocal = b.createLocal("(async-yield-result)", null);

            b.beginStoreLocal(completionLocal);
            createAsyncGeneratorSuspendYield(createAwait(expression, asyncContextNode), asyncContextNode).accept(b);
            b.endStoreLocal();

            b.beginIfThenElse();
            createCompletionIsNormal(loadLocal(completionLocal)).accept(b);
            emitStoreLocal(resultLocal, createCompletionValue(loadLocal(completionLocal))).acceptVoid(b);
            b.beginBlock();
            b.beginIfThenElse();
            createCompletionIsThrow(loadLocal(completionLocal)).accept(b);
            createThrow(createCompletionValue(loadLocal(completionLocal))).acceptVoid(b);
            createAsyncGeneratorReturn(createAwait(createCompletionValue(loadLocal(completionLocal)), asyncContextNode), asyncContextNode).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
            b.endIfThenElse();

            b.emitLoadLocal(resultLocal);
            b.endBlock();
        };
    }

    public ParseResult.Expr createAsyncGeneratorYieldStar(JSContext context, ParseResult.Expr expression, ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginBlock();
            BytecodeLocal iteratorLocal = b.createLocal("(async-yieldstar-iterator)", null);
            BytecodeLocal receivedLocal = b.createLocal("(async-yieldstar-received)", null);
            BytecodeLocal finishedLocal = b.createLocal("(async-yieldstar-finished)", null);
            BytecodeLocal resultLocal = b.createLocal("(async-yieldstar-result)", null);
            BytecodeLocal iteratorObjectLocal = b.createLocal("(async-yieldstar-iterator-object)", null);
            BytecodeLocal methodLocal = b.createLocal("(async-yieldstar-method)", null);
            BytecodeLocal innerResultLocal = b.createLocal("(async-yieldstar-inner-result)", null);
            BytecodeLocal callSucceededLocal = b.createLocal("(async-yieldstar-call-succeeded)", null);

            emitStoreLocal(iteratorLocal, createGetAsyncIterator(expression)).acceptVoid(b);
            emitStoreLocal(receivedLocal, createNormalCompletion(createConstantUndefined())).acceptVoid(b);
            emitStoreLocal(finishedLocal, createConstantBoolean(false)).acceptVoid(b);

            b.beginWhile();
            b.beginNot();
            b.emitLoadLocal(finishedLocal);
            b.endNot();

            b.beginBlock();
            b.beginIfThenElse();
            createCompletionIsNormal(loadLocal(receivedLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal,
                            createCheckIterResultObject(createAwait(
                                            createIteratorNextWithValue(loadLocal(iteratorLocal), createCompletionValue(loadLocal(receivedLocal))),
                                            asyncContextNode))).acceptVoid(b);
            b.beginIfThenElse();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(resultLocal, createIteratorValue(loadLocal(innerResultLocal))).acceptVoid(b);
            emitStoreLocal(finishedLocal, createConstantBoolean(true)).acceptVoid(b);
            b.endBlock();
            createAsyncGeneratorYieldStarResume(receivedLocal, createIteratorValue(loadLocal(innerResultLocal)), asyncContextNode).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
            b.beginBlock();
            b.beginIfThenElse();
            createCompletionIsThrow(loadLocal(receivedLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(iteratorObjectLocal, createIteratorObject(loadLocal(iteratorLocal))).acceptVoid(b);
            emitStoreLocal(methodLocal, createReadProperty(context, loadLocal(iteratorObjectLocal), Strings.THROW, true)).acceptVoid(b);
            b.beginIfThenElse();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal,
                            createCheckIterResultObject(createAwait(
                                            createInvokeUnaryMethod(loadLocal(methodLocal), loadLocal(iteratorObjectLocal), createCompletionValue(loadLocal(receivedLocal))),
                                            asyncContextNode))).acceptVoid(b);
            b.beginIfThenElse();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(resultLocal, createIteratorValue(loadLocal(innerResultLocal))).acceptVoid(b);
            emitStoreLocal(finishedLocal, createConstantBoolean(true)).acceptVoid(b);
            b.endBlock();
            createAsyncGeneratorYieldStarResume(receivedLocal, createIteratorValue(loadLocal(innerResultLocal)), asyncContextNode).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
            b.beginBlock();
            emitStoreLocal(methodLocal, createReadProperty(context, loadLocal(iteratorObjectLocal), Strings.RETURN, true)).acceptVoid(b);
            b.beginIfThen();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(callSucceededLocal, createConstantBoolean(false)).acceptVoid(b);
            b.beginTryCatch();
            b.beginBlock();
            emitStoreLocal(innerResultLocal, createInvokeNullaryMethod(loadLocal(methodLocal), loadLocal(iteratorObjectLocal))).acceptVoid(b);
            emitStoreLocal(callSucceededLocal, createConstantBoolean(true)).acceptVoid(b);
            b.endBlock();
            b.beginBlock();
            b.endBlock();
            b.endTryCatch();
            b.beginIfThen();
            loadLocal(callSucceededLocal).accept(b);
            b.beginBlock();
            createAwait(loadLocal(innerResultLocal), asyncContextNode).acceptVoid(b);
            b.emitThrowYieldStarThrowMethodMissing();
            b.endBlock();
            b.endIfThen();
            b.endBlock();
            b.endIfThen();
            b.emitThrowYieldStarThrowMethodMissing();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.beginBlock();
            emitStoreLocal(iteratorObjectLocal, createIteratorObject(loadLocal(iteratorLocal))).acceptVoid(b);
            emitStoreLocal(methodLocal, createReadProperty(context, loadLocal(iteratorObjectLocal), Strings.RETURN, true)).acceptVoid(b);
            b.beginIfThenElse();
            createMethodIsPresent(loadLocal(methodLocal)).accept(b);
            b.beginBlock();
            emitStoreLocal(innerResultLocal,
                            createCheckIterResultObject(createAwait(
                                            createInvokeUnaryMethod(loadLocal(methodLocal), loadLocal(iteratorObjectLocal), createCompletionValue(loadLocal(receivedLocal))),
                                            asyncContextNode))).acceptVoid(b);
            b.beginIfThenElse();
            createIteratorComplete(loadLocal(innerResultLocal)).accept(b);
            createAsyncGeneratorReturn(createIteratorValue(loadLocal(innerResultLocal)), asyncContextNode).acceptVoid(b);
            createAsyncGeneratorYieldStarResume(receivedLocal, createIteratorValue(loadLocal(innerResultLocal)), asyncContextNode).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
            createAsyncGeneratorReturn(createAwait(createCompletionValue(loadLocal(receivedLocal)), asyncContextNode), asyncContextNode).acceptVoid(b);
            b.endIfThenElse();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();
            b.endIfThenElse();
            b.endBlock();

            b.endWhile();
            b.emitLoadLocal(resultLocal);
            b.endBlock();
        };
    }

    public ParseResult.Expr createAsyncFunctionBody(ParseResult.Expr body, JSFrameSlot asyncContextSlot) {
        return b -> {
            b.beginBlock();
            emitStoreLocal(asyncContextSlot, createAsyncContext(createNewPromiseCapability())).acceptVoid(b);
            b.beginTryCatch();
            // try
            b.beginBlock();
            body.acceptVoid(b);
            b.beginAsyncFunctionReturn();
            b.emitLoadLocal(asyncContextSlot.getBytecodeLocal());
            loadUndefined().accept(b);
            b.endAsyncFunctionReturn();
            b.endBlock();
            // catch
            b.beginBlock();
            createAsyncReject(asyncContextSlot, emitLoadExceptionAsErrorObject()).acceptVoid(b);
            b.endBlock();
            b.endTryCatch();
            loadUndefined().accept(b);
            b.endBlock();
        };
    }

    public ParseResult.Expr createGeneratorObject() {
        return b -> {
            b.emitNewGeneratorObject();
        };
    }

    public ParseResult.Expr createGeneratorBody(ParseResult.Expr body, ParseResult.Expr generatorObject) {
        return b -> {
            b.beginBlock();
            BytecodeLocal generatorLocal = b.createLocal("(generator)", null);
            b.beginStoreLocal(generatorLocal);
            generatorObject.accept(b);
            b.endStoreLocal();
            b.beginGeneratorStartYield();
            b.emitLoadLocal(generatorLocal);
            b.endGeneratorStartYield();
            b.beginGeneratorResumeStart();
            b.emitLoadLocal(generatorLocal);
            b.endGeneratorResumeStart();
            b.beginTryCatch();
            b.beginBlock();
            body.acceptVoid(b);
            b.beginGeneratorReturn();
            b.emitLoadLocal(generatorLocal);
            loadUndefined().accept(b);
            b.endGeneratorReturn();
            b.endBlock();
            b.beginBlock();
            b.beginGeneratorReject();
            b.emitLoadLocal(generatorLocal);
            b.endGeneratorReject();
            createThrow(emitLoadException()).acceptVoid(b);
            b.endBlock();
            b.endTryCatch();
            loadUndefined().accept(b);
            b.endBlock();
        };
    }

    public ParseResult.Expr createAsyncGeneratorBody(ParseResult.Expr body, JSFrameSlot asyncContextSlot) {
        return b -> {
            b.beginBlock();
            BytecodeLocal generatorLocal = b.createLocal("(async-generator)", null);
            b.beginStoreLocal(generatorLocal);
            b.emitNewAsyncGeneratorObject();
            b.endStoreLocal();
            b.beginAsyncGeneratorStartYield(asyncContextSlot.getBytecodeLocal());
            b.emitLoadLocal(generatorLocal);
            b.endAsyncGeneratorStartYield();
            b.beginTryCatch();
            b.beginBlock();
            body.acceptVoid(b);
            createAsyncGeneratorComplete(asyncContextSlot, loadUndefined()).acceptVoid(b);
            b.endBlock();
            b.beginBlock();
            b.beginAsyncGeneratorReject();
            b.emitLoadLocal(asyncContextSlot.getBytecodeLocal());
            emitLoadExceptionAsErrorObject().accept(b);
            b.endAsyncGeneratorReject();
            b.endBlock();
            b.endTryCatch();
            loadUndefined().accept(b);
            b.endBlock();
        };
    }

    public ParseResult.Void createBlockScope(ParseResult.Void block, JSFrameSlot blockScopeSlot, FrameDescriptor blockFrameDescriptor, JSFrameSlot parentSlot,
                    boolean functionBlock, boolean captureFunctionFrame, boolean hasParentBlock, JSFrameSlot[] bytecodeSlots) {
        return b -> {
            b.beginBlock();
            createVirtualBlockLocals(b, bytecodeSlots);
            BytecodeLocal blockScopeLocal = blockScopeSlot.getBytecodeLocal();
            b.emitPushBlockScopeFrame(blockScopeLocal, captureFunctionFrame, hasParentBlock, functionBlock, blockFrameDescriptor, parentSlot.getIndex());
            b.beginTryFinally(() -> b.emitPopBlockScopeFrame(blockScopeLocal, captureFunctionFrame, blockFrameDescriptor, parentSlot.getIndex()));
            block.acceptVoid(b);
            b.endTryFinally();
            b.endBlock();
        };
    }

    public ParseResult.Void createVirtualBlockScope(ParseResult.Void block, JSFrameSlot[] slots) {
        return b -> {
            b.beginBlock();
            createVirtualBlockLocals(b, slots);
            block.acceptVoid(b);
            b.endBlock();
        };
    }

    private static void createVirtualBlockLocals(JSBytecodeRootNodeGen.Builder b, JSFrameSlot[] slots) {
        for (JSFrameSlot slot : slots) {
            slot.setBytecodeLocal(b.createLocal(slot.getIdentifier(), slot.getInfo()));
        }
    }

    public ParseResult.Expr createTemplateObject(Object identity, Object[] rawStrings, Object[] cookedStrings) {
        return b -> b.emitGetTemplateObject(identity, rawStrings, cookedStrings);
    }

    public ParseResult.Expr createToString(ParseResult.Expr operand) {
        return (b) -> {
            b.beginToString();
            operand.accept(b);
            b.endToString();
        };
    }

    public ParseResult.Expr createRegExpLiteral(TruffleString pattern, TruffleString flags) {
        return b -> b.emitRegExpLiteral(pattern, flags);
    }

    // ##### Iterator nodes

    public ParseResult.Expr createGetIterator(ParseResult.Expr iteratedObject) {
        return b -> {
            b.beginGetIterator();
            iteratedObject.accept(b);
            b.endGetIterator();
        };
    }

    public ParseResult.Expr createGetAsyncIterator(ParseResult.Expr iteratedObject) {
        return b -> {
            b.beginGetAsyncIterator();
            iteratedObject.accept(b);
            b.endGetAsyncIterator();
        };
    }

    public ParseResult.Expr createEnumerate(ParseResult.Expr iteratedObject, boolean values) {
        return b -> {
            b.beginEnumerate(values);
            iteratedObject.accept(b);
            b.endEnumerate();
        };
    }

    public ParseResult.Expr createIteratorNext(ParseResult.Expr iterator) {
        return (b) -> {
            b.beginIteratorNext();
            iterator.accept(b);
            b.endIteratorNext();
        };
    }

    public ParseResult.Expr createIteratorComplete(ParseResult.Expr iterResult) {
        return (b) -> {
            b.beginIteratorComplete();
            iterResult.accept(b);
            b.endIteratorComplete();
        };
    }

    public ParseResult.Expr createForOfNext(ParseResult.Expr iterator, ParseResult.Expr nextResult, JSFrameSlot nextValueSlot) {
        return b -> {
            b.beginForOfNext(nextValueSlot.getBytecodeLocal());
            iterator.accept(b);
            nextResult.accept(b);
            b.endForOfNext();
        };
    }

    public ParseResult.Expr createIteratorGetNextValue(ParseResult.Expr iterator, ParseResult.Expr doneNode, boolean readValue) {
        return (b) -> {
            b.beginIteratorGetNextValue(readValue);
            iterator.accept(b);
            doneNode.accept(b);
            b.endIteratorGetNextValue();
        };
    }

    public ParseResult.Expr createIteratorIsDone(ParseResult.Expr iterator) {
        return (b) -> {
            b.beginIteratorIsDone();
            iterator.accept(b);
            b.endIteratorIsDone();
        };
    }

    public ParseResult.Expr createAsyncIteratorNext(ParseResult.Expr createReadNode,
                    ParseResult.Expr asyncContextNode) {
        return createCheckIterResultObject(createAwait(createIteratorNext(createReadNode), asyncContextNode));
    }

    public ParseResult.Expr createIteratorValue(ParseResult.Expr iterator) {
        return (b) -> {
            b.beginIteratorValue();
            iterator.accept(b);
            b.endIteratorValue();
        };
    }

    /**
     * Performs AsyncIteratorClose only for an abrupt completion from an iteration body. The
     * preceding await of iterator.next() must remain outside this handler: an async-from-sync
     * iterator closes its underlying sync iterator before rejecting that await.
     */
    public ParseResult.Void createAsyncIteratorCloseWrapper(JSContext context, ParseResult.Void body, ParseResult.Expr iterator,
                    ParseResult.Expr asyncContextNode) {
        return b -> {
            b.beginBlock();
            BytecodeLocal closeOnExitLocal = b.createLocal("(async-iterator-close-on-exit)", null);
            BytecodeLocal errorLocal = b.createLocal("(async-iterator-close-error)", null);
            BytecodeLocal iteratorObjectLocal = b.createLocal("(async-iterator-close-object)", null);
            BytecodeLocal methodLocal = b.createLocal("(async-iterator-close-method)", null);
            BytecodeLocal innerResultLocal = b.createLocal("(async-iterator-close-result)", null);

            ParseResult.Void closeIterator = b2 -> {
                b2.beginIfThen();
                b2.beginNot();
                createIteratorIsDone(iterator).accept(b2);
                b2.endNot();
                b2.beginBlock();
                emitStoreLocal(iteratorObjectLocal, createIteratorObject(iterator)).acceptVoid(b2);
                emitStoreLocal(methodLocal, createReadProperty(context, loadLocal(iteratorObjectLocal), Strings.RETURN, true)).acceptVoid(b2);
                b2.beginIfThen();
                createMethodIsPresent(loadLocal(methodLocal)).accept(b2);
                b2.beginBlock();
                emitStoreLocal(innerResultLocal,
                                createCheckIterResultObject(createAwait(
                                                createInvokeNullaryMethod(loadLocal(methodLocal), loadLocal(iteratorObjectLocal)),
                                                asyncContextNode))).acceptVoid(b2);
                b2.endBlock();
                b2.endIfThen();
                b2.endBlock();
                b2.endIfThen();
            };

            emitStoreLocal(closeOnExitLocal, createConstantBoolean(true)).acceptVoid(b);
            b.beginTryFinally(() -> {
                b.beginIfThen();
                b.emitLoadLocal(closeOnExitLocal);
                closeIterator.acceptVoid(b);
                b.endIfThen();
            });
            b.beginTryCatch();
            b.beginBlock();
            body.acceptVoid(b);
            emitStoreLocal(closeOnExitLocal, createConstantBoolean(false)).acceptVoid(b);
            b.endBlock();
            b.beginBlock();
            emitStoreLocal(errorLocal, emitLoadException()).acceptVoid(b);
            // A close failure does not replace the abrupt completion from the loop body.
            b.beginTryCatch();
            b.beginBlock();
            closeIterator.acceptVoid(b);
            b.endBlock();
            b.beginBlock();
            b.endBlock();
            b.endTryCatch();
            emitStoreLocal(closeOnExitLocal, createConstantBoolean(false)).acceptVoid(b);
            createThrow(loadLocal(errorLocal)).acceptVoid(b);
            b.endBlock();
            b.endTryCatch();
            b.endTryFinally();
            b.endBlock();
        };
    }

    public ParseResult.Void createIteratorCloseWrapper(ParseResult.Void block, ParseResult.Expr iterator, boolean arrayDestructuring) {
        if (arrayDestructuring) {
            return (b) -> {
                b.beginBlock();
                BytecodeLocal closeOnExit = b.createLocal("(iterator-close-on-exit)", null);
                emitStoreLocal(closeOnExit, createConstantBoolean(true)).acceptVoid(b);
                b.beginTryFinally(() -> {
                    b.beginIfThen();
                    loadLocal(closeOnExit).accept(b);
                    b.beginBlock();
                    b.beginIfThen();
                    b.beginNot();
                    createIteratorIsDone(iterator).accept(b);
                    b.endNot();
                    b.beginIteratorClose(false);
                    iterator.accept(b);
                    b.endIteratorClose();
                    b.endIfThen();
                    b.endBlock();
                    b.endIfThen();
                });
                b.beginTryCatch();
                // try
                b.beginBlock();
                block.acceptVoid(b);
                b.endBlock();
                // catch
                b.beginBlock();
                emitStoreLocal(closeOnExit, createConstantBoolean(false)).acceptVoid(b);
                b.beginIfThen();
                b.beginNot();
                createIteratorIsDone(iterator).accept(b);
                b.endNot();
                b.beginIteratorClose(true);
                iterator.accept(b);
                b.endIteratorClose();
                b.endIfThen();
                createThrow(emitLoadException()).acceptVoid(b);
                b.endBlock();
                b.endTryCatch();
                b.endTryFinally();
                b.endBlock();
            };
        }
        return (b) -> {
            b.beginBlock();
            BytecodeLocal closeOnExit = b.createLocal("(iterator-close-on-exit)", null);
            emitStoreLocal(closeOnExit, createConstantBoolean(true)).acceptVoid(b);
            b.beginTryFinally(() -> {
                b.beginIfThen();
                loadLocal(closeOnExit).accept(b);
                b.beginIteratorClose(false);
                iterator.accept(b);
                b.endIteratorClose();
                b.endIfThen();
            });
            b.beginTryCatch();
            // try
            b.beginBlock();
            block.acceptVoid(b);
            emitStoreLocal(closeOnExit, createConstantBoolean(false)).acceptVoid(b);
            b.endBlock();
            // catch
            b.beginBlock();
            emitStoreLocal(closeOnExit, createConstantBoolean(false)).acceptVoid(b);
            b.beginIteratorClose(true);
            iterator.accept(b);
            b.endIteratorClose();
            createThrow(emitLoadException()).acceptVoid(b);
            b.endBlock();
            b.endTryCatch();
            b.endTryFinally();
            b.endBlock();
        };
    }

    public ParseResult.Expr createIteratorToArray(ParseResult.Expr iterator) {
        return (b) -> {
            b.beginIteratorToArray();
            iterator.accept(b);
            b.endIteratorToArray();
        };
    }

    public ParseResult.Expr createGetPrototype(ParseResult.Expr object) {
        return (b) -> {
            b.beginGetPrototype();
            object.accept(b);
            b.endGetPrototype();
        };
    }

    public ParseResult.Expr createWith(ParseResult.Expr expression, ParseResult.Expr statement) {
        return expression.andThen(statement);
    }

    public ParseResult.Expr createWithTarget(TruffleString propertyName, ParseResult.Expr withVariable) {
        return b -> {
            b.beginWithTarget(propertyName);
            withVariable.accept(b);
            b.endWithTarget();
        };
    }

    public ParseResult.Expr createDerivedConstructorResult(ParseResult.Expr bodyNode, ParseResult.Expr thisNode) {
        return (b) -> {
            b.beginDerivedConstructorResult();
            bodyNode.accept(b);
            thisNode.accept(b);
            b.endDerivedConstructorResult();
        };
    }

    public ParseResult.Expr createDerivedConstructorTailReturn(ParseResult.Expr bodyNode, ParseResult.Expr thisNode) {
        return bodyNode.andThen(createReturn(createDerivedConstructorResult(loadUndefined(), thisNode))).asUndefinedExpr();
    }

    public ParseResult.Void createDerivedConstructorReturn(ParseResult.Expr expression, JSFrameSlot returnSlot) {
        return b -> {
            b.beginReturn();
            b.beginBlock();
            emitStoreLocal(returnSlot.getBytecodeLocal(), expression).acceptVoid(b);
            loadUndefined().accept(b);
            b.endBlock();
            b.endReturn();
        };
    }

    public ParseResult.Expr createDerivedConstructorReturnTarget(ParseResult.Expr bodyNode, ParseResult.Expr thisNode, JSFrameSlot returnSlot) {
        return (b) -> {
            b.beginTryCatchOtherwise(() -> {
                b.beginReturn();
                b.beginDerivedConstructorResult();
                b.emitLoadLocal(returnSlot.getBytecodeLocal());
                thisNode.accept(b);
                b.endDerivedConstructorResult();
                b.endReturn();
            });
            b.beginStoreLocal(returnSlot.getBytecodeLocal());
            bodyNode.accept(b);
            b.endStoreLocal();
            createThrow(emitLoadException()).acceptVoid(b);
            b.endTryCatchOtherwise();
        };
    }

    public ParseResult.Expr createDerivedConstructorThis(ParseResult.Expr thisNode) {
        return (b) -> {
            b.beginDerivedConstructorThis();
            thisNode.accept(b);
            b.endDerivedConstructorThis();
        };
    }

    public ParseResult.Expr createDefaultDerivedConstructorSuperCall(ParseResult.Expr function, ParseResult.Expr target) {
        return (b) -> {
            b.beginNewTargetVarargs(-1, 0);
            function.accept(b);
            target.accept(b);
            b.emitLoadAllArguments();
            b.endNewTargetVarargs();
        };
    }

    public ParseResult.Expr createRequireObjectCoercible(ParseResult.Expr argument) {
        return b -> {
            b.beginRequireObjectCoercible();
            argument.accept(b);
            b.endRequireObjectCoercible();
        };
    }

    public JSFrameDescriptor createFunctionFrameDescriptor() {
        return new JSFrameDescriptor(Undefined.instance);
    }

    public JSFrameDescriptor createBlockFrameDescriptor() {
        JSFrameDescriptor desc = new JSFrameDescriptor(Undefined.instance);
        desc.addFrameSlot(ScopeFrameNode.PARENT_SCOPE_IDENTIFIER, FrameSlotKind.Object);
        return desc;
    }

    public DeclareGlobalNode createDeclareGlobalVariable(TruffleString varName, boolean configurable) {
        return DeclareGlobalVariableNode.create(varName, configurable);
    }

    public DeclareGlobalNode createDeclareGlobalFunction(TruffleString varName, boolean configurable) {
        return DeclareGlobalFunctionNode.create(varName, configurable);
    }

    public DeclareGlobalNode createDeclareGlobalLexicalVariable(TruffleString varName, boolean isConst) {
        return DeclareGlobalLexicalVariableNode.create(varName, isConst);
    }

    public ParseResult.Void createGlobalDeclarationInstantiation(List<DeclareGlobalNode> declarations) {
        DeclareGlobalNode[] declarationArray = declarations.toArray(GlobalDeclarationInstantiationNode.EMPTY_DECLARATION_ARRAY);
        return b -> b.emitGlobalDeclarationInstantiation(declarationArray);
    }

    public ParseResult.Expr copy(ParseResult.Expr node) {
        return node;
    }

    public ParseResult.Expr createToBoolean(ParseResult.Expr operand) {
        if (operand.isBoolean()) {
            return operand;
        }
        return b -> {
            b.beginToBoolean();
            operand.accept(b);
            b.endToBoolean();
        };
    }

    public ParseResult.Expr createToObject(ParseResult.Expr operand) {
        return b -> {
            b.beginToObject();
            operand.accept(b);
            b.endToObject();
        };
    }

    public ParseResult.Expr createCallApplyArguments(ParseResult.Expr applyFunction, ParseResult.Expr applyTarget, ParseResult.Expr thisArgument,
                    ParseResult.Expr argumentsExpression, JSFrameSlot argumentsSlot, JSFrameSlot callArgumentsSlot, boolean unmappedArguments, int leadingArgumentCount, int parameterCount,
                    int functionSourceIndex,
                    int functionSourceLength) {
        return b -> {
            b.beginCallApplyArguments(argumentsSlot.getBytecodeLocal(), unmappedArguments, leadingArgumentCount, parameterCount, functionSourceIndex, functionSourceLength);
            applyFunction.accept(b);
            applyTarget.accept(b);
            thisArgument.accept(b);
            argumentsExpression.accept(b);
            b.emitLoadLocal(callArgumentsSlot.getBytecodeLocal());
            b.endCallApplyArguments();
        };
    }

    public ParseResult.Expr createGuardDisconnectedArgumentRead(int index, ParseResult.Expr argumentsArray, JSFrameSlot slot, LoadScopeFrame scope) {
        ParseResult.Expr indexExpr = createConstantInteger(index);
        ParseResult.Expr disconnectedValue = b -> {
            b.beginGetDisconnectedArgumentsValue(index);
            argumentsArray.accept(b);
            b.endGetDisconnectedArgumentsValue();
        };
        ParseResult.Expr readElementValue = b -> {
            b.beginReadElement();
            argumentsArray.accept(b);
            indexExpr.accept(b);
            b.endReadElement();
        };
        ParseResult.Expr isUnconnected = ParseResult.bool(b -> {
            b.beginGreaterOrEqual();
            indexExpr.accept(b);
            b.beginGetConnectedArgumentCount();
            argumentsArray.accept(b);
            b.endGetConnectedArgumentCount();
            b.endGreaterOrEqual();
        });
        ParseResult.Expr isIndexDisconnected = ParseResult.bool(b -> {
            b.beginIsIndexDisconnected(index);
            argumentsArray.accept(b);
            b.endIsIndexDisconnected();
        });
        ParseResult.Expr disconnectedOrRead = createIf(isIndexDisconnected, disconnectedValue, readElementValue);
        ParseResult.Expr hasDisconnectedIndices = ParseResult.bool(b -> {
            b.beginHasDisconnectIndices();
            argumentsArray.accept(b);
            b.endHasDisconnectIndices();
        });
        ParseResult.Expr connectedRead = createIf(hasDisconnectedIndices, disconnectedOrRead, readElementValue);
        ParseResult.Expr readUnconnectedArgument = createReadFrameSlot(slot, scope);
        return createIf(isUnconnected, readUnconnectedArgument, connectedRead);
    }

    public ParseResult.Expr createGuardDisconnectedArgumentWrite(int index, ParseResult.Expr argumentsArray, ParseResult.Expr rhs, JSFrameSlot slot, LoadScopeFrame scope) {
        ParseResult.Expr indexExpr = createConstantInteger(index);
        ParseResult.Expr writeElementValue = b -> {
            b.beginWriteElement(false);
            argumentsArray.accept(b);
            indexExpr.accept(b);
            rhs.accept(b);
            b.endWriteElement();
        };
        ParseResult.Expr isUnconnected = ParseResult.bool(b -> {
            b.beginGreaterOrEqual();
            indexExpr.accept(b);
            b.beginGetConnectedArgumentCount();
            argumentsArray.accept(b);
            b.endGetConnectedArgumentCount();
            b.endGreaterOrEqual();
        });
        ParseResult.Expr setDisconnectedValue = b -> {
            b.beginSetDisconnectedIndexValue(index);
            argumentsArray.accept(b);
            rhs.accept(b);
            b.endSetDisconnectedIndexValue();
        };
        ParseResult.Expr isIndexDisconnected = ParseResult.bool(b -> {
            b.beginIsIndexDisconnected(index);
            argumentsArray.accept(b);
            b.endIsIndexDisconnected();
        });
        ParseResult.Expr disconnectedOrWrite = createIf(isIndexDisconnected, setDisconnectedValue, writeElementValue);
        ParseResult.Expr hasDisconnectedIndices = ParseResult.bool(b -> {
            b.beginHasDisconnectIndices();
            argumentsArray.accept(b);
            b.endHasDisconnectIndices();
        });
        ParseResult.Expr connectedWrite = createIf(hasDisconnectedIndices, disconnectedOrWrite, writeElementValue);
        ParseResult.Expr writeUnconnectedArgument = createWriteFrameSlot(slot, scope, rhs);
        return createIf(isUnconnected, writeUnconnectedArgument, connectedWrite);
    }

    public ParseResult.Expr createModuleBody(ParseResult.Expr moduleBody) {
        return moduleBody;
    }

    public ParseResult.Void createModuleInitializeEnvironment(ParseResult.Void moduleBody, JSFrameSlot blockScopeSlot) {
        return b -> {
            b.beginBlock();
            moduleBody.acceptVoid(b);
            b.beginSetModuleEnvironment();
            b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            b.endSetModuleEnvironment();
            b.endBlock();
        };
    }

    public ParseResult.Void createLoadModuleEnvironment(JSFrameSlot blockScopeSlot) {
        return b -> {
            b.beginStoreLocal(blockScopeSlot.getBytecodeLocal());
            b.emitGetModuleEnvironment();
            b.endStoreLocal();
        };
    }

    public ParseResult.Void createInitializeModuleAsyncContext(JSFrameSlot asyncContextSlot) {
        return b -> {
            b.beginStoreLocal(asyncContextSlot.getBytecodeLocal());
            b.beginCreateAsyncContext();
            b.emitLoadArgumentOptional(1);
            b.endCreateAsyncContext();
            b.endStoreLocal();
        };
    }

    public ParseResult.Expr createModuleYield(JSFrameSlot blockScopeSlot, JSFrameSlot asyncContextSlot) {
        return (b) -> {
            b.beginStoreLocal(asyncContextSlot.getBytecodeLocal());
            b.beginCreateAsyncContext();
            b.beginModuleYield();
            b.emitLoadArgument(JSArguments.RUNTIME_ARGUMENT_COUNT);
            b.emitLoadLocal(blockScopeSlot.getBytecodeLocal());
            b.endModuleYield();
            b.endCreateAsyncContext();
            b.endStoreLocal();
            loadUndefined().accept(b);
        };
    }

    public ParseResult.Expr createTopLevelAsyncModuleBody(ParseResult.Expr moduleBody, JSFrameSlot asyncContextSlot) {
        return b -> {
            b.beginBlock();
            b.beginTryCatch();
            // try
            b.beginBlock();
            moduleBody.acceptVoid(b);
            createAsyncReturn(createConstantUndefined(), asyncContextSlot).acceptVoid(b);
            b.endBlock();
            // catch
            b.beginBlock();
            createAsyncReject(asyncContextSlot, emitLoadExceptionAsErrorObject()).acceptVoid(b);
            b.endBlock();
            b.endTryCatch();
            loadUndefined().accept(b);
            b.endBlock();
        };
    }

    public ParseResult.Expr createImportMeta(ParseResult.Expr moduleNode) {
        return b -> {
            b.beginImportMeta();
            moduleNode.accept(b);
            b.endImportMeta();
        };
    }

    public ParseResult.Expr createResolveStarImport(ParseResult.Expr moduleNode, ModuleRequest moduleRequest) {
        return b -> {
            b.beginResolveStarImport(moduleRequest);
            moduleNode.accept(b);
            b.endResolveStarImport();
        };
    }

    public ParseResult.Expr createResolveNamedImport(ParseResult.Expr moduleNode, ModuleRequest moduleRequest, TruffleString importName) {
        return b -> {
            b.beginResolveNamedImport(moduleRequest, importName);
            moduleNode.accept(b);
            b.endResolveNamedImport();
        };
    }

    public ParseResult.Expr createReadImportBinding(ParseResult.Expr readLocal) {
        return b -> {
            b.beginReadImportBinding();
            readLocal.accept(b);
            b.endReadImportBinding();
        };
    }

    public ParseResult.Expr createImportCall(ImportPhase phase, ParseResult.Expr argument, ParseResult.Expr options, ScriptOrModule activeScriptOrModule) {
        ParseResult.Expr optionsNode = options != null ? options : ParseResult.undefined();
        return b -> {
            b.beginImportCall(phase, activeScriptOrModule);
            argument.accept(b);
            optionsNode.accept(b);
            b.endImportCall();
        };
    }

    public ParseResult.Expr createResolveSourceImport(ParseResult.Expr moduleNode, ModuleRequest moduleRequest) {
        return b -> {
            b.beginResolveSourceImport(moduleRequest);
            moduleNode.accept(b);
            b.endResolveSourceImport();
        };
    }

    public ParseResult.Expr createRestObject(ParseResult.Expr source, ParseResult.Expr excludedNames) {
        return b -> {
            if (excludedNames == null) {
                b.beginRestObject();
                source.accept(b);
                b.endRestObject();
            } else {
                b.beginRestObjectExcluded();
                source.accept(b);
                excludedNames.accept(b);
                b.endRestObjectExcluded();
            }
        };
    }

    public ParseResult.Expr createInitializeInstanceElements(ParseResult.Expr target, ParseResult.Expr constructor) {
        return (b) -> {
            b.beginInitializeInstanceElements();
            target.accept(b);
            constructor.accept(b);
            b.beginGetHiddenProperty(JSFunction.CLASS_ELEMENTS_ID);
            constructor.accept(b);
            b.endGetHiddenProperty();
            b.beginGetHiddenProperty(JSFunction.CLASS_INITIALIZERS_ID);
            constructor.accept(b);
            b.endGetHiddenProperty();
            b.beginGetHiddenProperty(JSFunction.PRIVATE_BRAND_ID);
            constructor.accept(b);
            b.endGetHiddenProperty();
            b.endInitializeInstanceElements();
        };
    }

    public ParseResult.Void createInitializeStaticElements(ParseResult.Expr constructor, ParseResult.Expr staticElements) {
        return (b) -> {
            b.beginInitializeStaticElements();
            constructor.accept(b);
            staticElements.accept(b);
            b.endInitializeStaticElements();
        };
    }

    public ParseResult.Void createApplyElementDecorators(int index, boolean isStatic, ParseResult.Expr elements, ParseResult.Expr homeObject, ParseResult.Expr extraInitializers) {
        return b -> {
            b.beginApplyElementDecorators(index, isStatic);
            elements.accept(b);
            homeObject.accept(b);
            extraInitializers.accept(b);
            b.endApplyElementDecorators();
        };
    }

    public ParseResult.Void createApplyPrivateElementDecorators(int index, boolean isStatic, ParseResult.Expr elements, ParseResult.Expr homeObject, ParseResult.Expr privateBrand,
                    ParseResult.Expr extraInitializers) {
        return b -> {
            b.beginApplyPrivateElementDecorators(index, isStatic);
            elements.accept(b);
            homeObject.accept(b);
            privateBrand.accept(b);
            extraInitializers.accept(b);
            b.endApplyPrivateElementDecorators();
        };
    }

    public ParseResult.Expr createClassElementValue(int index, ParseResult.Expr elements) {
        return b -> {
            b.beginClassElementValue(index);
            elements.accept(b);
            b.endClassElementValue();
        };
    }

    public ParseResult.Expr createClassElementAccessor(int index, ParseResult.Expr previous, ParseResult.Expr elements) {
        return b -> {
            b.beginClassElementAccessor(index);
            previous.accept(b);
            elements.accept(b);
            b.endClassElementAccessor();
        };
    }

    public ParseResult.Expr createApplyClassDecorators(TruffleString className, ParseResult.Expr constructor, ParseResult.Expr decorators, ParseResult.Expr extraInitializers) {
        return b -> {
            b.beginApplyClassDecorators();
            b.emitLoadConstant(className != null ? className : Strings.EMPTY_STRING);
            constructor.accept(b);
            decorators.accept(b);
            extraInitializers.accept(b);
            b.endApplyClassDecorators();
        };
    }

    public ParseResult.Expr createSimpleArrayList() {
        return JSBytecodeRootNodeGen.Builder::emitNewSimpleArrayList;
    }

    public ParseResult.Expr createSimpleArrayListToArray(ParseResult.Expr list) {
        return b -> {
            b.beginSimpleArrayListToArray();
            list.accept(b);
            b.endSimpleArrayListToArray();
        };
    }

    public ParseResult.Void createRunInitializers(ParseResult.Expr target, ParseResult.Expr initializers) {
        return b -> {
            b.beginRunInitializers();
            target.accept(b);
            initializers.accept(b);
            b.endRunInitializers();
        };
    }

    public ParseResult.Expr createNewPrivateName(TruffleString description) {
        String javaDescription = Strings.toJavaString(description);
        return b -> b.emitNewPrivateName(javaDescription);
    }

    public ParseResult.Expr createPrivateFieldGet(ParseResult.Expr target, ParseResult.Expr key, TruffleString keyName) {
        return b -> {
            b.beginPrivateFieldGet(keyName);
            target.accept(b);
            key.accept(b);
            b.endPrivateFieldGet();
        };
    }

    public ParseResult.Expr createPrivateFieldSet(ParseResult.Expr target, ParseResult.Expr key, ParseResult.Expr value, ParseResult.Expr brand, TruffleString keyName) {
        if (brand != null) {
            return b -> {
                b.beginPrivateAccessorSet(keyName);
                target.accept(b);
                key.accept(b);
                value.accept(b);
                brand.accept(b);
                b.endPrivateAccessorSet();
            };
        }
        return b -> {
            b.beginPrivateFieldSet(keyName);
            target.accept(b);
            key.accept(b);
            value.accept(b);
            b.endPrivateFieldSet();
        };
    }

    public ParseResult.Expr createPrivateBrandCheck(ParseResult.Expr targetNode, ParseResult.Expr brandNode) {
        return b -> {
            b.beginPrivateBrandCheck();
            targetNode.accept(b);
            brandNode.accept(b);
            b.endPrivateBrandCheck();
        };
    }

    public ParseResult.Expr createGetPrivateBrand(ParseResult.Expr constructorNode) {
        return b -> {
            b.beginGetHiddenProperty(JSFunction.PRIVATE_BRAND_ID);
            constructorNode.accept(b);
            b.endGetHiddenProperty();
        };
    }

    public ParseResult.Expr createToArrayIndexNoString(ParseResult.Expr key) {
        return b -> {
            b.beginToArrayIndexNoString();
            key.accept(b);
            b.endToArrayIndexNoString();
        };
    }

    public ParseResult.Expr createToPropertyKey(ParseResult.Expr key) {
        if (key.constantValue() instanceof TruffleString) {
            return key;
        }
        return b -> {
            b.beginToPropertyKey();
            key.accept(b);
            b.endToPropertyKey();
        };
    }

    public ParseResult.Expr createNamedEvaluation(ParseResult.Expr expressionNode, ParseResult.Expr nameNode) {
        return b -> {
            b.beginNamedEvaluation();
            expressionNode.accept(b);
            nameNode.accept(b);
            b.endNamedEvaluation();
        };
    }

    public InternalSlotId createInternalSlotId(String description, int ordinal) {
        return new InternalSlotId(description, ordinal);
    }

    public ParseResult.Expr createPrivateFieldIn(ParseResult.Expr left, ParseResult.Expr right) {
        return b -> {
            b.beginPrivateFieldIn();
            left.accept(b);
            right.accept(b);
            b.endPrivateFieldIn();
        };
    }

    public ScriptOrModule createScript(JSContext context, Source source) {
        return new ScriptOrModule(context, source);
    }

    public ParseResult.Expr createToObjectForWithStatement(JSContext context, ParseResult.Expr operand) {
        if (context.isOptionNashornCompatibilityMode()) {
            return b -> {
                b.beginWithStatementToObject();
                operand.accept(b);
                b.endWithStatementToObject();
            };
        } else {
            return createToObject(operand);
        }
    }

    // #####

    public static BytecodeFactory getDefaultInstance() {
        return FACTORY;
    }
}
