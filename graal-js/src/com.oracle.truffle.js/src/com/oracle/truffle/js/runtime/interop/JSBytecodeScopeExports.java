/*
 * Copyright (c) 2026, 2026, Oracle and/or its affiliates. All rights reserved.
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
package com.oracle.truffle.js.runtime.interop;

import java.util.ArrayList;
import java.util.List;

import com.oracle.truffle.api.CompilerAsserts;
import com.oracle.truffle.api.CompilerDirectives.TruffleBoundary;
import com.oracle.truffle.api.bytecode.BytecodeNode;
import com.oracle.truffle.api.bytecode.Instruction;
import com.oracle.truffle.api.bytecode.Instruction.Argument;
import com.oracle.truffle.api.bytecode.LocalVariable;
import com.oracle.truffle.api.bytecode.SourceInformation;
import com.oracle.truffle.api.bytecode.TagTreeNode;
import com.oracle.truffle.api.frame.Frame;
import com.oracle.truffle.api.frame.FrameDescriptor;
import com.oracle.truffle.api.frame.FrameSlotKind;
import com.oracle.truffle.api.frame.VirtualFrame;
import com.oracle.truffle.api.interop.InteropLibrary;
import com.oracle.truffle.api.interop.InvalidArrayIndexException;
import com.oracle.truffle.api.interop.NodeLibrary;
import com.oracle.truffle.api.interop.TruffleObject;
import com.oracle.truffle.api.interop.UnknownIdentifierException;
import com.oracle.truffle.api.interop.UnsupportedMessageException;
import com.oracle.truffle.api.library.ExportLibrary;
import com.oracle.truffle.api.library.ExportMessage;
import com.oracle.truffle.api.nodes.Node;
import com.oracle.truffle.api.nodes.RootNode;
import com.oracle.truffle.api.object.DynamicObject;
import com.oracle.truffle.api.source.SourceSection;
import com.oracle.truffle.api.strings.TruffleString;
import com.oracle.truffle.js.lang.JavaScriptLanguage;
import com.oracle.truffle.js.nodes.JSFrameSlot;
import com.oracle.truffle.js.nodes.access.ScopeFrameNode;
import com.oracle.truffle.js.nodes.bytecode.JSBytecodeRootNode;
import com.oracle.truffle.js.nodes.interop.ImportValueNode;
import com.oracle.truffle.js.nodes.module.ReadImportBindingNode;
import com.oracle.truffle.js.runtime.Errors;
import com.oracle.truffle.js.runtime.JSArguments;
import com.oracle.truffle.js.runtime.JSFrameUtil;
import com.oracle.truffle.js.runtime.JSRuntime;
import com.oracle.truffle.js.runtime.Properties;
import com.oracle.truffle.js.runtime.Strings;
import com.oracle.truffle.js.runtime.builtins.JSFunction;
import com.oracle.truffle.js.runtime.builtins.JSFunctionObject;
import com.oracle.truffle.js.runtime.objects.ExportResolution;
import com.oracle.truffle.js.runtime.objects.JSDynamicObject;
import com.oracle.truffle.js.runtime.objects.Undefined;

/** JavaScript scope semantics for Bytecode DSL tag-tree nodes. */
@ExportLibrary(value = NodeLibrary.class, receiverType = TagTreeNode.class)
@SuppressWarnings({"static-method", "unused"})
public final class JSBytecodeScopeExports {

    private JSBytecodeScopeExports() {
    }

    @ExportMessage
    static boolean hasScope(TagTreeNode node, Frame frame) {
        return true;
    }

    @ExportMessage
    static Object getScope(TagTreeNode node, Frame frame, boolean nodeEnter) {
        return new BytecodeScope(node, frame, nodeEnter);
    }

    @ExportMessage
    static boolean hasReceiverMember(TagTreeNode node, Frame frame) {
        return frame != null;
    }

    @ExportMessage
    static Object getReceiverMember(TagTreeNode node, Frame frame) throws UnsupportedMessageException {
        if (frame == null) {
            throw UnsupportedMessageException.create();
        }
        return ScopeVariables.RECEIVER_MEMBER;
    }

    @ExportMessage
    static boolean hasRootInstance(TagTreeNode node, Frame frame) {
        return frame != null;
    }

