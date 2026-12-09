package io.jocompiler.backend.classfile;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Emits JVM instructions for one method body against a shared constant
 * pool, tracking the operand stack to produce StackMapTable frames.
 *
 * <p>The emitter simulates the operand stack and local-variable state per
 * instruction (both kinds of frames required by the verifier). Branch
 * targets record the frame at the label; {@link #stackMapTable()} then
 * serialises the frames. Instructions are records until
 * {@link #assemble()}; a two-pass assembly resolves 16-bit deltas.</p>
 */
public final class BytecodeEmitter {

    /** A jump target bound to an instruction index. */
    public static final class Label {
        int position = -1;
        boolean resolved;
        /** Exception-handler label: its frame (exception on stack) wins
         *  over a statement label sharing the same pc. */
        boolean handler;

        void bind(int position) {
            if (resolved) {
                throw new IllegalStateException("label already bound");
            }
            this.position = position;
            this.resolved = true;
        }
    }

    /** Verification types of the JVM StackMapTable format. */
    public enum VerificationType {
        TOP, INTEGER, FLOAT, LONG, DOUBLE, NULL, UNINITIALIZED_THIS, OBJECT
    }

    private record Instruction(int opcode, int[] operands, Label label, String comment) {
    }

    // Opcodes emitted by the M2 generator.
    public static final int LDC = 0x12;
    public static final int LDC2_W = 0x14;
    public static final int NEW = 0xbb;
    public static final int GETSTATIC = 0xb2;
    public static final int GETFIELD = 0xb4;
    public static final int PUTFIELD = 0xb5;
    public static final int INVOKEVIRTUAL = 0xb6;
    public static final int INVOKESPECIAL = 0xb7;
    public static final int RETURN = 0xb1;
    public static final int ALOAD_0 = 0x2a;
    public static final int DUP = 0x59;
    public static final int POP = 0x57;
    public static final int BIPUSH = 0x10;
    public static final int SIPUSH = 0x11;
    public static final int ILOAD = 0x15;
    public static final int LLOAD = 0x16;
    public static final int FLOAD = 0x17;
    public static final int DLOAD = 0x18;
    public static final int ALOAD = 0x19;
    public static final int ISTORE = 0x36;
    public static final int LSTORE = 0x37;
    public static final int FSTORE = 0x38;
    public static final int DSTORE = 0x39;
    public static final int ASTORE = 0x3a;
    public static final int IINC = 0x84;
    public static final int LOOKUPSWITCH = 0xab;
    public static final int TABLESWITCH = 0xaa;
    public static final int GOTO = 0xa7;
    public static final int IRETURN = 0xac;
    public static final int LRETURN = 0xad;
    public static final int FRETURN = 0xae;
    public static final int DRETURN = 0xaf;
    public static final int ARETURN = 0xb0;
    // arrays and exceptions
    public static final int ARRAYLENGTH = 0xbe;
    public static final int NEWARRAY = 0xbc;
    public static final int IALOAD = 0x2e;
    public static final int LALOAD = 0x2f;
    public static final int FALOAD = 0x30;
    public static final int DALOAD = 0x31;
    public static final int AALOAD = 0x32;
    public static final int BALOAD = 0x33;
    public static final int CALOAD = 0x34;
    public static final int SALOAD = 0x35;
    public static final int IASTORE = 0x4f;
    public static final int LASTORE = 0x50;
    public static final int FASTORE = 0x51;
    public static final int DASTORE = 0x52;
    public static final int AASTORE = 0x53;
    public static final int BASTORE = 0x54;
    public static final int CASTORE = 0x55;
    public static final int SASTORE = 0x56;
    public static final int ATHROW = 0xbf;

    private final ConstantPoolBuilder pool;
    private final List<Instruction> instructions = new ArrayList<>();
    private final List<int[]> lineRecords = new ArrayList<>(); // [instructionIndex, line]

    // ---- simulated frames ----
    private final List<VerificationType> localTypes = new ArrayList<>();
    private final List<String> localTypeNames = new ArrayList<>();
    private final List<VerificationType> stackTypes = new ArrayList<>();
    private final List<String> stackTypeNames = new ArrayList<>();
    private int maxStack = 0;
    private int maxLocals = 0;
    private final Map<Label, Frame> frames = new java.util.LinkedHashMap<>();
    private final List<Label> frameOrder = new ArrayList<>();
    /** Stack state at the target of each pending goto (linear model aid). */
    private final Map<Label, Frame> gotoArrivals = new java.util.HashMap<>();
    /** Frames as seen by conditional-branch targets (post-consumption). */
    private final Map<Label, Frame> branchArrivals = new java.util.HashMap<>();

    /** Snapshot of locals and stack at a program point. */
    public record Frame(List<VerificationType> locals, List<String> localNames,
                        List<VerificationType> stack, List<String> stackNames) {
    }

    public BytecodeEmitter(ConstantPoolBuilder pool) {
        this.pool = pool;
    }

    // ------------------------------------------------------------------
    // Frame simulation

    private void push(VerificationType type, String typeName) {
        if (type == VerificationType.LONG || type == VerificationType.DOUBLE) {
            stackTypes.add(VerificationType.TOP);
            stackTypeNames.add(null);
        }
        stackTypes.add(type);
        stackTypeNames.add(typeName);
        maxStack = Math.max(maxStack, stackTypes.size());
    }

    private void pop() {
        if (stackTypes.isEmpty()) {
            throw new IllegalStateException("operand stack underflow");
        }
        VerificationType top = stackTypes.remove(stackTypes.size() - 1);
        stackTypeNames.remove(stackTypeNames.size() - 1);
        // long/double occupy two stack slots ([.., TOP, LONG] pushed by
        // push()): popping one must drop its second word too
        if (top == VerificationType.LONG || top == VerificationType.DOUBLE) {
            if (!stackTypes.isEmpty()
                    && stackTypes.get(stackTypes.size() - 1) == VerificationType.TOP) {
                stackTypes.remove(stackTypes.size() - 1);
                stackTypeNames.remove(stackTypeNames.size() - 1);
            }
        } else if (top == VerificationType.TOP && !stackTypes.isEmpty()
                && (stackTypes.get(stackTypes.size() - 1) == VerificationType.LONG
                    || stackTypes.get(stackTypes.size() - 1) == VerificationType.DOUBLE)) {
            // popping a bare TOP sitting on a long/double head: the two-word
            // value's head is below — remove the whole value
            stackTypes.remove(stackTypes.size() - 1);
            stackTypeNames.remove(stackTypeNames.size() - 1);
        }
    }

    private void setLocal(int slot, VerificationType type, String typeName) {
        while (localTypes.size() <= slot) {
            localTypes.add(VerificationType.TOP);
            localTypeNames.add(null);
        }
        localTypes.set(slot, type);
        localTypeNames.set(slot, typeName);
        boolean two = type == VerificationType.LONG || type == VerificationType.DOUBLE;
        if (two) {
            while (localTypes.size() <= slot + 1) {
                localTypes.add(VerificationType.TOP);
                localTypeNames.add(null);
            }
            localTypes.set(slot + 1, VerificationType.TOP);
            localTypeNames.set(slot + 1, null);
        }
        int end = slot + (two ? 2 : 1);
        if (end > maxLocals) {
            maxLocals = end;
        }
    }

    private VerificationType verificationTypeOf(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return VerificationType.OBJECT;
        }
        return switch (descriptor) {
            case "I", "B", "S", "C", "Z" -> VerificationType.INTEGER;
            case "J" -> VerificationType.LONG;
            case "F" -> VerificationType.FLOAT;
            case "D" -> VerificationType.DOUBLE;
            default -> VerificationType.OBJECT; // classes and arrays
        };
    }

    /** Declares a local slot with its descriptor for frame computation. */
    public void declareLocal(int slot, String descriptor) {
        setLocal(slot, verificationTypeOf(descriptor), descriptor);
    }

    /** Pushes {@code count} untyped reference values in the simulation. */
    public void pushRaw(int count) {
        for (int i = 0; i < count; i++) {
            push(VerificationType.OBJECT, null);
        }
    }

    /** Reserves slots (e.g. parameters) with their descriptors, in order. */
    public void reserveLocals(List<String> descriptors, boolean hasThis) {
        reserveLocals(descriptors, hasThis, "Ljava/lang/Object;");
    }

    /**
     * Reserves slots with an explicit receiver descriptor: generated code
     * (records, enums) knows its own class and frames need the true type.
     */
    public void reserveLocals(List<String> descriptors, boolean hasThis,
                              String receiverDescriptor) {
        int slot = 0;
        if (hasThis) {
            setLocal(slot, VerificationType.OBJECT, receiverDescriptor);
            slot = 1;
        }
        for (String d : descriptors) {
            setLocal(slot, verificationTypeOf(d), d);
            slot += d.equals("J") || d.equals("D") ? 2 : 1;
        }
    }

    // ------------------------------------------------------------------
    // Emission API

    public Label newLabel() {
        return new Label();
    }

    /**
     * Binds an exception handler: the JVM enters with the exception on the
     * stack and the locals of the try-range entry point, so the handler
     * frame adopts those locals (plus the exception on the stack).
     *
     * @param tryLocals local state at the try body start (frame reference)
     */
    public void bindExceptionHandler(Label label, String exceptionDescriptor,
                                      Frame tryLocals) {
        stackTypes.clear();
        stackTypeNames.clear();
        push(verificationTypeOf(exceptionDescriptor), exceptionDescriptor);
        // adopt the try-range locals: any point in the range must merge into
        // the handler frame cleanly
        localTypes.clear();
        localTypeNames.clear();
        if (tryLocals != null) {
            localTypes.addAll(tryLocals.locals());
            localTypeNames.addAll(tryLocals.localNames());
        }
        label.handler = true;
        if (Boolean.getBoolean("jo.debug.frames")) {
            System.err.println("bindHandler @" + instructions.size() + " " + exceptionDescriptor);
        }
        bind(label);
    }

    /** Current frame snapshot (locals + stack), for try-entry capture. */
    public Frame currentFrame() {
        return new Frame(List.copyOf(localTypes), nullsToEmpty(localTypeNames),
                List.copyOf(stackTypes), nullsToEmpty(stackTypeNames));
    }

    /** Adopts the locals of a snapshot (used to resume the normal path). */
    public void adoptLocals(Frame frame) {
        if (frame == null) {
            return;
        }
        localTypes.clear();
        localTypeNames.clear();
        localTypes.addAll(frame.locals());
        localTypeNames.addAll(frame.localNames());
    }

    /**
     * Marks a local slot dead (TOP): a dead temporary's stale type must not
     * leak into later frames when the slot is reused (e.g. an exception
     * variable over a switch-expression temp).
     */
    public void invalidateLocal(int slot) {
        while (localTypes.size() <= slot) {
            localTypes.add(VerificationType.TOP);
            localTypeNames.add(null);
        }
        localTypes.set(slot, VerificationType.TOP);
        localTypeNames.set(slot, null);
    }

    /** Highest local slot index seen so far in this method. */
    public int highestDeclaredSlot() {
        return localTypes.size() - 1;
    }

    /** Allocates a fresh local slot for a temporary (multi-dim arrays). */
    public int freshTempSlot() {
        maxLocals = maxLocals + 1;
        return maxLocals;
    }

    /** Drops any simulated operand-stack residue (statement boundaries). */
    public void clearSimulationStack() {
        stackTypes.clear();
        stackTypeNames.clear();
    }

    /** Current instruction count (for debugging traces). */
    public int instructionCount() {
        return instructions.size();
    }

    public void bind(Label label) {
        label.bind(instructions.size());
        Frame arrival = gotoArrivals.get(label);
        Frame branchArrival = branchArrivals.get(label);
        if (arrival == null) {
            arrival = branchArrival;
        } else if (branchArrival != null
                && !stackShapesEqual(arrival, branchArrival)) {
            // diverging goto/branch arrivals at one label: statement-level
            // labels run with an empty operand stack at runtime; residual
            // mid-expression values on either side are simulation noise
            arrival = branchArrival.stack().isEmpty() ? branchArrival
                    : (arrival.stack().isEmpty() ? arrival : emptyStackFrame(arrival));
        }
        if (arrival != null) {
            if (Boolean.getBoolean("jo.debug.frames")) {
                System.err.println("bind@" + instructions.size() + " arrival stack="
                        + arrival.stack() + " goto?=" + (gotoArrivals.get(label) != null)
                        + " branch?=" + (branchArrivals.get(label) != null));
            }
            frames.put(label, arrival);
            // realign the linear simulation to the arrival state
            stackTypes.clear();
            stackTypeNames.clear();
            stackTypes.addAll(arrival.stack());
            stackTypeNames.addAll(arrival.stackNames());
        } else {
            if (Boolean.getBoolean("jo.debug.frames")) {
                System.err.println("bind@" + instructions.size() + " snapshot stack="
                        + stackTypes);
            }
            frames.put(label, snapshotFrame());
        }
        frameOrder.add(label);
    }

    /** Binds a statement-level label: its runtime stack is always empty. */
    public void bindStatement(Label label) {
        if (Boolean.getBoolean("jo.debug.frames")) {
            System.err.println("bindStatement @" + instructions.size());
        }
        // residue from preceding expression evaluation is simulation noise:
        // the JVM only reaches a statement with an empty operand stack
        stackTypes.clear();
        stackTypeNames.clear();
        bind(label);
    }

    /** Same frame with an empty operand stack (statement-level labels). */
    private Frame emptyStackFrame(Frame frame) {
        return new Frame(frame.locals(), frame.localNames(),
                List.of(), List.of());
    }

    private Frame snapshotFrame() {
        return new Frame(List.copyOf(localTypes), nullsToEmpty(localTypeNames),
                List.copyOf(stackTypes), nullsToEmpty(stackTypeNames));
    }

    /** Replaces null names with empty strings (List.copyOf rejects nulls). */
    private static List<String> nullsToEmpty(List<String> names) {
        java.util.List<String> safe = new java.util.ArrayList<>(names.size());
        for (String name : names) {
            safe.add(name == null ? "" : name);
        }
        return safe;
    }

    /** Emits an opcode without operands; the caller must apply stack effects itself. */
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

    /** Emits {@code ldc} for a string constant. */
    public void emitLdcString(String value) {
        int poolIndex = pool.stringInfo(value);
        addLdcInstruction(poolIndex, "ldc string");
        push(VerificationType.OBJECT, "Ljava/lang/String;");
    }

    /** ldc with an index above 255 needs the wide ldc_w form. */
    private void addLdcInstruction(int poolIndex, String comment) {
        if (poolIndex > 0xFF) {
            instructions.add(new Instruction(0x13, new int[]{poolIndex}, null,
                    comment + " (wide)"));
        } else {
            instructions.add(new Instruction(LDC, new int[]{poolIndex}, null, comment));
        }
    }

    /** Emits {@code ldc} for an int constant too large for sipush. */
    public void emitLdcInt(int value) {
        int poolIndex = pool.integerInfo(value);
        addLdcInstruction(poolIndex, "ldc int");
        push(VerificationType.INTEGER, "I");
    }

    /** Emits {@code ldc2_w} for a long constant. */
    public void emitLdc2Long(long value) {
        int poolIndex = pool.longInfo(value);
        instructions.add(new Instruction(LDC2_W, new int[]{poolIndex}, null, "ldc2_w long"));
        push(VerificationType.LONG, "J");
    }

    /** Emits {@code ldc2_w} for a double constant. */
    public void emitLdc2Double(double value) {
        int poolIndex = pool.doubleInfo(value);
        instructions.add(new Instruction(LDC2_W, new int[]{poolIndex}, null, "ldc2_w double"));
        push(VerificationType.DOUBLE, "D");
    }

    /** Emits a float constant via ldc (pool CONSTANT_Float). */
    public void emitLdcFloat(float value) {
        int poolIndex = pool.floatInfo(value);
        instructions.add(new Instruction(LDC, new int[]{poolIndex}, null, "ldc float"));
        push(VerificationType.FLOAT, "F");
    }

    /** Emits the smallest encoding of an int constant. */
    public void emitIntConstant(int value) {
        if (value >= -1 && value <= 5) {
            instructions.add(new Instruction(0x03 + value, new int[0], null, "iconst " + value));
            push(VerificationType.INTEGER, "I");
        } else if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            instructions.add(new Instruction(BIPUSH, new int[]{value}, null, "bipush " + value));
            push(VerificationType.INTEGER, "I");
        } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            instructions.add(new Instruction(SIPUSH, new int[]{value}, null, "sipush " + value));
            push(VerificationType.INTEGER, "I");
        } else {
            emitLdcInt(value);
        }
    }

    /** Emits a long constant via lconst_n or ldc2_w. */
    /** Emits {@code aconst_null}. */
    public void emitAconstNull() {
        instructions.add(new Instruction(0x01, new int[0], null, "aconst_null"));
        push(VerificationType.NULL, "Ljava/lang/Object;");
    }

    /** Emits {@code lconst_0/1} or {@code ldc2_w}. */
    public void emitFloatConstant(float value) {
        if (value == 0f) {
            emit(0x0b, "fconst_0");
            push(VerificationType.FLOAT, "F");
            return;
        }
        if (value == 1f) {
            emit(0x0c, "fconst_1");
            push(VerificationType.FLOAT, "F");
            return;
        }
        if (value == 2f) {
            emit(0x0d, "fconst_2");
            push(VerificationType.FLOAT, "F");
            return;
        }
        int poolIndex = pool.floatInfo(value);
        // ldc: u1 index fits the classic form; assembler widens when needed
        instructions.add(new Instruction(LDC, new int[]{poolIndex}, null,
                "ldc " + value));
        push(VerificationType.FLOAT, "F");
    }

    public void emitLongConstant(long value) {
        if (value == 0) {
            instructions.add(new Instruction(0x09, new int[0], null, "lconst_0"));
            push(VerificationType.LONG, "J");
        } else if (value == 1) {
            instructions.add(new Instruction(0x0a, new int[0], null, "lconst_1"));
            push(VerificationType.LONG, "J");
        } else {
            emitLdc2Long(value);
        }
    }

    /** Emits a double constant via dconst_n or ldc2_w. */
    public void emitDoubleConstant(double value) {
        if (value == 0) {
            instructions.add(new Instruction(0x0e, new int[0], null, "dconst_0"));
            push(VerificationType.DOUBLE, "D");
        } else if (value == 1) {
            instructions.add(new Instruction(0x0f, new int[0], null, "dconst_1"));
            push(VerificationType.DOUBLE, "D");
        } else {
            emitLdc2Double(value);
        }
    }

    /** Emits a load of a local of the given descriptor. */
    public void emitLoadLocal(int slot, String descriptor) {
        char kind = descriptor.charAt(0);
        int opcode = switch (kind) {
            case 'I', 'Z', 'B', 'S', 'C' -> ILOAD;
            case 'J' -> LLOAD;
            case 'F' -> FLOAD;
            case 'D' -> DLOAD;
            default -> ALOAD;
        };
        instructions.add(new Instruction(opcode, new int[]{slot}, null,
                "load " + slot + " " + descriptor));
        push(verificationTypeOf(descriptor), descriptor);
    }

    /** Emits a store to a local and updates the frame. */
    public void emitStoreLocal(int slot, String descriptor) {
        char kind = descriptor.charAt(0);
        int opcode = switch (kind) {
            case 'I', 'Z', 'B', 'S', 'C' -> ISTORE;
            case 'J' -> LSTORE;
            case 'F' -> FSTORE;
            case 'D' -> DSTORE;
            default -> ASTORE;
        };
        pop();
        instructions.add(new Instruction(opcode, new int[]{slot}, null,
                "store " + slot + " " + descriptor));
        setLocal(slot, verificationTypeOf(descriptor), descriptor);
    }

    /**
     * Stores a reference local whose declared type is wider than the stored
     * value: the verifier types the slot from the stored VALUE (e.g. String
     * into an Object local), so the simulation adopts the value type.
     */
    public void emitStoreTypedValue(int slot, String declaredDescriptor,
                                     String actualValueDescriptor) {
        pop();
        instructions.add(new Instruction(ASTORE, new int[]{slot}, null,
                "store " + slot + " " + declaredDescriptor));
        setLocal(slot, verificationTypeOf(actualValueDescriptor), actualValueDescriptor);
    }

    /** Emits {@code iinc slot, delta} (slot must hold an int). */
    public void emitIinc(int slot, int delta) {
        instructions.add(new Instruction(IINC, new int[]{slot, delta}, null,
                "iinc " + slot + " " + delta));
    }

    /** Emits {@code getstatic}. */
    public void emitGetStatic(String owner, String name, String descriptor) {
        int poolIndex = pool.fieldRef(owner, name, descriptor);
        instructions.add(new Instruction(GETSTATIC, new int[]{poolIndex}, null,
                "getstatic " + owner + "." + name));
        push(verificationTypeOf(descriptor), descriptor);
    }

    /** Emits {@code putstatic}: pops the value. */
    public void emitPutStatic(String owner, String name, String descriptor) {
        pop();
        int poolIndex = pool.fieldRef(owner, name, descriptor);
        instructions.add(new Instruction(0xb3, new int[]{poolIndex}, null,
                "putstatic " + owner + "." + name));
    }

    /** Emits {@code ldc <class>}: pushes the Class object. */
    public void emitLdcClass(String internalName) {
        int poolIndex = pool.classInfo(internalName);
        addLdcInstruction(poolIndex, "ldc class " + internalName);
        push(VerificationType.OBJECT, "Ljava/lang/Class;");
    }

    /** Emits {@code getfield}: pops the receiver, pushes the value. */
    public void emitGetField(String owner, String name, String descriptor) {
        pop();
        int poolIndex = pool.fieldRef(owner, name, descriptor);
        instructions.add(new Instruction(GETFIELD, new int[]{poolIndex}, null,
                "getfield " + owner + "." + name));
        push(verificationTypeOf(descriptor), descriptor);
    }

    /** Emits {@code putfield}: pops value and receiver. */
    public void emitPutField(String owner, String name, String descriptor) {
        pop();
        pop();
        int poolIndex = pool.fieldRef(owner, name, descriptor);
        instructions.add(new Instruction(PUTFIELD, new int[]{poolIndex}, null,
                "putfield " + owner + "." + name));
    }

    /** Emits {@code invokevirtual} and simulates its stack effect. */
    public void emitInvokeVirtual(String owner, String name, String descriptor) {
        int poolIndex = pool.methodRef(owner, name, descriptor);
        instructions.add(new Instruction(INVOKEVIRTUAL, new int[]{poolIndex}, null,
                "invokevirtual " + owner + "." + name));
        simulateInvoke(descriptor);
    }

    /** Emits {@code invokestatic} and simulates its stack effect. */
    public void emitInvokeStatic(String owner, String name, String descriptor) {
        int poolIndex = pool.methodRef(owner, name, descriptor);
        instructions.add(new Instruction(0xb8, new int[]{poolIndex}, null,
                "invokestatic " + owner + "." + name));
        simulateInvokeNoReceiver(descriptor);
    }

    /** Emits {@code invokespecial} and simulates its stack effect. */
    public void emitInvokeSpecial(String owner, String name, String descriptor) {
        int poolIndex = pool.methodRef(owner, name, descriptor);
        instructions.add(new Instruction(INVOKESPECIAL, new int[]{poolIndex}, null,
                "invokespecial " + owner + "." + name));
        simulateInvoke(descriptor);
    }

    /** Emits {@code new StringBuilder; dup; invokespecial <init>}. */
    public void emitNewStringBuilder() {
        emitNew("java/lang/StringBuilder");
        emit(DUP, "dup");
        // dup: duplicate the reference
        if (stackTypes.isEmpty()) {
            throw new IllegalStateException("dup on empty stack");
        }
        stackTypes.add(stackTypes.get(stackTypes.size() - 1));
        stackTypeNames.add(stackTypeNames.get(stackTypeNames.size() - 1));
        maxStack = Math.max(maxStack, stackTypes.size());
        emitInvokeSpecial("java/lang/StringBuilder", "<init>", "()V");
    }

    /** Emits a bare {@code dup} (duplicates the reference on top). */
    public void emitDup() {
        emit(DUP, "dup");
        if (stackTypes.isEmpty()) {
            throw new IllegalStateException("dup on empty stack");
        }
        stackTypes.add(stackTypes.get(stackTypes.size() - 1));
        stackTypeNames.add(stackTypeNames.get(stackTypeNames.size() - 1));
        maxStack = Math.max(maxStack, stackTypes.size());
    }

    /** Emits {@code new owner}. */
    public void emitNew(String owner) {
        int poolIndex = pool.classInfo(owner);
        instructions.add(new Instruction(NEW, new int[]{poolIndex}, null, "new " + owner));
        push(VerificationType.OBJECT, "L" + owner + ";");
    }

    /**
     * Emits a conditional branch, popping the values it consumes.
     *
     * @param consumed 2 for if_icmp*, 1 for if*
     */
    public void emitBranch(int opcode, Label target, int consumed, String comment) {
        for (int i = 0; i < consumed; i++) {
            pop();
        }
        instructions.add(new Instruction(opcode, new int[0], target, comment));
        // the branch target sees the frame after consumption: remember it
        // so bind() uses this state even after intervening gotos cleared
        // the linear simulation
        Frame arrival = snapshotFrame();
        Frame existing = branchArrivals.get(target);
        if (existing == null) {
            branchArrivals.put(target, arrival);
        } else if (!stackShapesEqual(existing, arrival)
                || !existing.stack().equals(arrival.stack())) {
            // same shapes but different concrete types (e.g. int vs ref):
            // take the more general interpretation later via bind merge
            branchArrivals.put(target, arrival);
        }
    }

    /** Emits {@code goto label}; stashes the transported stack state. */
    public void emitGoto(Label target, String comment) {
        instructions.add(new Instruction(GOTO, new int[0], target, comment));
        Frame existing = gotoArrivals.get(target);
        Frame current = snapshotFrame();
        if (existing == null) {
            gotoArrivals.put(target, current);
        } else if (!stackShapesEqual(existing, current)) {
            // differing goto arrivals: the EMPTY stack is the only state a
            // well-formed generator transports to a label used as a
            // control-flow join; residual values mean an earlier goto
            // captured mid-expression state — prefer the clean state
            gotoArrivals.put(target, current.stack().isEmpty() ? current : existing);
        }
        // The goto ends the current linear path: the code after it starts a
        // new fall-through path with an empty stack.
        stackTypes.clear();
        stackTypeNames.clear();
    }

    private boolean stackShapesEqual(Frame a, Frame b) {
        if (a.stack().size() != b.stack().size()) {
            return false;
        }
        for (int i = 0; i < a.stack().size(); i++) {
            if (a.stack().get(i) != b.stack().get(i)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Emits {@code pop} (or {@code pop2} for a long/double result) and pops
     * the discarded value from the simulation.
     */
    public void emitPop() {
        boolean twoWord = !stackTypes.isEmpty()
                && (stackTypes.get(stackTypes.size() - 1) == VerificationType.LONG
                    || stackTypes.get(stackTypes.size() - 1) == VerificationType.DOUBLE);
        pop();
        instructions.add(new Instruction(twoWord ? 0x58 : POP, new int[0], null,
                twoWord ? "pop2" : "pop"));
    }

    /** Emits an arithmetic opcode with its stack effect. */
    public void emitArithmetic(int intOpcode, int longOpcode, int floatOpcode, int doubleOpcode,
                               String resultDescriptor) {
        char kind = resultDescriptor.charAt(0);
        int opcode = switch (kind) {
            case 'J' -> longOpcode;
            case 'F' -> floatOpcode;
            case 'D' -> doubleOpcode;
            default -> intOpcode;
        };
        pop();
        pop();
        instructions.add(new Instruction(opcode, new int[0], null,
                "arith 0x" + Integer.toHexString(opcode)));
        push(verificationTypeOf(resultDescriptor), resultDescriptor);
    }

    /** Emits a conversion opcode with its stack effect. */
    public void emitConversion(int opcode, String to) {
        pop();
        instructions.add(new Instruction(opcode, new int[0], null,
                "conv 0x" + Integer.toHexString(opcode)));
        push(verificationTypeOf(to), to);
    }

    /** Emits a no-operand comparison (lcmp/fcmpl/fcmpg/dcmpl/dcmpg). */
    public void emitCompare(int opcode, String operandDescriptor) {
        pop();
        pop();
        instructions.add(new Instruction(opcode, new int[0], null, "cmp"));
        push(VerificationType.INTEGER, "I");
    }

    /** Emits a unary negation opcode (pop 1, push 1) for the descriptor. */
    public void emitNegation(int opcode, String resultDescriptor) {
        pop();
        instructions.add(new Instruction(opcode, new int[0], null,
                "neg 0x" + Integer.toHexString(opcode)));
        push(verificationTypeOf(resultDescriptor), resultDescriptor);
    }

    /** Emits {@code newarray <atype>} for a primitive element type. */
    public void emitNewArray(String elementDescriptor) {
        pop(); // count
        int atype = switch (elementDescriptor) {
            case "Z" -> 4;
            case "C" -> 5;
            case "F" -> 6;
            case "D" -> 7;
            case "B" -> 8;
            case "S" -> 9;
            case "I" -> 10;
            case "J" -> 11; // newarray has no long atype: 11 = T_LONG
            default -> -1;
        };
        if (atype == -1) {
            throw new IllegalStateException("newarray of " + elementDescriptor);
        }
        instructions.add(new Instruction(NEWARRAY, new int[]{atype}, null, "newarray"));
        push(VerificationType.OBJECT, "[" + elementDescriptor);
    }

    /** Emits {@code anewarray <class>}. */
    public void emitANewArray(String elementInternalName) {
        pop(); // count
        int poolIndex = pool.classInfo(elementInternalName);
        instructions.add(new Instruction(0xbd, new int[]{poolIndex}, null,
                "anewarray " + elementInternalName));
        push(VerificationType.OBJECT, "[L" + elementInternalName + ";");
    }

    /** Emits {@code instanceof <class>}: pops the reference, pushes boolean. */
    public void emitInstanceof(String internalName) {
        pop();
        instructions.add(new Instruction(0xc1, new int[]{pool.classInfo(internalName)}, null,
                "instanceof " + internalName));
        push(VerificationType.INTEGER, "I");
    }

    /** Emits {@code checkcast <class>}: reference stays, retyped in simulation. */
    public void emitCheckCast(String internalName) {
        // pop and push the same reference: the type narrows
        pop();
        instructions.add(new Instruction(0xc0, new int[]{pool.classInfo(internalName)}, null,
                "checkcast " + internalName));
        if (internalName.startsWith("[")) {
            // array class: the verification name is the descriptor itself
            push(VerificationType.OBJECT, internalName);
        } else {
            push(VerificationType.OBJECT, "L" + internalName + ";");
        }
    }

    /**
     * Emits {@code invokeinterface}: pops receiver and arguments, pushes
     * the return; the trailing count byte is the receiver-plus-args count.
     */
    public void emitInvokeInterface(String owner, String name, String descriptor) {
        int count = parameterDescriptorsOf(descriptor).size() + 1;
        int poolIndex = pool.interfaceMethodRef(owner, name, descriptor);
        instructions.add(new Instruction(0xb9,
                new int[]{poolIndex, count}, null,
                "invokeinterface " + owner + "." + name + " " + descriptor));
        // receiver + args popped, then the return pushed (simulateInvoke)
        simulateInvoke(descriptor);
    }

    /** Emits {@code arraylength}: pops the array, pushes the int. */
    public void emitArrayLength() {
        pop();
        instructions.add(new Instruction(ARRAYLENGTH, new int[0], null, "arraylength"));
        push(VerificationType.INTEGER, "I");
    }

    /** Emits the load opcode for the element descriptor. */
    public void emitArrayLoad(String elementDescriptor) {
        pop(); // index
        pop(); // array
        int opcode = switch (elementDescriptor.charAt(0)) {
            case 'I' -> IALOAD;
            case 'J' -> LALOAD;
            case 'F' -> FALOAD;
            case 'D' -> DALOAD;
            case 'B' -> BALOAD;
            case 'C' -> CALOAD;
            case 'S' -> SALOAD;
            case 'Z' -> BALOAD; // booleans load as bytes
            default -> AALOAD;
        };
        instructions.add(new Instruction(opcode, new int[0], null, "arrayload"));
        push(verificationTypeOf(elementDescriptor), elementDescriptor);
    }

    /** Emits the store opcode for the element descriptor. */
    public void emitArrayStore(String elementDescriptor) {
        pop(); // value
        pop(); // index
        pop(); // array
        int opcode = switch (elementDescriptor.charAt(0)) {
            case 'I' -> IASTORE;
            case 'J' -> LASTORE;
            case 'F' -> FASTORE;
            case 'D' -> DASTORE;
            case 'B' -> BASTORE;
            case 'C' -> CASTORE;
            case 'S' -> SASTORE;
            case 'Z' -> BASTORE; // booleans store as bytes
            default -> AASTORE;
        };
        instructions.add(new Instruction(opcode, new int[0], null, "arraystore"));
    }

    /** Emits {@code athrow}: pops the exception reference and throws. */
    public void emitAthrow() {
        pop();
        instructions.add(new Instruction(ATHROW, new int[0], null, "athrow"));
    }

    /** Exception table entry. */
    public record ExceptionEntry(int startPc, int endPc, int handlerPc, String catchType) {
    }

    private final List<ExceptionEntry> exceptionEntries = new ArrayList<>();

    /** Records an exception entry with final pcs (call after assembly). */
    public void addExceptionEntry(int startPc, int endPc, int handlerPc, String catchType) {
        exceptionEntries.add(new ExceptionEntry(startPc, endPc, handlerPc, catchType));
    }

    /** Exception table as attribute body, or null when empty. */
    public byte[] exceptionTable() {
        if (exceptionEntries.isEmpty()) {
            return null;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        writeU2(out, exceptionEntries.size());
        for (ExceptionEntry e : exceptionEntries) {
            writeU2(out, e.startPc());
            writeU2(out, e.endPc());
            writeU2(out, e.handlerPc());
            if (e.catchType() == null) {
                writeU2(out, 0);
            } else {
                writeU2(out, pool.classInfo(e.catchType()));
            }
        }
        return out.toByteArray();
    }

    /** Emits the right return opcode for the descriptor. */
    /** Dead-code return: opcode only, no operand-stack simulation. */
    public void emitDeadReturn(String descriptor) {
        int opcode = descriptor.equals("V") ? RETURN
                : switch (descriptor.charAt(0)) {
            case 'I', 'Z', 'B', 'S', 'C' -> IRETURN;
            case 'J' -> LRETURN;
            case 'F' -> FRETURN;
            case 'D' -> DRETURN;
            default -> ARETURN;
        };
        instructions.add(new Instruction(opcode, new int[0], null,
                "dead return (" + descriptor + ")"));
    }

    public void emitReturn(String descriptor) {
        if (descriptor.equals("V")) {
            instructions.add(new Instruction(RETURN, new int[0], null, "return"));
            return;
        }
        pop();
        int opcode = switch (descriptor.charAt(0)) {
            case 'I', 'Z', 'B', 'S', 'C' -> IRETURN;
            case 'J' -> LRETURN;
            case 'F' -> FRETURN;
            case 'D' -> DRETURN;
            default -> ARETURN;
        };
        instructions.add(new Instruction(opcode, new int[0], null, "return value"));
    }

    // ------------------------------------------------------------------
    // Switch

    /** One switch entry: match value and target label. */
    public record SwitchEntry(int value, Label target) {
    }

    /**
     * Emits a lookupswitch or tableswitch (chosen by case density). The
     * selector must already be on the stack; it is popped by the switch.
     */
    public void emitSwitch(List<SwitchEntry> entries, Label defaultTarget, String comment) {
        pop(); // selector
        boolean useTable = shouldUseTableSwitch(entries);
        int opcode = useTable ? TABLESWITCH : LOOKUPSWITCH;
        instructions.add(new Instruction(opcode, new int[0], null, comment));
        switchPayloads.add(new SwitchPayload(useTable, entries, defaultTarget,
                instructions.size() - 1));
    }

    private boolean shouldUseTableSwitch(List<SwitchEntry> entries) {
        if (entries.size() < 2) {
            return false;
        }
        int min = entries.get(0).value();
        int max = min;
        for (SwitchEntry e : entries) {
            min = Math.min(min, e.value());
            max = Math.max(max, e.value());
        }
        long span = (long) max - min + 1;
        return span <= entries.size() * 2L + 2 && span <= 65536;
    }

    private record SwitchPayload(boolean table, List<SwitchEntry> entries, Label defaultTarget,
                                  int instructionIndex) {
    }

    private final List<SwitchPayload> switchPayloads = new ArrayList<>();

    // ------------------------------------------------------------------
    // Bookkeeping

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
    // Invoke simulation

    /** Parses a method descriptor into its parameter descriptors. */
    private static java.util.List<String> parameterDescriptorsOf(String descriptor) {
        String params = descriptor.substring(1, descriptor.indexOf(')'));
        java.util.List<String> list = new ArrayList<>(4);
        int i = 0;
        while (i < params.length()) {
            char c = params.charAt(i);
            if (c == 'L') {
                int semi = params.indexOf(';', i);
                list.add(params.substring(i, semi + 1));
                i = semi + 1;
            } else if (c == '[') {
                int j = i;
                while (j < params.length() && params.charAt(j) == '[') {
                    j++;
                }
                if (j < params.length() && params.charAt(j) == 'L') {
                    int semi = params.indexOf(';', j);
                    list.add(params.substring(i, semi + 1));
                    i = semi + 1;
                } else {
                    list.add(params.substring(i, j + 1));
                    i = j + 1;
                }
            } else {
                list.add(params.substring(i, i + 1));
                i++;
            }
        }
        return list;
    }

    /** Pops each parameter (two-slot values handled inside pop). */
    private void popParameters(String descriptor) {
        for (String ignored : parameterDescriptorsOf(descriptor)) {
            pop();
        }
    }

    /** Like {@link #simulateInvoke} without popping a receiver (static calls). */
    private void simulateInvokeNoReceiver(String descriptor) {
        popParameters(descriptor);
        String ret = descriptor.substring(descriptor.indexOf(')') + 1);
        if (!ret.equals("V")) {
            push(verificationTypeOf(ret), ret);
        }
    }

    private void simulateInvoke(String descriptor) {
        popParameters(descriptor);
        pop(); // receiver
        String ret = descriptor.substring(descriptor.indexOf(')') + 1);
        if (!ret.equals("V")) {
            push(verificationTypeOf(ret), ret);
        }
    }


    /** Serialises the instruction stream with resolved branch offsets. */
    public byte[] assemble() {
        int[] offsets = instructionOffsets();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < instructions.size(); i++) {
            Instruction instruction = instructions.get(i);
            int currentOffset = offsets[i];
            if (isSwitch(instruction.opcode())) {
                SwitchPayload payload = payloadOf(i);
                writeSwitch(out, payload, currentOffset, offsets);
            } else {
                encode(out, instruction, currentOffset, offsets);
            }
        }
        return out.toByteArray();
    }

    private SwitchPayload payloadOf(int instructionIndex) {
        for (SwitchPayload p : switchPayloads) {
            if (p.instructionIndex() == instructionIndex) {
                return p;
            }
        }
        throw new IllegalStateException("switch payload missing");
    }

    private boolean isSwitch(int opcode) {
        return opcode == TABLESWITCH || opcode == LOOKUPSWITCH;
    }

    private void writeSwitch(ByteArrayOutputStream out, SwitchPayload payload,
                             int currentOffset, int[] offsets) {
        out.write(payload.table() ? TABLESWITCH : LOOKUPSWITCH);
        // pad to 4-byte alignment relative to the method start
        int instructionLength = 1; // opcode
        while ((currentOffset + instructionLength) % 4 != 0) {
            out.write(0);
            instructionLength++;
        }
        int defaultIndex = payload.defaultTarget().position;
        writeU4(out, offsets[defaultIndex] - currentOffset);
        List<SwitchEntry> entries = new ArrayList<>(payload.entries());
        entries.sort((a, b) -> Integer.compare(a.value(), b.value()));
        if (payload.table()) {
            int min = entries.get(0).value();
            int max = entries.get(entries.size() - 1).value();
            writeU4(out, min);
            writeU4(out, max);
            // every value in [min, max]: default for gaps
            java.util.Map<Integer, Label> byValue = new java.util.HashMap<>();
            for (SwitchEntry e : entries) {
                byValue.put(e.value(), e.target());
            }
            for (int v = min; v <= max; v++) {
                Label target = byValue.getOrDefault(v, payload.defaultTarget());
                writeU4(out, offsets[target.position] - currentOffset);
            }
        } else {
            writeU4(out, entries.size());
            for (SwitchEntry e : entries) {
                writeU4(out, e.value());
                writeU4(out, offsets[e.target().position] - currentOffset);
            }
        }
    }

    private void encode(ByteArrayOutputStream out, Instruction instruction,
                        int currentOffset, int[] offsets) {
        out.write(instruction.opcode());
        int[] operands = instruction.operands();
        Label label = instruction.label();
        switch (instruction.opcode()) {
            case LDC, NEWARRAY -> writeU1(out, operands[0]);
            case 0x13 -> writeU2(out, operands[0]); // ldc_w: u2 index
            case LDC2_W, GETSTATIC, GETFIELD, PUTFIELD, INVOKEVIRTUAL, INVOKESPECIAL, NEW, 0xbd, 0xb8, 0xc0, 0xb3, 0xc1 -> writeU2(out, operands[0]);
            case 0xb9 -> { // invokeinterface: u2 index, u1 count, u1 zero
                writeU2(out, operands[0]);
                writeU2(out, (operands[1] << 8) | 0);
            }
            case ILOAD, LLOAD, FLOAD, DLOAD, ALOAD, ISTORE, LSTORE, FSTORE, DSTORE, ASTORE ->
                writeU1(out, operands[0]);
            case BIPUSH -> writeU1(out, operands[0]);
            case SIPUSH -> writeU2(out, operands[0]);
            case IINC -> {
                writeU1(out, operands[0]);
                writeU1(out, operands[1]);
            }
            default -> {
                if (label != null) {
                    if (!label.resolved) {
                        writeU2(out, 0);
                    } else {
                        writeU2(out, offsets[label.position] - currentOffset);
                    }
                } else if (operands.length == 1) {
                    writeU1(out, operands[0]);
                } else if (operands.length == 0) {
                    // no operands
                } else {
                    throw new IllegalStateException("cannot encode opcode 0x"
                            + Integer.toHexString(instruction.opcode()));
                }
            }
        }
    }

    /** Byte offset of each instruction, with switch payloads sized. */
    private int[] instructionOffsets() {
        // Switch payload sizes depend on offsets only through 4-byte padding;
        // three rounds converge in every practical case.
        int[] offsets = new int[instructions.size() + 1];
        for (int round = 0; round < 3; round++) {
            int pc = 0;
            for (int i = 0; i < instructions.size(); i++) {
                offsets[i] = pc;
                pc += sizeOfAt(i, pc);
            }
            offsets[instructions.size()] = pc;
        }
        return offsets;
    }

    private int sizeOfAt(int index, int pc) {
        Instruction instruction = instructions.get(index);
        int opcode = instruction.opcode();
        if (opcode == TABLESWITCH || opcode == LOOKUPSWITCH) {
            SwitchPayload payload = payloadOf(index);
            return 1 + padding(pc + 1) + switchPayloadSize(payload);
        }
        return switch (opcode) {
            case LDC, ILOAD, LLOAD, FLOAD, DLOAD, ALOAD, ISTORE, LSTORE, FSTORE, DSTORE,
                    ASTORE, BIPUSH, NEWARRAY -> 2;
            case LDC2_W, GETSTATIC, GETFIELD, PUTFIELD, INVOKEVIRTUAL, INVOKESPECIAL, NEW,
                    SIPUSH, 0xbd, 0xb8, 0xc0, 0xb3, 0xc1 -> 3;
            case 0x13 -> 3; // ldc_w
            case 0xb9 -> 5; // invokeinterface: indexbyte1, indexbyte2, count, 0
            case IINC -> 3;
            default -> instruction.label() != null || instruction.operands().length == 1 ? 3 : 1;
        };
    }

    private int padding(int pc) {
        return (4 - (pc % 4)) % 4;
    }

    private int switchPayloadSize(SwitchPayload payload) {
        int base = 4; // default offset
        if (payload.table()) {
            return base + 8 + 4 * payloadTableSpan(payload.entries());
        }
        return base + 4 + 8 * payload.entries().size();
    }

    private int payloadTableSpan(List<SwitchEntry> entries) {
        int min = entries.get(0).value();
        int max = min;
        for (SwitchEntry e : entries) {
            min = Math.min(min, e.value());
            max = Math.max(max, e.value());
        }
        return max - min + 1;
    }

    // ------------------------------------------------------------------
    // Line numbers

    /** Line-number pairs [pc, line, ...]; call after {@link #assemble()}. */
    public int[] lineNumberPairs() {
        int[] offsets = instructionOffsets();
        int[] pairs = new int[lineRecords.size() * 2];
        for (int i = 0; i < lineRecords.size(); i++) {
            int instructionIndex = lineRecords.get(i)[0];
            pairs[i * 2] = instructionIndex < offsets.length ? offsets[instructionIndex] : 0;
            pairs[i * 2 + 1] = lineRecords.get(i)[1];
        }
        return pairs;
    }

    // ------------------------------------------------------------------
    // StackMapTable

    /**
     * Serialises the StackMapTable attribute body (full_frame entries),
     * or null when no frames were recorded (no branches).
     *
     * <p>Frames are sorted by offset and deduplicated: several labels can
     * bind at the same instruction (fall-through joins), and the verifier
     * requires strictly increasing offsets.</p>
     */
    public byte[] stackMapTable() {
        if (frameOrder.isEmpty()) {
            return null;
        }
        // collect (offset, frame) then sort; on equal offsets keep the first
        record Entry(int offset, Frame frame) {
        }
        List<Entry> entries = new ArrayList<>(frameOrder.size());
        for (Label label : frameOrder) {
            Frame frame = frames.get(label);
            int offset = labelOffset(label);
            if (offset < 0 || offset > 65535) {
                throw new IllegalStateException("frame offset out of range: " + offset);
            }
            entries.add(new Entry(offset, frame));
        }
        entries.sort((a, b) -> Integer.compare(a.offset(), b.offset()));
        // deduplicate per offset (fall-through joins): when several labels
        // bind at the same pc, prefer the frame with an EMPTY stack —
        // statement-level joins run empty at runtime; mid-expression
        // residuals are simulation noise
        // handler pcs: the exception-on-stack frame must survive even
        // when a statement label binds at the same pc
        java.util.Set<Integer> handlerPcs = new java.util.HashSet<>();
        for (Label label : frameOrder) {
            if (label.handler) {
                handlerPcs.add(labelOffset(label));
            }
        }
        java.util.Map<Integer, Entry> byOffset = new java.util.LinkedHashMap<>();
        for (Entry e : entries) {
            Entry existing = byOffset.get(e.offset());
            boolean handlerPc = handlerPcs.contains(e.offset());
            if (handlerPc) {
                // keep the frame carrying the exception on the stack
                if (existing == null || existing.frame().stack().isEmpty()) {
                    byOffset.put(e.offset(), e);
                }
                continue;
            }
            if (existing == null
                    || (existing.frame().stack().size() > 0 && e.frame().stack().isEmpty())) {
                byOffset.put(e.offset(), e);
            }
        }
        List<Entry> unique = new ArrayList<>(byOffset.values());
        if (unique.size() > 65535) {
            throw new IllegalStateException("too many frames");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(32);
        writeU2(out, unique.size());
        int previousOffset = 0;
        for (int index = 0; index < unique.size(); index++) {
            Entry e = unique.get(index);
            int delta = e.offset() - previousOffset;
            if (index > 0) {
                delta--;
            }
            if (delta < 0) {
                throw new IllegalStateException("negative frame delta at offset " + e.offset());
            }
            writeFrame(out, delta, e.frame());
            previousOffset = e.offset();
        }
        return out.toByteArray();
    }

    private int labelOffset(Label label) {
        int[] offsets = instructionOffsets();
        return offsets[label.position];
    }

    /** Byte offset of a bound label (public for exception-table wiring). */
    public int pcOf(Label label) {
        if (!label.resolved) {
            throw new IllegalStateException("label not bound");
        }
        return labelOffset(label);
    }

    private void writeFrame(ByteArrayOutputStream out, int delta, Frame frame) {
        // full_frame (255): always verifier-valid
        writeU1(out, 255);
        writeU2(out, delta);
        writeVerificationTypes(out, frame.locals(), frame.localNames());
        writeVerificationTypes(out, frame.stack(), frame.stackNames());
    }

    private void writeVerificationTypes(ByteArrayOutputStream out, List<VerificationType> types,
                                         List<String> names) {
        // long/double occupy two LOCAL slots but the verification array
        // carries them as ONE entry: their second TOP word (appended by
        // setLocal/push for slot accounting) is filtered out here; the
        // same applies to STACK entries (Item_Top of a two-word value)
        List<VerificationType> effective = new java.util.ArrayList<>();
        List<String> effectiveNames = new java.util.ArrayList<>();
        for (int i = 0; i < types.size(); i++) {
            VerificationType t = types.get(i);
            if (t == VerificationType.TOP && i > 0
                    && (types.get(i - 1) == VerificationType.LONG
                        || types.get(i - 1) == VerificationType.DOUBLE)) {
                continue; // second word of a two-slot value: implicit
            }
            effective.add(t);
            effectiveNames.add(i < names.size() ? names.get(i) : null);
        }
        writeU2(out, effective.size());
        for (int i = 0; i < effective.size(); i++) {
            VerificationType type = effective.get(i);
            String name = effectiveNames.get(i);
            switch (type) {
                case TOP -> writeU1(out, 0);
                case INTEGER -> writeU1(out, 1);
                case FLOAT -> writeU1(out, 2);
                case DOUBLE -> writeU1(out, 3);
                case LONG -> writeU1(out, 4);
                case NULL -> writeU1(out, 5);
                case UNINITIALIZED_THIS -> writeU1(out, 6);
                case OBJECT -> {
                    writeU1(out, 7);
                    String internal;
                    if (name == null || name.isEmpty()) {
                        internal = "java/lang/Object";
                    } else if (name.startsWith("L") && name.endsWith(";") && name.length() > 2) {
                        internal = name.substring(1, name.length() - 1);
                    } else if (name.startsWith("[")) {
                        // array types are classes whose internal name is the descriptor
                        internal = name;
                    } else if (name.length() == 1) {
                        // primitive fallback (should not happen for OBJECT)
                        internal = "java/lang/Object";
                    } else {
                        internal = name;
                    }
                    writeU2(out, pool.classInfo(internal));
                }
            }
        }
    }

    private static void writeU1(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
    }

    private static void writeU2(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeU4(ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }
}
