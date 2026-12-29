package dev.powerup.compiler;

import dev.powerup.language.SourceLocation;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.UnpackPattern;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class InstructionEmitter {
    private final PbcLimits limits;
    private final List<Instruction> instructions = new ArrayList<>();
    private final Map<Label, Integer> labels = new HashMap<>();
    private final List<ExceptionRegion> exceptionRegions = new ArrayList<>();
    private final Map<Instruction, Integer> defaultCounts = new IdentityHashMap<>();
    private final Map<Instruction, Integer> callSlots = new IdentityHashMap<>();
    private final Map<Instruction, Integer> unpackLeafCounts = new IdentityHashMap<>();
    private int nextLabel;
    private int entryStackHeight;
    private boolean synthetic;

    InstructionEmitter(PbcLimits limits) {
        this.limits = limits;
    }

    Label label() {
        return new Label(nextLabel++);
    }

    boolean synthetic() {
        return synthetic;
    }

    void synthetic(boolean synthetic) {
        this.synthetic = synthetic;
    }

    void entryStackHeight(int height) {
        if (height < 0 || height > limits.maxStack()) {
            throw new IllegalArgumentException("Invalid entry stack height");
        }
        entryStackHeight = height;
    }

    void mark(Label label) throws CompilationException {
        Objects.requireNonNull(label, "label");
        Integer previous = labels.putIfAbsent(label, instructions.size());
        if (previous != null && previous != instructions.size()) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Label was defined more than once."));
        }
    }

    void emit(PbcOpcode opcode) throws CompilationException {
        emit(opcode, 0, currentLocation());
    }

    void emit(PbcOpcode opcode, long operand) throws CompilationException {
        emit(opcode, operand, currentLocation());
    }

    void emit(PbcOpcode opcode, SourceLocation location) throws CompilationException {
        emit(opcode, 0, location);
    }

    void emit(PbcOpcode opcode, long operand, SourceLocation location) throws CompilationException {
        emit(opcode, operand, location, synthetic);
    }

    void emit(PbcOpcode opcode, long operand, SourceLocation location, boolean synthetic)
            throws CompilationException {
        Objects.requireNonNull(opcode, "opcode");
        Objects.requireNonNull(location, "location");
        if (operand < 0 || operand > 0xFFFFFFFFL) {
            throw new CompilationException(new CompilationDiagnostic(location,
                    CompilationDiagnosticCodes.COMPILATION_LIMIT, "Instruction operand is outside its unsigned range."));
        }
        instructions.add(new Instruction(opcode, operand, null, location, -1, synthetic));
    }

    void emitSynthetic(PbcOpcode opcode, SourceLocation location) throws CompilationException {
        emit(opcode, 0, location, true);
    }

    void emitSynthetic(PbcOpcode opcode, long operand, SourceLocation location)
            throws CompilationException {
        emit(opcode, operand, location, true);
    }

    Instruction lastInstruction() {
        return instructions.get(instructions.size() - 1);
    }

    void emitMakeFunction(long functionId, int defaultCount, SourceLocation location) throws CompilationException {
        if (defaultCount < 0) {
            throw new IllegalArgumentException("defaultCount must be non-negative");
        }
        emit(PbcOpcode.MAKE_FUNCTION, functionId, location);
        defaultCounts.put(instructions.get(instructions.size() - 1), defaultCount);
    }

    void emitMakeMethod(long memberId, int defaultCount, SourceLocation location) throws CompilationException {
        if (defaultCount < 0) {
            throw new IllegalArgumentException("defaultCount must be non-negative");
        }
        emit(PbcOpcode.MAKE_METHOD, memberId, location);
        defaultCounts.put(instructions.get(instructions.size() - 1), defaultCount);
    }

    void emitCallV2(long descriptorIndex, int slots, SourceLocation location) throws CompilationException {
        if (slots < 0) {
            throw new IllegalArgumentException("slots must be non-negative");
        }
        emit(PbcOpcode.CALL_V2, descriptorIndex, location);
        callSlots.put(instructions.get(instructions.size() - 1), slots);
    }

    void emitUnpackSequenceNested(long patternIndex, int leafCount, SourceLocation location)
            throws CompilationException {
        if (leafCount < 1 || patternIndex < 0 || patternIndex > 0xFFFF) {
            throw new IllegalArgumentException("Invalid nested unpack pattern reference");
        }
        long operand = ((long) UnpackPattern.NESTED_OPERAND_MARKER << 16) | patternIndex;
        emit(PbcOpcode.UNPACK_SEQUENCE, operand, location);
        unpackLeafCounts.put(instructions.get(instructions.size() - 1), leafCount);
    }

    void jump(PbcOpcode opcode, Label target) throws CompilationException {
        jump(opcode, target, currentLocation());
    }

    void jump(PbcOpcode opcode, Label target, SourceLocation location) throws CompilationException {
        jump(opcode, target, location, synthetic);
    }

    void jump(PbcOpcode opcode, Label target, SourceLocation location, boolean synthetic)
            throws CompilationException {
        Objects.requireNonNull(opcode, "opcode");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(location, "location");
        if (opcode != PbcOpcode.JUMP && opcode != PbcOpcode.JUMP_IF_FALSE
                && opcode != PbcOpcode.JUMP_IF_TRUE && opcode != PbcOpcode.FOR_ITER) {
            throw new CompilationException(new CompilationDiagnostic(location,
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Opcode is not a jump instruction."));
        }
        instructions.add(new Instruction(opcode, 0, target, location, -1, synthetic));
    }

    void jumpSynthetic(PbcOpcode opcode, Label target, SourceLocation location)
            throws CompilationException {
        jump(opcode, target, location, true);
    }

    void prependGeneratorAnchor(SourceLocation location) {
        Objects.requireNonNull(location, "location");
        Label originalStart = new Label(nextLabel++);
        instructions.add(0, new Instruction(PbcOpcode.LOAD_NONE, 0, null, location, -1, true));
        instructions.add(1, new Instruction(PbcOpcode.JUMP_IF_FALSE, 0, originalStart, location, -1, true));
        instructions.add(2, new Instruction(PbcOpcode.LOAD_NONE, 0, null, location, -1, true));
        instructions.add(3, new Instruction(PbcOpcode.YIELD_VALUE, 0, null, location, -1, true));
        for (Map.Entry<Label, Integer> entry : labels.entrySet()) {
            entry.setValue(entry.getValue() + 4);
        }
        labels.put(originalStart, 4);
    }

    ExceptionRegion exceptionRegion(PbcOpcode opcode, Label start, Label end, Label handler, Label cleanup,
                                    String exceptionName, SourceLocation location) {
        return new ExceptionRegion(opcode, start, end, handler, cleanup, exceptionName, location);
    }

    void emitSetup(ExceptionRegion region) throws CompilationException {
        emitSetup(region, synthetic);
    }

    void emitSetup(ExceptionRegion region, boolean synthetic) throws CompilationException {
        Objects.requireNonNull(region, "region");
        if (region.opcode != PbcOpcode.SETUP_EXCEPT && region.opcode != PbcOpcode.SETUP_FINALLY) {
            throw new CompilationException(new CompilationDiagnostic(region.location,
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Invalid exception setup opcode."));
        }
        emit(region.opcode, 0, region.location, synthetic);
        Instruction instruction = instructions.get(instructions.size() - 1);
        instruction.exceptionRegion = region;
        region.setup = instruction;
        exceptionRegions.add(region);
    }

    RelocatedFunction relocate() throws CompilationException {
        if (!exceptionRegions.isEmpty()) {
            return relocateExceptions();
        }
        int count = instructions.size();
        if (count == 0) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Function has no instructions."));
        }
        int[] targets = new int[count];
        Arrays.fill(targets, -1);
        for (int index = 0; index < count; index++) {
            Instruction instruction = instructions.get(index);
            if (instruction.isJump()) {
                Integer target = labels.get(instruction.target());
                if (target == null) {
                    throw error(instruction, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                            "Jump target label is undefined.");
                }
                targets[index] = target;
            }
        }

        boolean[] reachable = new boolean[count];
        ArrayDeque<Integer> work = new ArrayDeque<>();
        reachable[0] = true;
        work.add(0);
        while (!work.isEmpty()) {
            int index = work.removeFirst();
            Instruction instruction = instructions.get(index);
            if (instruction.opcode() == PbcOpcode.RETURN || instruction.opcode() == PbcOpcode.HALT
                    || instruction.opcode() == PbcOpcode.RAISE) {
                continue;
            }
            if (instruction.isJump()) {
                int target = targets[index];
                if (target >= 0 && target < count && !reachable[target]) {
                    reachable[target] = true;
                    work.add(target);
                }
            }
            if (instruction.opcode() != PbcOpcode.JUMP && index + 1 < count && !reachable[index + 1]) {
                reachable[index + 1] = true;
                work.add(index + 1);
            }
        }

        for (int index = 0; index < count; index++) {
            if (!reachable[index]) {
                continue;
            }
            Instruction instruction = instructions.get(index);
            if (instruction.isJump()) {
                int target = targets[index];
                if (target < 0 || target >= count || !reachable[target]) {
                    throw error(instruction, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                            "Reachable jump does not target an instruction in the same function.");
                }
            } else if (instruction.opcode() != PbcOpcode.RETURN && instruction.opcode() != PbcOpcode.HALT
                    && instruction.opcode() != PbcOpcode.RAISE && index + 1 >= count) {
                throw error(instruction, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                        "Reachable control flow falls off the function boundary.");
            }
        }

        int[] remap = new int[count];
        Arrays.fill(remap, -1);
        List<Instruction> kept = new ArrayList<>();
        List<Integer> oldIndexes = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            if (reachable[index]) {
                remap[index] = kept.size();
                kept.add(instructions.get(index));
                oldIndexes.add(index);
            }
        }
        if (kept.isEmpty()) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Function has no reachable instructions."));
        }
        for (int index = 0; index < kept.size(); index++) {
            Instruction instruction = kept.get(index);
            if (instruction.isJump()) {
                int oldTarget = targets[oldIndexes.get(index)];
                int newTarget = remap[oldTarget];
                if (newTarget < 0) {
                    throw error(instruction, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                            "Reachable jump targets an eliminated instruction.");
                }
                instruction.targetIndex = newTarget;
            }
        }
        int maxStack = analyzeStack(kept);
        return new RelocatedFunction(List.copyOf(kept), maxStack);
    }

    private RelocatedFunction relocateExceptions() throws CompilationException {
        int count = instructions.size();
        int[] targets = new int[count];
        Arrays.fill(targets, -1);
        for (int index = 0; index < count; index++) {
            Instruction instruction = instructions.get(index);
            if (instruction.isJump()) {
                Integer target = labels.get(instruction.target());
                if (target == null) {
                    throw error(instruction, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                            "Jump target label is undefined.");
                }
                targets[index] = target;
            }
        }

        List<OldExceptionRegion> oldRegions = new ArrayList<>();
        for (ExceptionRegion region : exceptionRegions) {
            int start = requiredLabel(region.start, region);
            int end = optionalLabel(region.end, count, region);
            int handler = requiredLabel(region.handler, region);
            int cleanup = region.cleanup == null ? -1 : requiredLabel(region.cleanup, region);
            oldRegions.add(new OldExceptionRegion(region, start, end, handler, cleanup));
        }

        boolean[] reachable = new boolean[count];
        ArrayDeque<Integer> work = new ArrayDeque<>();
        markReachable(0, reachable, work);
        while (!work.isEmpty()) {
            int index = work.removeFirst();
            Instruction instruction = instructions.get(index);
            PbcOpcode opcode = instruction.opcode();
            if (opcode == PbcOpcode.JUMP) {
                markReachable(targets[index], reachable, work);
            } else if (opcode != PbcOpcode.RETURN && opcode != PbcOpcode.HALT && opcode != PbcOpcode.RAISE
                    && opcode != PbcOpcode.END_FINALLY) {
                if (instruction.isJump()) {
                    markReachable(targets[index], reachable, work);
                }
                if (index + 1 < count) {
                    markReachable(index + 1, reachable, work);
                }
            }
            if (opcode == PbcOpcode.END_FINALLY) {
                for (OldExceptionRegion region : oldRegions) {
                    if (region.region.opcode == PbcOpcode.SETUP_FINALLY
                            && region.handler <= index && index < region.cleanup) {
                        markReachable(region.cleanup, reachable, work);
                    }
                }
            }
            for (OldExceptionRegion region : oldRegions) {
                if (region.start <= index && index < region.end
                        && (region.region.opcode == PbcOpcode.SETUP_FINALLY
                        || opcode != PbcOpcode.RETURN && opcode != PbcOpcode.HALT)) {
                    markReachable(region.handler, reachable, work);
                }
            }
        }

        int[] remap = new int[count];
        Arrays.fill(remap, -1);
        List<Instruction> kept = new ArrayList<>();
        List<Integer> oldIndexes = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            if (reachable[index]) {
                remap[index] = kept.size();
                kept.add(instructions.get(index));
                oldIndexes.add(index);
            }
        }
        if (kept.isEmpty()) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, "Function has no reachable instructions."));
        }
        for (int index = 0; index < kept.size(); index++) {
            Instruction instruction = kept.get(index);
            if (instruction.isJump()) {
                int oldTarget = targets[oldIndexes.get(index)];
                int newTarget = remap[oldTarget];
                if (newTarget < 0) {
                    throw error(instruction, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                            "Reachable jump targets an eliminated instruction.");
                }
                instruction.targetIndex = newTarget;
            }
        }

        List<RelocatedException> relocatedRegions = new ArrayList<>();
        for (OldExceptionRegion old : oldRegions) {
            if (!reachable[old.start]) {
                continue;
            }
            int start = remap[old.start];
            int handler = remap[old.handler];
            int end = remapBoundary(remap, old.end, kept.size());
            int cleanup = old.cleanup < 0 ? -1 : remap[old.cleanup];
            if (start < 0 || handler < 0 || end < 0 || old.cleanup >= 0 && cleanup < 0) {
                throw error(old.region.setup, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                        "Exception region target was eliminated during relocation.");
            }
            relocatedRegions.add(new RelocatedException(kept.get(start), start, end, handler, cleanup,
                    old.region.exceptionName, old.region.opcode));
        }
        int maxStack = analyzeExceptionStack(kept, relocatedRegions);
        return new RelocatedFunction(List.copyOf(kept), maxStack, List.copyOf(relocatedRegions));
    }

    private int analyzeExceptionStack(List<Instruction> code, List<RelocatedException> regions)
            throws CompilationException {
        int[] heights = new int[code.size()];
        int[] entries = new int[regions.size()];
        Arrays.fill(heights, -1);
        Arrays.fill(entries, -1);
        ArrayDeque<Integer> work = new ArrayDeque<>();
        heights[0] = entryStackHeight;
        work.add(0);
        int maximum = entryStackHeight;
        while (!work.isEmpty()) {
            int index = work.removeFirst();
            int height = heights[index];
            if (height < 0) {
                continue;
            }
            Instruction instruction = code.get(index);
            PbcOpcode opcode = instruction.opcode();
            maximum = Math.max(maximum, height);
            for (int region = 0; region < regions.size(); region++) {
                if (regions.get(region).protectedStart() == index) {
                    if (entries[region] >= 0 && entries[region] != height) {
                        throw error(instruction, CompilationDiagnosticCodes.STACK_MERGE,
                                "Exception region has inconsistent entry stack heights.");
                    }
                    entries[region] = height;
                }
            }
            int result = stackResult(instruction, height);
            if (result < 0) {
                if (opcode == PbcOpcode.RETURN && height > 1 || opcode == PbcOpcode.HALT && height != 0) {
                    throw error(instruction, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                            "Terminal instruction has an invalid operand-stack height.");
                }
                throw error(instruction, CompilationDiagnosticCodes.STACK_UNDERFLOW,
                        "Operand stack underflow or invalid operand count.");
            }
            maximum = Math.max(maximum, result);

            for (int region = 0; region < regions.size(); region++) {
                RelocatedException metadata = regions.get(region);
                if (metadata.protectedStart() <= index && index < metadata.protectedEnd()
                        && entries[region] >= 0
                        && (metadata.opcode() == PbcOpcode.SETUP_FINALLY
                        || opcode != PbcOpcode.RETURN && opcode != PbcOpcode.HALT)) {
                    int targetHeight = entries[region] + (metadata.opcode() == PbcOpcode.SETUP_EXCEPT ? 1 : 0);
                    relax(instruction, metadata.handler(), targetHeight, heights, work);
                }
            }

            if (opcode == PbcOpcode.RETURN || opcode == PbcOpcode.HALT || opcode == PbcOpcode.RAISE) {
                continue;
            }
            if (opcode == PbcOpcode.END_FINALLY) {
                for (int region = 0; region < regions.size(); region++) {
                    RelocatedException metadata = regions.get(region);
                    if (metadata.opcode() == PbcOpcode.SETUP_FINALLY
                            && metadata.handler() <= index && index < metadata.cleanup()) {
                        relax(instruction, metadata.cleanup(), result, heights, work);
                    }
                }
                continue;
            }
            if (opcode == PbcOpcode.JUMP) {
                relaxExceptionControl(instruction, index, instruction.targetIndex(), result, regions, entries,
                        heights, work);
                continue;
            }
            if (instruction.isJump()) {
                int targetHeight = opcode == PbcOpcode.FOR_ITER ? height - 1 : result;
                relaxExceptionControl(instruction, index, instruction.targetIndex(), targetHeight, regions, entries,
                        heights, work);
            }
            if (index + 1 >= code.size()) {
                throw error(instruction, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                        "Reachable control flow falls off the function boundary.");
            }
            relaxExceptionControl(instruction, index, index + 1, result, regions, entries, heights, work);
        }
        for (int index = 0; index < code.size(); index++) {
            if (heights[index] < 0) {
                throw error(code.get(index), CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                        "Exception-aware relocation left an unreachable instruction.");
            }
        }
        for (int entry : entries) {
            if (entry < 0) {
                throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                        CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                        "Exception region entry is unreachable."));
            }
        }
        if (maximum > limits.maxStack()) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.COMPILATION_LIMIT, "Computed operand stack exceeds the configured limit."));
        }
        return maximum;
    }

    private void relaxExceptionControl(Instruction source, int sourceIndex, int target, int height,
            List<RelocatedException> regions, int[] entries, int[] heights,
            ArrayDeque<Integer> work) throws CompilationException {
        int selected = -1;
        for (int region = 0; region < regions.size(); region++) {
            RelocatedException metadata = regions.get(region);
            if (metadata.opcode() == PbcOpcode.SETUP_FINALLY && metadata.protectedEnd() == target
                    && metadata.protectedStart() <= sourceIndex && sourceIndex < metadata.protectedEnd()) {
                if (selected < 0 || metadata.protectedStart() > regions.get(selected).protectedStart()
                        || metadata.protectedStart() == regions.get(selected).protectedStart()
                        && metadata.protectedEnd() < regions.get(selected).protectedEnd()) {
                    selected = region;
                }
            }
        }
        if (selected >= 0) {
            int entry = entries[selected];
            if (entry < 0 || entry != height) {
                throw error(source, CompilationDiagnosticCodes.STACK_MERGE,
                        "Protected region normal exit does not preserve its entry stack height.");
            }
            relax(source, regions.get(selected).handler(), entry, heights, work);
            return;
        }
        relax(source, target, height, heights, work);
    }

    private int requiredLabel(Label label, ExceptionRegion region) throws CompilationException {
        Integer index = labels.get(label);
        if (index == null) {
            throw error(region.setup, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                    "Exception region label is undefined.");
        }
        return index;
    }

    private int optionalLabel(Label label, int count, ExceptionRegion region) throws CompilationException {
        Integer index = labels.get(label);
        if (index == null && label != null) {
            throw error(region.setup, CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED,
                    "Exception region label is undefined.");
        }
        return index == null ? count : index;
    }

    private int remapBoundary(int[] remap, int oldIndex, int keptSize) {
        if (oldIndex < 0) {
            return -1;
        }
        if (oldIndex < remap.length && remap[oldIndex] >= 0) {
            return remap[oldIndex];
        }
        for (int index = oldIndex + 1; index < remap.length; index++) {
            if (remap[index] >= 0) {
                return remap[index];
            }
        }
        return keptSize;
    }

    private void markReachable(int index, boolean[] reachable, ArrayDeque<Integer> work) {
        if (index >= 0 && index < reachable.length && !reachable[index]) {
            reachable[index] = true;
            work.add(index);
        }
    }

    private int analyzeStack(List<Instruction> code) throws CompilationException {
        int[] heights = new int[code.size()];
        Arrays.fill(heights, -1);
        ArrayDeque<Integer> work = new ArrayDeque<>();
        heights[0] = entryStackHeight;
        work.add(0);
        int maximum = entryStackHeight;
        while (!work.isEmpty()) {
            int index = work.removeFirst();
            Instruction instruction = code.get(index);
            int height = heights[index];
            maximum = Math.max(maximum, height);
            int result = stackResult(instruction, height);
            if (result < 0) {
                if (instruction.opcode() == PbcOpcode.RETURN && height > 1
                        || instruction.opcode() == PbcOpcode.HALT && height != 0) {
                    throw error(instruction, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                            "Terminal instruction has an invalid operand-stack height.");
                }
                throw error(instruction, CompilationDiagnosticCodes.STACK_UNDERFLOW,
                        "Operand stack underflow or invalid operand count.");
            }
            maximum = Math.max(maximum, result);
            if (instruction.opcode() == PbcOpcode.RETURN || instruction.opcode() == PbcOpcode.HALT
                    || instruction.opcode() == PbcOpcode.RAISE) {
                continue;
            }
            if (instruction.isJump()) {
                int targetHeight = instruction.opcode() == PbcOpcode.FOR_ITER ? height - 1 : result;
                maximum = Math.max(maximum, targetHeight);
                relax(instruction, instruction.targetIndex(), targetHeight, heights, work);
            }
            if (instruction.opcode() != PbcOpcode.JUMP) {
                if (index + 1 >= code.size()) {
                    throw error(instruction, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                            "Reachable control flow falls off the function boundary.");
                }
                maximum = Math.max(maximum, result);
                relax(instruction, index + 1, result, heights, work);
            }
        }
        if (maximum > limits.maxStack()) {
            throw new CompilationException(new CompilationDiagnostic(currentLocation(),
                    CompilationDiagnosticCodes.COMPILATION_LIMIT, "Computed operand stack exceeds the configured limit."));
        }
        return maximum;
    }

    private void relax(Instruction source, int target, int height, int[] heights,
            ArrayDeque<Integer> work) throws CompilationException {
        if (target < 0 || target >= heights.length) {
            throw error(source, CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                    "Control-flow target is outside the function.");
        }
        if (height < 0) {
            throw error(source, CompilationDiagnosticCodes.STACK_UNDERFLOW,
                    "Operand stack underflow on a control-flow edge.");
        }
        if (heights[target] < 0) {
            heights[target] = height;
            work.add(target);
        } else if (heights[target] != height) {
            throw error(source, CompilationDiagnosticCodes.STACK_MERGE,
                    "Inconsistent operand-stack height at a control-flow merge.");
        }
    }

    private int stackResult(Instruction instruction, int height) {
        long operand = instruction.operand();
        return switch (instruction.opcode()) {
            case LOAD_CONST, LOAD_NONE, LOAD_LOCAL, LOAD_CELL, LOAD_FREE, LOAD_GLOBAL, LOAD_BUILTIN,
                    IMPORT_MODULE, LOAD_CLASS, LOAD_SUPER -> increment(height, 1);
            case POP, STORE_LOCAL, STORE_CELL, STORE_GLOBAL, YIELD_VALUE, STORE_CLASS_MEMBER -> decrement(height, 1);
            case BUILD_CLASS -> decrement(height, 1);
            case MAKE_FUNCTION -> {
                int defaults = defaultCounts.getOrDefault(instruction, 0);
                yield height >= defaults ? height - defaults + 1 : -1;
            }
            case MAKE_METHOD -> {
                int defaults = defaultCounts.getOrDefault(instruction, 0);
                yield height >= defaults ? height - defaults + 1 : -1;
            }
            case STORE_OBJECT_ATTR -> height >= 2 ? height - 2 : -1;
            case LOAD_OBJECT_ATTR -> height;
            case DUP -> height >= 1 ? increment(height, 1) : -1;
            case ROT -> height >= 2 && operand >= 2 && operand <= height ? height : -1;
            case ADD, SUB, MUL, DIV, FLOOR_DIV, MOD, POW, COMPARE_EQ, COMPARE_NE, COMPARE_LT, COMPARE_LE,
                    COMPARE_GT, COMPARE_GE, IS, IS_NOT, GET_ITEM, REMOVE_ITEM ->
                    height >= 2 ? decrement(height, 1) : -1;
            case GET_SLICE ->
                    height >= 4 ? (int) (height - 3) : -1;
            case UNPACK_SEQUENCE -> {
                int starPosition = (int) (operand >>> 16) & 0xFFFF;
                if (starPosition == UnpackPattern.NESTED_OPERAND_MARKER) {
                    int count = unpackLeafCounts.getOrDefault(instruction, -1);
                    yield height >= 1 && count >= 1 && height - 1 <= Integer.MAX_VALUE - count
                            ? height - 1 + count : -1;
                }
                int count = (int) (operand & 0xFFFF);
                yield height >= 1 && count >= 1 && count <= 0xFFFF
                        && (starPosition == 0xFFFF || starPosition < count) ? height - 1 + count : -1;
            }
            case NEGATE, NOT, GET_ITER, ITER_NEXT, AWAIT -> height >= 1 ? height : -1;
            case JUMP_IF_FALSE, JUMP_IF_TRUE -> height >= 1 ? decrement(height, 1) : -1;
            case BUILD_LIST -> height >= operand ? (int) (height - operand + 1) : -1;
            case BUILD_DICT -> height >= operand * 2 ? (int) (height - operand * 2 + 1) : -1;
            case SET_ITEM -> height >= 3 ? height - 3 : -1;
            case APPEND_LIST -> height >= 2 ? height - 2 : -1;
            case BUILD_SLICE -> height >= 3 ? height - 2 : -1;
            case FOR_ITER -> height >= 1 ? increment(height, 1) : -1;
            case CALL -> height >= operand + 1 ? (int) (height - operand) : -1;
            case CALL_V2 -> {
                int slots = callSlots.getOrDefault(instruction, 0);
                yield height >= slots + 1 ? height - slots : -1;
            }
            case RETURN -> height == 1 ? 0 : -1;
            case RAISE -> height >= 1 ? decrement(height, 1) : -1;
            case HALT -> height == 0 ? 0 : -1;
            case JUMP, SETUP_EXCEPT, SETUP_FINALLY, END_FINALLY, YIELD, LOAD_ATTR -> height;
        };
    }

    private int increment(int height, int amount) {
        long result = (long) height + amount;
        return result <= Integer.MAX_VALUE ? (int) result : -1;
    }

    private int decrement(int height, int amount) {
        return height >= amount ? height - amount : -1;
    }

    private SourceLocation currentLocation() {
        return instructions.isEmpty() ? new SourceLocation(0, 1, 1)
                : instructions.get(instructions.size() - 1).location();
    }

    private CompilationException error(Instruction instruction, String code, String message) {
        return new CompilationException(new CompilationDiagnostic(instruction.location(), code, message));
    }

    record RelocatedFunction(List<Instruction> instructions, int maxStack,
                             List<RelocatedException> exceptions) {
        public RelocatedFunction {
            instructions = List.copyOf(instructions);
            exceptions = List.copyOf(exceptions);
        }

        RelocatedFunction(List<Instruction> instructions, int maxStack) {
            this(instructions, maxStack, List.of());
        }
    }

    record RelocatedException(Instruction setup, int protectedStart, int protectedEnd, int handler, int cleanup,
                              String exceptionName, PbcOpcode opcode) {
    }

    private record OldExceptionRegion(ExceptionRegion region, int start, int end, int handler, int cleanup) {
    }

    static final class ExceptionRegion {
        private final PbcOpcode opcode;
        private final Label start;
        private final Label end;
        private final Label handler;
        private final Label cleanup;
        private final String exceptionName;
        private final SourceLocation location;
        private Instruction setup;

        private ExceptionRegion(PbcOpcode opcode, Label start, Label end, Label handler, Label cleanup,
                                String exceptionName, SourceLocation location) {
            this.opcode = opcode;
            this.start = start;
            this.end = end;
            this.handler = handler;
            this.cleanup = cleanup;
            this.exceptionName = exceptionName;
            this.location = location;
        }
    }

    static final class Label {
        private final int id;

        private Label(int id) {
            this.id = id;
        }

        @Override
        public String toString() {
            return "L" + id;
        }
    }

    static final class Instruction {
        private final PbcOpcode opcode;
        private long operand;
        private final Label target;
        private final SourceLocation location;
        private int targetIndex;
        private ExceptionRegion exceptionRegion;
        private final boolean synthetic;

        private Instruction(PbcOpcode opcode, long operand, Label target, SourceLocation location, int targetIndex) {
            this(opcode, operand, target, location, targetIndex, false);
        }

        private Instruction(PbcOpcode opcode, long operand, Label target, SourceLocation location,
                            int targetIndex, boolean synthetic) {
            this.opcode = opcode;
            this.operand = operand;
            this.target = target;
            this.location = location;
            this.targetIndex = targetIndex;
            this.synthetic = synthetic;
        }

        boolean synthetic() {
            return synthetic;
        }

        PbcOpcode opcode() {
            return opcode;
        }

        long operand() {
            return operand;
        }

        void operand(long operand) {
            this.operand = operand;
        }

        ExceptionRegion exceptionRegion() {
            return exceptionRegion;
        }

        Label target() {
            return target;
        }

        SourceLocation location() {
            return location;
        }

        boolean isJump() {
            return target != null;
        }

        int targetIndex() {
            return targetIndex;
        }
    }
}