    @ExportMessage
    static Object getRootInstance(TagTreeNode node, Frame frame) throws UnsupportedMessageException {
        if (frame == null) {
            throw UnsupportedMessageException.create();
        }
        return JSFrameUtil.getFunctionObjectNoCast(frame);
    }

    @ExportLibrary(InteropLibrary.class)
    static final class BytecodeScope implements TruffleObject {
        final TagTreeNode tagNode;
        final Frame frame;
        final int bci;
        final BytecodeNode bytecode;
        final List<ScopeLayer> layers;
        final int firstLayer;
        private ScopeMembersArray members;

        BytecodeScope(TagTreeNode tagNode, Frame frame, boolean nodeEnter) {
            this(tagNode, frame, nodeEnter ? tagNode.getEnterBytecodeIndex() : tagNode.getReturnBytecodeIndex(), null, 0);
        }

        private BytecodeScope(TagTreeNode tagNode, Frame frame, int bci, List<ScopeLayer> layers, int firstLayer) {
            this.tagNode = tagNode;
            this.bytecode = tagNode.getBytecodeNode();
            this.frame = normalizeFrame(frame, bytecode);
            this.bci = bci;
            this.layers = layers == null ? collectLayers() : layers;
            this.firstLayer = firstLayer;
        }

        private static Frame normalizeFrame(Frame frame, BytecodeNode bytecode) {
            if (frame == null || frame.getFrameDescriptor() == ((RootNode) bytecode.getBytecodeRootNode()).getFrameDescriptor()) {
                return frame;
            }
            for (Object argument : frame.getArguments()) {
                if (argument instanceof Frame candidate && candidate.getFrameDescriptor() == ((RootNode) bytecode.getBytecodeRootNode()).getFrameDescriptor()) {
                    return candidate;
                }
            }
            return frame;
        }

        @ExportMessage
        boolean isScope() {
            return true;
        }

        @ExportMessage
        boolean hasLanguageId() {
            return true;
        }

        @ExportMessage
        String getLanguageId() {
            return JavaScriptLanguage.ID;
        }

        @ExportMessage
        boolean hasMembers() {
            return true;
        }

        @ExportMessage
        Object getMembers(boolean includeInternal) {
            ScopeMembersArray result = members;
            if (result == null) {
                result = new ScopeMembersArray(collectMemberKeys());
                members = result;
            }
            return result;
        }

        @ExportMessage
        boolean isMemberReadable(String member) {
            return findLocation(member) != null;
        }

        @ExportMessage
        boolean isMemberModifiable(String member) {
            Location location = findLocation(member);
            return frame != null && location != null && location.isModifiable();
        }

        @ExportMessage
        Object readMember(String member) throws UnknownIdentifierException {
            Location location = findLocation(member);
            if (location == null) {
                throw UnknownIdentifierException.create(member);
            }
            if (frame == null) {
                return Undefined.instance;
            }
            return location.read();
        }

        @ExportMessage
        void writeMember(String member, Object value) throws UnknownIdentifierException {
            Location location = findLocation(member);
            if (frame == null || location == null || !location.isModifiable()) {
                throw UnknownIdentifierException.create(member);
            }
            location.write(ImportValueNode.getUncached().executeWithTarget(value));
        }

        @ExportMessage
        boolean isMemberInsertable(String member) {
            return false;
        }

        @TruffleBoundary
        @ExportMessage
        boolean hasScopeParent() {
            return firstLayer + 1 < layers.size();
        }

        @TruffleBoundary
        @ExportMessage
        Object getScopeParent() throws UnsupportedMessageException {
            if (!hasScopeParent()) {
                throw UnsupportedMessageException.create();
            }
            return new BytecodeScope(tagNode, frame, bci, layers, firstLayer + 1);
        }

        @ExportMessage
        boolean hasSourceLocation() {
            return sourceSection() != null;
        }

        @ExportMessage
        SourceSection getSourceLocation() throws UnsupportedMessageException {
            SourceSection section = sourceSection();
            if (section == null) {
                throw UnsupportedMessageException.create();
            }
            return section;
        }

        @TruffleBoundary
        @ExportMessage
        Object toDisplayString(boolean allowSideEffects) {
            ScopeLayer layer = layers.get(firstLayer);
            if (layer.block) {
                return "block";
            }
            String name = layer.sourceNode == null ? null : layer.sourceNode.getRootNode().getName();
            return name == null ? "" : name;
        }

