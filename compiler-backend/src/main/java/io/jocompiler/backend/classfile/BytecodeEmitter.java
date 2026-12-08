package io.jocompiler.backend.classfile;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits JVM instructions for one method body against a shared constant
 * pool, resolving label targets and tracking max_stack / max_locals.
 *
 * <p>Instructions are stored as records until {@link #assemble()}. Pool
 * indices are inserted at emission time (the pool is therefore complete
 * before assembly). Branch targets are {@link Label} objects bound to an
 * instruction index; a two-pass assembly resolves the 16-bit deltas.</p>
 */
public final class BytecodeEmitter {

    /** A jump target bound to an instruction index. */
    public static final class Label {
        int position = -1;
        boolean resolved;

        void bind(int position) {
            if (resolved) {
                throw new IllegalStateException("label already bound");
            }
            this.position = position;
            this.resolved = true;
        }
    }

    private record Instruction(int opcode, int[] operands, Label label, String comment) {
    }

    // Opcodes used by the M1 generator.
    public static final int LDC = 0x12;
    public static final int LDC2_W = 0x14;
    public static final int NEW = 0xbb;
    public static final int GETSTATIC = 0xb2;
    public static final int INVOKEVIRTUAL = 0xb6;
    public static final int INVOKESPECIAL = 0xb7;
    public static final int RETURN = 0xb1;

    private final ConstantPoolBuilder pool;
    private final List<Instruction> instructions = new ArrayList<>();
    private final List<int[]> lineRecords = new ArrayList<>(); // [instructionIndex, line]
    private int maxStack = 1;
    private int maxLocals = 1;
    private int stackDepth; // tracked by the generator when it knows the shape

    public BytecodeEmitter(ConstantPoolBuilder pool) {
        this.pool = pool;
    }

    // ------------------------------------------------------------------
    // Emission API

    public Label newLabel() {
        return new Label();
    }

    public void bind(Label label) {
        label.bind(instructions.size());
    }

    /** Emits an opcode without operands. */
    public void emit(int opcode, String comment) {
        instructions.add(new Instruction(opcode, new int[0], null, comment));
    }

    /** Emits an opcode with one u1 operand. */
    public void emitU1(int opcode, int operand, String comment) {
        instructions.add(new Instruction(opcode, new int[]{operand}, null, comment));
    }

    /** Emits an opcode with one u2 pool operand. */
    public void emitU2(int opcode, int poolIndex, String comment) {
        instructions.add(new Instruction(opcode, new int[]{poolIndex}, null, comment));
    }

    /** Emits a jump; the label must be bound before {@link #assemble()}. */
    public void emitJump(int opcode, Label target, String comment) {
        instructions.add(new Instruction(opcode, new int[0], target, comment));
    }

    /** Emits {@code ldc} for a string constant, interning in the pool. */
    public void emitLdcString(String value) {
        int poolIndex = pool.stringInfo(value);
        instructions.add(new Instruction(LDC, new int[]{poolIndex}, null, "ldc \"" + value + "\""));
    }

    /** Emits {@code getstatic}. */
    public void emitGetStatic(String owner, String name, String descriptor) {
        int poolIndex = pool.fieldRef(owner, name, descriptor);
        instructions.add(new Instruction(GETSTATIC, new int[]{poolIndex}, null,
                "getstatic " + owner + "." + name));
    }

    /** Emits {@code invokevirtual}. */
    public void emitInvokeVirtual(String owner, String name, String descriptor) {
        int poolIndex = pool.methodRef(owner, name, descriptor);
        instructions.add(new Instruction(INVOKEVIRTUAL, new int[]{poolIndex}, null,
                "invokevirtual " + owner + "." + name));
    }

    /** Emits {@code invokespecial}. */
    public void emitInvokeSpecial(String owner, String name, String descriptor) {
        int poolIndex = pool.methodRef(owner, name, descriptor);
        instructions.add(new Instruction(INVOKESPECIAL, new int[]{poolIndex}, null,
                "invokespecial " + owner + "." + name));
    }

    /** Emits {@code new java/lang/StringBuilder; dup; invokespecial <init>}. */
    public void emitNewStringBuilder() {
        emitNew("java/lang/StringBuilder");
        emit(0x59, "dup");
        emitInvokeSpecial("java/lang/StringBuilder", "<init>", "()V");
    }

    /** Emits {@code new owner}. */
    public void emitNew(String owner) {
        int poolIndex = pool.classInfo(owner);
        instructions.add(new Instruction(NEW, new int[]{poolIndex}, null, "new " + owner));
    }

    // ------------------------------------------------------------------
    // Stack/locals bookkeeping

    /** Records a peak stack requirement seen by the generator. */
    public void raiseStack(int depth) {
        if (depth > maxStack) {
            maxStack = depth;
        }
    }

    public void setMaxLocals(int maxLocals) {
        if (maxLocals > this.maxLocals) {
            this.maxLocals = maxLocals;
        }
    }

    public int maxStack() {
        return maxStack;
    }

    public int maxLocals() {
        return maxLocals;
    }

    /** Line number entry for the instruction about to be emitted. */
    public void markLine(int line) {
        lineRecords.add(new int[]{instructions.size(), line});
    }

    // ------------------------------------------------------------------
    // Assembly

    /** Serialises the instruction stream with resolved branch offsets. */
    public byte[] assemble() {
        int[] offsets = new int[instructions.size() + 1];
        java.io.ByteArrayOutputStream probe = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < instructions.size(); i++) {
            offsets[i] = probe.size();
            encode(probe, instructions.get(i), 0, offsets);
        }
        offsets[instructions.size()] = probe.size();

        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < instructions.size(); i++) {
            encode(out, instructions.get(i), offsets[i], offsets);
        }
        return out.toByteArray();
    }

    /**
     * Line-number pairs as flat [pc, line, ...] using instruction byte
     * offsets; call after {@link #assemble()} used the same layout.
     */
    public int[] lineNumberPairs() {
        int[] offsets = instructionOffsets();
        int[] pairs = new int[lineRecords.size() * 2];
        for (int i = 0; i < lineRecords.size(); i++) {
            int instructionIndex = lineRecords.get(i)[0];
            pairs[i * 2] = offsets[instructionIndex];
            pairs[i * 2 + 1] = lineRecords.get(i)[1];
        }
        return pairs;
    }

    private int[] instructionOffsets() {
        int[] offsets = new int[instructions.size() + 1];
        java.io.ByteArrayOutputStream probe = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < instructions.size(); i++) {
            offsets[i] = probe.size();
            encode(probe, instructions.get(i), 0, offsets);
        }
        offsets[instructions.size()] = probe.size();
        return offsets;
    }

    private void encode(java.io.ByteArrayOutputStream out, Instruction instruction,
                        int currentOffset, int[] offsets) {
        out.write(instruction.opcode());
        int[] operands = instruction.operands();
        Label label = instruction.label();
        switch (instruction.opcode()) {
            case LDC -> writeU1(out, operands[0]);
            case LDC2_W, GETSTATIC, INVOKEVIRTUAL, INVOKESPECIAL, NEW -> writeU2(out, operands[0]);
            case RETURN, 0x2a, 0x59 -> {
                // opcodes without operands: return, aload_0, dup
            }
            default -> {
                if (label != null) {
                    if (!label.resolved) {
                        writeU2(out, 0);
                    } else {
                        int delta = offsets[label.position] - currentOffset;
                        writeU2(out, delta);
                    }
                } else if (operands.length == 1) {
                    writeU1(out, operands[0]);
                } else {
                    throw new IllegalStateException("cannot encode opcode 0x"
                            + Integer.toHexString(instruction.opcode()));
                }
            }
        }
    }

    private static void writeU1(java.io.ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
    }

    private static void writeU2(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }
}