        @TruffleBoundary
        private SourceSection sourceSection() {
            ScopeLayer layer = layers.get(firstLayer);
            if (layer.sourceSection != null) {
                return layer.sourceSection;
            } else if (layer.sourceNode == tagNode) {
                return tagNode.getSourceSection();
            }
            return layer.sourceNode == null ? null : layer.sourceNode.getEncapsulatingSourceSection();
        }

        @TruffleBoundary
        private Location findLocation(String member) {
            TruffleString name = Strings.fromJavaString(member);
            for (int i = firstLayer; i < layers.size(); i++) {
                for (Location location : layers.get(i).locations) {
                    if (name.equals(location.name)) {
                        return location;
                    }
                }
            }
            return null;
        }

        @TruffleBoundary
        private Object[] collectMemberKeys() {
            List<Object> keys = new ArrayList<>();
            for (int i = firstLayer; i < layers.size(); i++) {
                ScopeLayer layer = layers.get(i);
                for (Location location : layer.locations) {
                    if (location.enumerable) {
                        SourceSection declarationSection = location.getSourceSection();
                        keys.add(declarationSection == null ? new ScopeMembers.Key(location.name, layer.sourceNode) : new BytecodeMemberKey(location.name, declarationSection));
                    }
                }
            }
            return keys.toArray();
        }

        @TruffleBoundary
        private List<ScopeLayer> collectLayers() {
            List<ScopeLayer> result = new ArrayList<>();
            if (frame != null) {
                Object blockScope = findCurrentBlockScope();
                if (blockScope instanceof Frame blockFrame) {
                    collectBlockFrames(result, blockFrame, tagNode);
                }
            }
            collectBytecodeLayers(result, frame, (RootNode) bytecode.getBytecodeRootNode());

            if (frame != null && !isModuleRoot()) {
                Frame enclosing = JSArguments.getEnclosingFrame(frame.getArguments());
                while (enclosing != null && enclosing != JSFrameUtil.NULL_MATERIALIZED_FRAME) {
                    RootNode enclosingRoot = rootForFrame(enclosing);
                    Frame nextEnclosing = JSArguments.getEnclosingFrame(enclosing.getArguments());
                    int firstBlockLayer = result.size();
                    Frame functionFrame = collectBlockFrames(result, enclosing, enclosingRoot);
                    ScopeLayer functionLayer;
                    if (functionFrame != null) {
                        functionLayer = collectFrameLayer(functionFrame, enclosingRoot, false);
                        nextEnclosing = JSArguments.getEnclosingFrame(functionFrame.getArguments());
                    } else if (firstBlockLayer < result.size()) {
                        enclosing = nextEnclosing;
                        continue;
                    } else {
                        functionLayer = new ScopeLayer(enclosingRoot, false);
                        functionLayer.locations.add(new ReceiverLocation(enclosing, enclosingRoot));
                    }
                    for (int i = result.size() - 1; i >= firstBlockLayer; i--) {
                        ScopeLayer blockLayer = result.get(i);
                        if (blockLayer.eval) {
                            functionLayer.locations.addAll(0, blockLayer.locations);
                            result.remove(i);
                        }
                    }
                    mergeOrAddFunctionLayer(result, functionLayer);
                    if (isModuleRoot(enclosingRoot)) {
                        break;
                    }
                    enclosing = nextEnclosing;
                }
            }
            return result;
        }

        private boolean isModuleRoot() {
            return isModuleRoot((RootNode) bytecode.getBytecodeRootNode());
        }

        private static boolean isModuleRoot(Node sourceNode) {
            if (sourceNode == null) {
                return false;
            }
            RootNode root = sourceNode instanceof RootNode rootNode ? rootNode : sourceNode.getRootNode();
            return root instanceof JSBytecodeRootNode bytecodeRoot && bytecodeRoot.getFunctionData().isModule();
        }

        private static void mergeOrAddFunctionLayer(List<ScopeLayer> layers, ScopeLayer functionLayer) {
            if (!layers.isEmpty()) {
                ScopeLayer previous = layers.get(layers.size() - 1);
                if (!previous.block && previous.sourceNode != null && functionLayer.sourceNode != null &&
                                previous.sourceNode.getRootNode() == functionLayer.sourceNode.getRootNode()) {
                    for (Location location : functionLayer.locations) {
                        boolean duplicate = false;
                        for (Location existing : previous.locations) {
                            if (existing.name.equals(location.name)) {
                                duplicate = true;
                                break;
                            }
                        }
                        if (!duplicate) {
                            previous.locations.add(location);
                        }
                    }
                    return;
                }
            }
            layers.add(functionLayer);
        }

        private Object findCurrentBlockScope() {
            int count = bytecode.getLocalCount(bci);
            for (int i = 0; i < count; i++) {
                if (ScopeFrameNode.BLOCK_SCOPE_IDENTIFIER.equals(bytecode.getLocalName(bci, i))) {
                    return bytecode.getLocalValue(bci, frame, i);
                }
            }
            return null;
        }

        private static Frame collectBlockFrames(List<ScopeLayer> result, Frame start, Node sourceNode) {
            Frame current = start;
            while (current != null && current != JSFrameUtil.NULL_MATERIALIZED_FRAME && ScopeFrameNode.isBlockScopeFrame(current)) {
                Object parent = current.getValue(ScopeFrameNode.PARENT_SCOPE_SLOT_INDEX);
                boolean outermostModuleBlock = isModuleRoot(sourceNode) && !(parent instanceof Frame parentFrame && ScopeFrameNode.isBlockScopeFrame(parentFrame));
                result.add(collectFrameLayer(current, sourceNode, true, outermostModuleBlock));
                current = parent instanceof Frame parentFrame ? parentFrame : null;
            }
            return current;
        }

        private void collectBytecodeLayers(List<ScopeLayer> result, Frame targetFrame, RootNode sourceNode) {
            ScopeLayer functionLayer = new ScopeLayer(sourceNode, false);
            List<ScopeLayer> blockLayers = new ArrayList<>();
            List<LocalVariable> locals = bytecode.getLocals();
            List<SourceInformation> sourceInformation = bytecode.getSourceInformation();
            LocalRange rootRange = getRootRange(locals);
            boolean seenThis = false;
            int count = bytecode.getLocalCount(bci);
            for (int i = 0; i < count; i++) {
                Object identifier = bytecode.getLocalName(bci, i);
                Object info = bytecode.getLocalInfo(bci, i);
                LocalVariable local = findActiveLocal(locals, bci, i, identifier);
                if (JSFrameUtil.isThisSlotIdentifier(identifier)) {
                    functionLayer.locations.add(new BytecodeLocalLocation(ScopeVariables.RECEIVER_MEMBER, targetFrame, bytecode, bci, i, identifier, info, local, true));
                    seenThis = true;
                } else if (identifier instanceof TruffleString name && !JSFrameUtil.isInternalIdentifier(identifier)) {
                    BytecodeLocalLocation location = new BytecodeLocalLocation(name, targetFrame, bytecode, bci, i, identifier, info, local, false);
                    if (isBlockLocal(local, rootRange)) {
                        SourceSection scopeSection = findScopeSection(sourceInformation, locals, local);
                        ScopeLayer blockLayer = findOrCreateBlockLayer(blockLayers, sourceNode, scopeSection, local.getStartIndex(), local.getEndIndex());
                        if (location.hasPriorStore()) {
                            blockLayer.locations.add(new BytecodeLocalLocation(name, targetFrame, bytecode, bci, i, identifier, info, local, true));
                        }
                    } else {
                        boolean enumerable = !location.isLexical() || location.hasPriorStore();
                        functionLayer.locations.add(new BytecodeLocalLocation(name, targetFrame, bytecode, bci, i, identifier, info, local, enumerable));
                    }
                }
            }
            blockLayers.sort((a, b) -> Integer.compare(a.scopeSpan(), b.scopeSpan()));
            for (ScopeLayer blockLayer : blockLayers) {
                mergeOrAddBlockLayer(result, blockLayer);
            }
            if (!seenThis) {
                functionLayer.locations.add(new ReceiverLocation(targetFrame, sourceNode));
            }
            mergeOrAddFunctionLayer(result, functionLayer);
        }

        private static void mergeOrAddBlockLayer(List<ScopeLayer> layers, ScopeLayer blockLayer) {
            for (ScopeLayer existing : layers) {
                if (existing.block && existing.sourceSection != null && blockLayer.sourceSection != null && existing.sourceSection.equals(blockLayer.sourceSection)) {
                    existing.locations.addAll(blockLayer.locations);
                    return;
                }
            }
            int blockSpan = blockLayer.sourceSpan();
            int insertIndex = 0;
            while (insertIndex < layers.size() && layers.get(insertIndex).block && layers.get(insertIndex).sourceSpan() <= blockSpan) {
                insertIndex++;
            }
            layers.add(insertIndex, blockLayer);
        }

        private static LocalRange getRootRange(List<LocalVariable> locals) {
            LocalRange result = new LocalRange(-1, -1);
            for (LocalVariable local : locals) {
                if (local.getStartIndex() >= 0 && local.getEndIndex() - local.getStartIndex() > result.span()) {
                    result = new LocalRange(local.getStartIndex(), local.getEndIndex());
                }
            }
            return result;
        }

        private static LocalVariable findActiveLocal(List<LocalVariable> locals, int bci, int offset, Object identifier) {
            for (LocalVariable local : locals) {
                if (local.getLocalOffset() == offset && identifier.equals(local.getName()) &&
                                (local.getStartIndex() < 0 || local.getStartIndex() <= bci && bci < local.getEndIndex())) {
                    return local;
                }
            }
            return null;
        }

        private static boolean isBlockLocal(LocalVariable local, LocalRange rootRange) {
            return local != null && local.getStartIndex() >= 0 &&
                            (local.getStartIndex() != rootRange.startBci() || local.getEndIndex() != rootRange.endBci());
        }

        private record LocalRange(int startBci, int endBci) {
            int span() {
                return endBci - startBci;
            }
        }

        private static SourceSection findScopeSection(List<SourceInformation> sourceInformation, List<LocalVariable> locals, LocalVariable local) {
            if (local == null) {
                return null;
            }
            SourceSection best = null;
            for (SourceInformation candidate : sourceInformation) {
                if (candidate.getStartBytecodeIndex() <= local.getStartIndex() && local.getEndIndex() <= candidate.getEndBytecodeIndex()) {
                    SourceSection section = candidate.getSourceSection();
                    if (coversAllLocalRanges(sourceInformation, locals, local.getLocalIndex(), section) &&
                                    (best == null || section.getCharLength() < best.getCharLength())) {
                        best = section;
                    }
                }
            }
            return best;
        }

        private static boolean coversAllLocalRanges(List<SourceInformation> sourceInformation, List<LocalVariable> locals, int localIndex, SourceSection section) {
            for (LocalVariable local : locals) {
                if (local.getLocalIndex() == localIndex) {
                    boolean covered = false;
                    for (SourceInformation source : sourceInformation) {
                        if (section.equals(source.getSourceSection()) && source.getStartBytecodeIndex() <= local.getStartIndex() && local.getEndIndex() <= source.getEndBytecodeIndex()) {
                            covered = true;
                            break;
                        }
                    }
                    if (!covered) {
                        return false;
                    }
                }
            }
            return true;
        }

        private static ScopeLayer findOrCreateBlockLayer(List<ScopeLayer> layers, RootNode sourceNode, SourceSection scopeSection, int startBci, int endBci) {
            for (ScopeLayer layer : layers) {
                if (scopeSection != null ? scopeSection.equals(layer.sourceSection) : layer.sourceSection == null && layer.startBci == startBci && layer.endBci == endBci) {
                    return layer;
                }
            }
            ScopeLayer layer = new ScopeLayer(sourceNode, true, scopeSection, false, startBci, endBci);
            layers.add(layer);
            return layer;
        }

        private static ScopeLayer collectFrameLayer(Frame targetFrame, Node sourceNode, boolean block) {
            return collectFrameLayer(targetFrame, sourceNode, block, false);
        }

        private static ScopeLayer collectFrameLayer(Frame targetFrame, Node sourceNode, boolean block, boolean knownFunctionBlock) {
            CompilerAsserts.neverPartOfCompilation();
            FrameDescriptor descriptor = targetFrame.getFrameDescriptor();
            BlockScopeInfo scopeInfo = findBlockScopeInfo(sourceNode, descriptor);
            boolean functionBlock = knownFunctionBlock || scopeInfo != null && scopeInfo.functionBlock();
            SourceSection scopeSection = scopeInfo == null ? null : scopeInfo.sourceSection();
            ScopeLayer layer = new ScopeLayer(sourceNode, block && !functionBlock, scopeSection, isEvalFrame(descriptor));
            boolean seenThis = false;
            for (int slot = 0; slot < descriptor.getNumberOfSlots(); slot++) {
                Object identifier = descriptor.getSlotName(slot);
                if (ScopeFrameNode.PARENT_SCOPE_IDENTIFIER.equals(identifier)) {
                    continue;
                } else if (ScopeFrameNode.EVAL_SCOPE_IDENTIFIER.equals(identifier)) {
                    Object value = targetFrame.getValue(slot);
                    if (value instanceof JSDynamicObject evalScope && JSRuntime.isObject(evalScope)) {
                        for (Object key : DynamicObject.GetKeyArrayNode.getUncached().execute(evalScope)) {
                            if (key instanceof TruffleString name) {
                                layer.locations.add(new EvalLocation(name, evalScope, sourceNode));
                            }
                        }
                    }
                } else if (JSFrameUtil.isThisSlotIdentifier(identifier)) {
                    if (!block) {
                        layer.locations.add(new FrameSlotLocation(ScopeVariables.RECEIVER_MEMBER, targetFrame, descriptor, slot, true));
                        seenThis = true;
                    }
                } else if (identifier instanceof TruffleString name && !JSFrameUtil.isInternalIdentifier(identifier)) {
                    layer.locations.add(new FrameSlotLocation(name, targetFrame, descriptor, slot, !ScopeMembers.isUnsetFrameSlot(targetFrame, slot)));
                }
            }
            if (!block && !seenThis) {
                layer.locations.add(new ReceiverLocation(targetFrame, sourceNode));
            }
            return layer;
        }

        private static boolean isEvalFrame(FrameDescriptor descriptor) {
            return hasSlot(descriptor, ScopeFrameNode.EVAL_SCOPE_IDENTIFIER);
        }

        private static BlockScopeInfo findBlockScopeInfo(Node sourceNode, FrameDescriptor descriptor) {
            if (sourceNode == null || !(sourceNode.getRootNode() instanceof JSBytecodeRootNode bytecodeRoot)) {
                return null;
            }
            for (Instruction instruction : bytecodeRoot.getBytecodeNode().getInstructions()) {
                boolean matchingDescriptor = false;
                Boolean functionBlock = null;
                for (Argument argument : instruction.getArguments()) {
                    if (argument.getKind() == Argument.Kind.CONSTANT) {
                        Object constant = argument.asConstant();
                        if (constant == descriptor) {
                            matchingDescriptor = true;
                        } else if ("functionBlock".equals(argument.getName()) && constant instanceof Boolean value) {
                            functionBlock = value;
                        }
                    }
                }
                if (matchingDescriptor && functionBlock != null) {
                    return new BlockScopeInfo(instruction.getSourceSection(), functionBlock);
                }
            }
            return null;
        }

        private record BlockScopeInfo(SourceSection sourceSection, boolean functionBlock) {
        }

        private static boolean hasSlot(FrameDescriptor descriptor, Object identifier) {
            for (int slot = 0; slot < descriptor.getNumberOfSlots(); slot++) {
                if (identifier.equals(descriptor.getSlotName(slot))) {
                    return true;
                }
            }
            return false;
        }

        private static RootNode rootForFrame(Frame targetFrame) {
            Object function = JSFrameUtil.getFunctionObjectNoCast(targetFrame);
            if (function == null) {
                return null;
            }
            return JSFunction.getFunctionRootNode((JSFunctionObject) function);
        }
    }

    static final class ScopeLayer {
        final Node sourceNode;
        final boolean block;
        final SourceSection sourceSection;
        final boolean eval;
        final int startBci;
        final int endBci;
        final List<Location> locations = new ArrayList<>();

        ScopeLayer(Node sourceNode, boolean block) {
            this(sourceNode, block, null, false);
        }

        ScopeLayer(Node sourceNode, boolean block, SourceSection sourceSection) {
            this(sourceNode, block, sourceSection, false);
        }

        ScopeLayer(Node sourceNode, boolean block, SourceSection sourceSection, boolean eval) {
            this(sourceNode, block, sourceSection, eval, -1, -1);
        }

        ScopeLayer(Node sourceNode, boolean block, SourceSection sourceSection, boolean eval, int startBci, int endBci) {
            this.sourceNode = sourceNode;
            this.block = block;
            this.sourceSection = sourceSection;
            this.eval = eval;
            this.startBci = startBci;
            this.endBci = endBci;
        }

        int scopeSpan() {
            return startBci < 0 ? Integer.MAX_VALUE : endBci - startBci;
        }

        int sourceSpan() {
            return sourceSection != null && sourceSection.hasCharIndex() ? sourceSection.getCharLength() : scopeSpan();
        }
    }

    abstract static class Location {
        final TruffleString name;
        final boolean enumerable;

        Location(TruffleString name, boolean enumerable) {
            this.name = name;
            this.enumerable = enumerable;
        }

        abstract Object read();

        abstract boolean isModifiable();

        abstract void write(Object value);

        SourceSection getSourceSection() {
            return null;
        }
    }

    static final class BytecodeLocalLocation extends Location {
        final Frame frame;
        final BytecodeNode bytecode;
        final int bci;
        final int offset;
        final int localIndex;
        final JSFrameSlot metadata;
        final boolean receiver;

        BytecodeLocalLocation(TruffleString name, Frame frame, BytecodeNode bytecode, int bci, int offset, Object identifier, Object info, LocalVariable local, boolean enumerable) {
            super(name, enumerable);
            this.frame = frame;
            this.bytecode = bytecode;
            this.bci = bci;
            this.offset = offset;
            this.localIndex = local == null ? -1 : local.getLocalIndex();
            this.metadata = new JSFrameSlot(offset, identifier, JSFrameUtil.getFlagsFromInfo(info), FrameSlotKind.Illegal);
            this.receiver = JSFrameUtil.isThisSlotIdentifier(identifier);
        }

        @TruffleBoundary
        @Override
        Object read() {
            Object value = bytecode.getLocalValue(bci, frame, offset);
            if (receiver && (value == BytecodeNode.INVALID || value == Undefined.instance)) {
                return ScopeVariables.thisFromFunctionOrArguments(frame.getArguments());
            } else if (value == BytecodeNode.INVALID) {
                return Undefined.instance;
            } else if (JSFrameUtil.isImportBinding(metadata)) {
                return ReadImportBindingNode.create().execute((ExportResolution) value);
            }
            return value;
        }

        boolean isLexical() {
            return JSFrameUtil.isLet(metadata) || JSFrameUtil.isConst(metadata);
        }

        boolean hasPriorStore() {
            for (Instruction instruction : bytecode.getInstructions()) {
                if (instruction.getBytecodeIndex() < bci && isStoreToThisLocal(instruction)) {
                    return true;
                }
            }
            return false;
        }

        private boolean isStoreToThisLocal(Instruction instruction) {
            if (!instruction.getName().regionMatches(true, 0, "store.local", 0, "store.local".length())) {
                return false;
            }
            for (Argument argument : instruction.getArguments()) {
                if ((argument.getKind() == Argument.Kind.LOCAL_INDEX && localIndex >= 0 && argument.asLocalIndex() == localIndex) ||
                                (argument.getKind() == Argument.Kind.LOCAL_OFFSET && localIndex < 0 && argument.asLocalOffset() == offset)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        boolean isModifiable() {
            return !receiver && !JSFrameUtil.isConst(metadata) && !JSFrameUtil.isImportBinding(metadata);
        }

        @Override
        void write(Object value) {
            bytecode.setLocalValue(bci, frame, offset, value);
        }

        @Override
        @TruffleBoundary
        SourceSection getSourceSection() {
            if (receiver || JSFrameUtil.isParam(metadata)) {
                return ((RootNode) bytecode.getBytecodeRootNode()).getSourceSection();
            }
            for (Instruction instruction : bytecode.getInstructions()) {
                if (!instruction.getName().regionMatches(true, 0, "store.local", 0, "store.local".length())) {
                    continue;
                }
                boolean matches = false;
                for (Argument argument : instruction.getArguments()) {
                    if (argument.getKind() == Argument.Kind.LOCAL_INDEX && localIndex >= 0) {
                        matches = argument.asLocalIndex() == localIndex;
                    } else if (argument.getKind() == Argument.Kind.LOCAL_OFFSET && localIndex < 0) {
                        matches = argument.asLocalOffset() == offset;
                    }
                    if (matches) {
                        SourceSection section = instruction.getSourceSection();
                        if (section != null) {
                            return section;
                        }
                    }
                }
            }
            return null;
        }
    }

    static final class FrameSlotLocation extends Location {
        final Frame frame;
        final ScopeVariables.ResolvedSlot resolvedSlot;

        FrameSlotLocation(TruffleString name, Frame frame, FrameDescriptor descriptor, int slot, boolean enumerable) {
            super(name, enumerable);
            this.frame = frame;
            if (JSFrameUtil.isThisSlot(descriptor, slot)) {
                this.resolvedSlot = new ScopeVariables.ResolvedThisSlot(slot, 0, -1, descriptor);
            } else if (JSFrameUtil.isImportBinding(descriptor, slot)) {
                this.resolvedSlot = new ScopeVariables.ResolvedImportSlot(slot, 0, -1, descriptor);
            } else {
                this.resolvedSlot = new ScopeVariables.ResolvedSlot(slot, 0, -1, descriptor);
            }
        }

        @Override
        Object read() {
            return ScopeVariables.findReadNode(resolvedSlot).execute((VirtualFrame) frame);
        }

        @Override
        boolean isModifiable() {
            return resolvedSlot.isModifiable();
        }

        @Override
        void write(Object value) {
            ScopeVariables.findWriteNode(resolvedSlot).executeWrite((VirtualFrame) frame, value);
        }
    }

    static final class EvalLocation extends Location {
        final JSDynamicObject scope;
        final Object key;

        EvalLocation(TruffleString name, JSDynamicObject scope, Node sourceNode) {
            super(name, true);
            this.scope = scope;
            this.key = name;
        }

        @TruffleBoundary
        @Override
        Object read() {
            return Properties.getOrDefault(DynamicObject.GetNode.getUncached(), scope, key, Undefined.instance);
        }

        @Override
        boolean isModifiable() {
            return true;
        }

        @TruffleBoundary
        @Override
        void write(Object value) {
            Properties.putIfPresent(DynamicObject.PutNode.getUncached(), scope, key, value);
        }
    }

    static final class ReceiverLocation extends Location {
        final Frame frame;
        final Node sourceNode;

        ReceiverLocation(Frame frame, Node sourceNode) {
            super(ScopeVariables.RECEIVER_MEMBER, true);
            this.frame = frame;
            this.sourceNode = sourceNode;
        }

        @Override
        Object read() {
            return ScopeVariables.thisFromFunctionOrArguments(frame.getArguments());
        }

        @Override
        boolean isModifiable() {
            return false;
        }

        @TruffleBoundary
        @Override
        void write(Object value) {
            throw Errors.shouldNotReachHere();
        }

        @TruffleBoundary
        @Override
        SourceSection getSourceSection() {
            return sourceNode == null ? null : sourceNode.getRootNode().getSourceSection();
        }
    }

    @ExportLibrary(InteropLibrary.class)
    static final class BytecodeMemberKey implements TruffleObject {
        final TruffleString name;
        final SourceSection sourceSection;

        BytecodeMemberKey(TruffleString name, SourceSection sourceSection) {
            this.name = name;
            this.sourceSection = sourceSection;
        }

        @ExportMessage
        boolean isString() {
            return true;
        }

        @ExportMessage
        TruffleString asTruffleString() {
            return name;
        }

        @ExportMessage
        String asString() {
            return Strings.toJavaString(name);
        }

        @ExportMessage
        boolean hasSourceLocation() {
            return sourceSection.isAvailable();
        }

        @ExportMessage
        SourceSection getSourceLocation() throws UnsupportedMessageException {
            if (!sourceSection.isAvailable()) {
                throw UnsupportedMessageException.create();
            }
            return sourceSection;
        }
    }

    @ExportLibrary(InteropLibrary.class)
    static final class ScopeMembersArray implements TruffleObject {
        final Object[] members;

        ScopeMembersArray(Object[] members) {
            this.members = members;
        }

        @ExportMessage
        boolean hasArrayElements() {
            return true;
        }

        @ExportMessage
        long getArraySize() {
            return members.length;
        }

        @ExportMessage
        Object readArrayElement(long index) throws InvalidArrayIndexException {
            if (index < 0 || index >= members.length) {
                throw InvalidArrayIndexException.create(index);
            }
            return members[(int) index];
        }

        @ExportMessage
        boolean isArrayElementReadable(long index) {
            return index >= 0 && index < members.length;
        }
    }
}
