package io.jocompiler.backend.jvm;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.backend.classfile.BytecodeEmitter;
import io.jocompiler.backend.classfile.BytecodeEmitter.Frame;
import io.jocompiler.backend.classfile.ClassFileWriter;
import io.jocompiler.backend.classfile.ConstantPoolBuilder;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.ast.ClassDeclaration;
import io.jocompiler.frontend.ast.Modifier;
import io.jocompiler.frontend.ast.expr.AssignmentExpression;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression;
import io.jocompiler.frontend.ast.expr.ConditionalExpression;
import io.jocompiler.frontend.ast.expr.DoubleLiteral;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.expr.FloatLiteral;
import io.jocompiler.frontend.ast.expr.IdentifierExpression;
import io.jocompiler.frontend.ast.expr.IntLiteral;
import io.jocompiler.frontend.ast.expr.LongLiteral;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.StringLiteral;
import io.jocompiler.frontend.ast.expr.UnaryExpression;
import io.jocompiler.frontend.ast.stmt.BlockStatement;
import io.jocompiler.frontend.ast.stmt.BreakStatement;
import io.jocompiler.frontend.ast.stmt.ContinueStatement;
import io.jocompiler.frontend.ast.stmt.ExpressionStatement;
import io.jocompiler.frontend.ast.stmt.ForStatement;
import io.jocompiler.frontend.ast.stmt.IfStatement;
import io.jocompiler.frontend.ast.stmt.LocalVariableStatement;
import io.jocompiler.frontend.ast.stmt.ReturnStatement;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.stmt.SwitchStatement;
import io.jocompiler.frontend.ast.stmt.WhileStatement;
import io.jocompiler.semantic.Attribution;
import io.jocompiler.semantic.TypeDescriptor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Stack;

/**
 * JVM bytecode generator for the M2 language subset.
 *
 * <p>Lowers the attributed AST directly to instructions (no separate IR,
 * per the v1 specification). Locals use the slots computed by the semantic
 * analyzer (stored in the attribution side-table). Control flow uses the
 * emitter's labels; the emitter derives StackMapTable frames from its
 * simulation. Break/continue are resolved with a loop-context stack.</p>
 */
public final class JvmBytecodeGenerator {

    private final Attribution attribution;
    private final DiagnosticReporter diagnostics;
    private final int targetVersion;
    private final ConstantPoolBuilder pool = new ConstantPoolBuilder();

    /** Loop context for break/continue: labels of the loop end and body start. */
    private record LoopContext(BytecodeEmitter.Label breakTarget,
                                BytecodeEmitter.Label continueTarget, String label) {
    }

    private final Stack<LoopContext> loops = new Stack<>();
    /** Temporary attribution overrides (partial-dim array creation). */
    private final java.util.Map<io.jocompiler.frontend.ast.Expression,
            io.jocompiler.semantic.TypeDescriptor> attributionOverride = new java.util.HashMap<>();

    /** True while emitting an interface default method body. */
    private boolean generatingInterfaceMethod;

    /** Unit under generation. */
    private CompilationUnit currentUnit;
    /** Declared type under generation. */
    private io.jocompiler.frontend.ast.ClassDeclaration currentDeclaringType;
    /** Label of the loop currently being lowered (labeled statements). */
    private String labeledLoopName;

    /** Pushes a loop context consuming the pending label (outermost only). */
    private void pushLoop(BytecodeEmitter.Label breakTarget,
                           BytecodeEmitter.Label continueTarget) {
        loops.push(new LoopContext(breakTarget, continueTarget, labeledLoopName));
        labeledLoopName = null;
    }

    public JvmBytecodeGenerator(Attribution attribution, DiagnosticReporter diagnostics,
                                int targetVersion) {
        this.attribution = attribution;
        this.diagnostics = diagnostics;
        this.targetVersion = targetVersion;
    }

    // ------------------------------------------------------------------
    // Entry point

    /**
     * Generates the class file bytes for one compilation unit.
     *
     * @param sourceFileName file name for the SourceFile attribute
     */
    private String internalClassName; // class under generation
    private String superInternalName = "java/lang/Object";

    public byte[] generate(CompilationUnit unit, String sourceFileName) {
        return generate(unit, unit.type(), sourceFileName);
    }

    /**
     * Generates ONE declared type of the unit (M6: files may declare
     * several top-level types; the engine calls this per type).
     */
    public byte[] generate(CompilationUnit unit, ClassDeclaration declaringType,
                           String sourceFileName) {
        this.currentUnit = unit;
        this.currentDeclaringType = declaringType;
        internalClassName = internalNameOf(unit, declaringType);
        superInternalName = declaringType.superName() == null ? "java/lang/Object"
                : resolveSuperOf(declaringType.superName(), unit);

        // ACC_PUBLIC|ACC_SUPER|ACC_ENUM for enums so Enum.valueOf works;
        // interfaces: ACC_INTERFACE|ACC_ABSTRACT|ACC_PUBLIC
        int classFlags = declaringType.isEnum() ? 0x4021
                : declaringType.isInterface() ? 0x0601 : 0x0021;
        ClassFileWriter writer = new ClassFileWriter(targetVersion, internalClassName,
                superInternalName, classFlags, sourceFileName, pool);

        if (declaringType.isEnum()) {
            generateEnum(unit, declaringType, writer);
            return writer.toByteArray();
        }

        if (declaringType.isInterface()) {
            generateInterface(unit, declaringType, writer);
            return writer.toByteArray();
        }

        if (declaringType.isRecord()) {
            generateRecord(unit, declaringType, writer);
            return writer.toByteArray();
        }

        // implemented interfaces in the class file
        if (!declaringType.interfaceNames().isEmpty()) {
            java.util.List<String> interfaceInternals = new java.util.ArrayList<>();
            for (String simpleName : declaringType.interfaceNames()) {
                interfaceInternals.add(resolveSuperOf(simpleName, unit));
            }
            writer.setInterfaces(interfaceInternals);
        }

        // fields
        for (var field : declaringType.fields()) {
            String descriptor = sourceTypeToDescriptor(field.type().name(),
                    field.type().arrayDimensions()).descriptor();
            writer.addField(fieldAccessFlags(field), field.variables().get(0).name(), descriptor);
        }

        // constructors: default when none declared, else the declared ones
        if (declaringType.constructors().isEmpty()) {
            writer.addMethod(0x0001, "<init>", "()V",
                    defaultConstructorCode(), 1, 1, new int[0]);
        } else {
            for (var ctor : declaringType.constructors()) {
                String descriptor = constructorDescriptorOf(ctor);
                MethodResult result = generateConstructorBody(ctor, descriptor,
                        declaringType.fields());
                writer.addMethod(constructorAccessFlags(ctor), "<init>", descriptor,
                        result.code, result.maxStack, result.maxLocals, result.lineNumbers,
                        result.stackMapTable, result.exceptionTableOrNull());
            }
        }

        for (var method : declaringType.methods()) {
            if (method.body() == null) {
                continue;
            }
            String descriptor = methodDescriptorOf(method);
            MethodResult result = generateMethodBody(method, descriptor);
            writer.addMethod(methodAccessFlags(method), method.name(), descriptor,
                    result.code, result.maxStack, result.maxLocals, result.lineNumbers,
                    result.stackMapTable, result.exceptionTableOrNull());
        }

        // <clinit>: static field initializers (static int n = 42)
        boolean hasStaticInit = false;
        for (var field : declaringType.fields()) {
            if (!field.hasModifier(Modifier.STATIC)) {
                continue;
            }
            for (var v : field.variables()) {
                if (v.initializer() != null) {
                    hasStaticInit = true;
                }
            }
        }
        if (hasStaticInit) {
            BytecodeEmitter clinit = new BytecodeEmitter(pool);
            Map<String, Integer> clinitSlots = new HashMap<>();
            for (var field : declaringType.fields()) {
                if (!field.hasModifier(Modifier.STATIC)) {
                    continue;
                }
                String fieldDescriptor = sourceTypeToDescriptor(field.type().name(),
                        field.type().arrayDimensions()).descriptor();
                for (var v : field.variables()) {
                    if (v.initializer() == null) {
                        continue;
                    }
                    generateExpression(v.initializer(), clinit, clinitSlots);
                    emitConversionTo(clinit, typeOf(v.initializer()), fieldDescriptor);
                    clinit.emitPutStatic(internalClassName, v.name(), fieldDescriptor);
                }
            }
            clinit.emitReturn("V");
            writer.addMethod(0x0008, "<clinit>", "()V", clinit.assemble(),
                    clinit.maxStack(), clinit.maxLocals(), clinit.lineNumberPairs(),
                    clinit.stackMapTable(), null);
        }

        return writer.toByteArray();
    }

    /**
     * Resolves the super class internal name: the super class is a class of
     * the same compilation batch (same package) or a fully qualified name;
     * java.lang is NOT the default for super classes (Animal extends Animal,
     * not java.lang.Animal).
     */
    private String resolveSuperOf(String superName, CompilationUnit unit) {
        if (superName.contains(".")) {
            return superName.replace('.', '/');
        }
        String pkg = unit.packageName().isEmpty() ? "" : unit.packageName().replace('.', '/') + "/";
        return pkg + superName;
    }

    /**
     * Generates an enum: static final constant fields, a synthetic
     * constructor (name, ordinal) calling Enum's, <clinit> building the
     * constants and $VALUES, values() and valueOf(String).
     */
    private void generateEnum(CompilationUnit unit, ClassDeclaration declaringType,
                              ClassFileWriter writer) {
        String enumName = internalClassName;
        String selfDescriptor = "L" + enumName + ";";
        String arrayDescriptor = "[" + selfDescriptor;
        java.util.List<String> constants = declaringType.enumConstants();

        // static final fields for the constants
        for (String constant : constants) {
            writer.addField(0x0019, constant, selfDescriptor); // public static final
        }
        writer.addField(0x001A, "$VALUES", arrayDescriptor); // private static final

        // fields declared in the enum body (name, mass...)
        for (var field : declaringType.fields()) {
            for (var v : field.variables()) {
                String fd = sourceTypeToDescriptor(field.type().name(),
                        field.type().arrayDimensions()).descriptor();
                writer.addField(0x0002, v.name(), fd);
            }
        }

        // user constructor parameters (after the hidden name/ordinal)
        // parameter TYPES come from the user constructor (the enum's
        // bare (name, mass) list only carries names)
        java.util.List<io.jocompiler.frontend.ast.ConstructorDeclaration> userCtorsAll =
                declaringType.constructors();
        io.jocompiler.frontend.ast.ConstructorDeclaration userCtorForParams =
                userCtorsAll.isEmpty() ? null : userCtorsAll.get(0);
        java.util.List<io.jocompiler.frontend.ast.ParameterDeclaration> userParams =
                userCtorForParams != null ? userCtorForParams.parameters()
                        : java.util.List.of();
        java.util.List<io.jocompiler.frontend.ast.ConstructorDeclaration> userCtors =
                declaringType.constructors();
        io.jocompiler.frontend.ast.ConstructorDeclaration userCtor =
                userCtors.isEmpty() ? null : userCtors.get(0);

        StringBuilder ctorSig = new StringBuilder("(Ljava/lang/String;I");
        java.util.List<String> userParamDescriptors = new java.util.ArrayList<>();
        for (var p : userParams) {
            String pd = sourceTypeToDescriptor(p.type().name(),
                    p.type().arrayDimensions()).descriptor();
            userParamDescriptors.add(pd);
            ctorSig.append(pd);
        }
        ctorSig.append(")V");

        // <init>(String name, int ordinal, ...user params): super Enum,
        // then the user ctor body (this.name = name...) with the params
        // shifted by the two hidden ones
        BytecodeEmitter ctorEmitter = new BytecodeEmitter(pool);
        java.util.List<String> reserve = new java.util.ArrayList<>();
        reserve.add("Ljava/lang/String;");
        reserve.add("I");
        reserve.addAll(userParamDescriptors);
        ctorEmitter.reserveLocals(reserve, true, selfDescriptor);
        ctorEmitter.emitLoadLocal(0, selfDescriptor);
        ctorEmitter.emitLoadLocal(1, "Ljava/lang/String;");
        ctorEmitter.emitLoadLocal(2, "I");
        ctorEmitter.emitInvokeSpecial("java/lang/Enum", "<init>",
                "(Ljava/lang/String;I)V");
        if (userCtor != null && userCtor.body() != null) {
            // shift parameters: user param i lives at slot 3+i (after
            // this, name, ordinal)
            java.util.Map<String, Integer> slots = new java.util.HashMap<>();
            int slot = 3;
            for (var p : userParams) {
                slots.put(p.name(), slot);
                slot += userParamDescriptors.get(slot - 3).equals("J")
                        || userParamDescriptors.get(slot - 3).equals("D") ? 2 : 1;
            }
            generateBlock(userCtor.body(), ctorEmitter, slots);
        }
        ctorEmitter.emitReturn("V");
        writer.addMethod(0x0002, "<init>", ctorSig.toString(),
                ctorEmitter.assemble(), ctorEmitter.maxStack(),
                ctorEmitter.maxLocals(), new int[0]);

        // <clinit>: new Color("RED", i) for each constant; $VALUES array
        BytecodeEmitter clinit = new BytecodeEmitter(pool);
        clinit.declareLocal(0, arrayDescriptor);
        clinit.emitIntConstant(constants.size());
        clinit.emitANewArray(enumName);
        clinit.emitStoreLocal(0, arrayDescriptor);
        for (int i = 0; i < constants.size(); i++) {
            String constant = constants.get(i);
            clinit.emitNew(enumName);
            clinit.emit(0x59, "dup");
            clinit.pushRaw(1);
            clinit.emitLdcString(constant);
            clinit.emitIntConstant(i);
            // constant constructor arguments from the declaration
            if (declaringType.enumConstantArguments() != null
                    && i < declaringType.enumConstantArguments().size()) {
                for (Expression arg : declaringType.enumConstantArguments().get(i)) {
                    generateExpression(arg, clinit, new java.util.HashMap<>());
                }
            }
            clinit.emitInvokeSpecial(enumName, "<init>", ctorSig.toString());
            clinit.emitPutStatic(enumName, constant, selfDescriptor);
            clinit.emitLoadLocal(0, arrayDescriptor);
            clinit.emitIntConstant(i);
            clinit.emitGetStatic(enumName, constant, selfDescriptor);
            clinit.emitArrayStore(selfDescriptor);
        }
        // store the filled array into $VALUES, then clone it back so $VALUES
        // is never aliased (javac-style defensive copy)
        clinit.emitLoadLocal(0, arrayDescriptor);
        clinit.emitPutStatic(enumName, "$VALUES", arrayDescriptor);
        clinit.emitGetStatic(enumName, "$VALUES", arrayDescriptor);
        // clone the array through Object.clone
        clinit.emitInvokeVirtual("java/lang/Object", "clone", "()Ljava/lang/Object;");
        clinit.emitCheckCast(arrayDescriptor);
        clinit.emitPutStatic(enumName, "$VALUES", arrayDescriptor);
        clinit.emitReturn("V");
        writer.addMethod(0x0008, "<clinit>", "()V", clinit.assemble(),
                clinit.maxStack(), clinit.maxLocals(), new int[0]);

        // values(): return $VALUES.clone();
        BytecodeEmitter values = new BytecodeEmitter(pool);
        values.emitGetStatic(enumName, "$VALUES", arrayDescriptor);
        values.emitInvokeVirtual("java/lang/Object", "clone", "()Ljava/lang/Object;");
        values.emitCheckCast(arrayDescriptor);
        values.emitReturn(arrayDescriptor);
        writer.addMethod(0x0009, "values", "()" + arrayDescriptor, values.assemble(),
                values.maxStack(), values.maxLocals(), new int[0]);

        // the enum's own declared methods (label()...)
        for (var method : declaringType.methods()) {
            if (method.body() == null) {
                continue;
            }
            String descriptor = methodDescriptorOf(method);
            MethodResult result = generateMethodBody(method, descriptor,
                    selfDescriptor);
            writer.addMethod(methodAccessFlags(method), method.name(), descriptor,
                    result.code, result.maxStack, result.maxLocals,
                    result.lineNumbers, result.stackMapTable, result.exceptionTableOrNull());
        }

        // valueOf(String): Enum.valueOf(Color.class, name)
        BytecodeEmitter valueOf = new BytecodeEmitter(pool);
        valueOf.reserveLocals(java.util.List.of("Ljava/lang/String;"), false);
        valueOf.emitLdcClass(enumName);
        valueOf.emitLoadLocal(0, "Ljava/lang/String;");
        valueOf.emitInvokeStatic("java/lang/Enum", "valueOf",
                "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/Enum;");
        valueOf.emitCheckCast(enumName);
        valueOf.emitReturn(selfDescriptor);
        writer.addMethod(0x0009, "valueOf", "(Ljava/lang/String;)" + selfDescriptor,
                valueOf.assemble(), valueOf.maxStack(), valueOf.maxLocals(), new int[0]);
    }

    /**
     * An interface declaration: abstract public methods (no Code
     * attribute), super is java/lang/Object.
     */
    private void generateInterface(CompilationUnit unit, ClassDeclaration declaringType,
                                   ClassFileWriter writer) {
        for (var method : declaringType.methods()) {
            String descriptor = methodDescriptorOf(method);
            if (method.body() == null) {
                // 0x0001 public | 0x0400 abstract (class flags carry INTERFACE)
                writer.addAbstractMethod(0x0001, method.name(), descriptor);
            } else {
                // default method: concrete public code carried by the
                // interface itself; implementors inherit it
                generatingInterfaceMethod = true;
                MethodResult result = generateMethodBody(method, descriptor,
                        "L" + internalClassName + ";");
                generatingInterfaceMethod = false;
                writer.addMethod(0x0001, method.name(), descriptor,
                        result.code, result.maxStack, result.maxLocals,
                        result.lineNumbers, result.stackMapTable, null);
            }
        }
    }

    /**
     * Synthesises a record: private final fields, the canonical
     * constructor, accessors (x()), toString() with component values.
     * equals/hashCode fall back to java.lang.Object identity (documented).
     */
    private void generateRecord(CompilationUnit unit, ClassDeclaration declaringType,
                                ClassFileWriter writer) {
        String recordName = internalClassName;
        var components = declaringType.recordComponents();
        StringBuilder ctorParams = new StringBuilder("(");
        // private final fields
        for (var component : components) {
            String descriptor = sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor();
            writer.addField(0x0012, component.name(), descriptor); // private final
            ctorParams.append(descriptor);
        }
        ctorParams.append(")V");

        // canonical constructor: aload_0; invokespecial Record.<init>;
        // then one field store per parameter
        BytecodeEmitter ctor = new BytecodeEmitter(pool);
        List<String> paramDescriptors = new ArrayList<>();
        for (var component : components) {
            paramDescriptors.add(sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor());
        }
        ctor.reserveLocals(paramDescriptors, true, "L" + recordName + ";");
        ctor.emitLoadLocal(0, "L" + recordName + ";");
        ctor.emitInvokeSpecial("java/lang/Record", "<init>", "()V");
        int slot = 1;
        for (var component : components) {
            String fieldDescriptor = paramDescriptors.get(components.indexOf(component));
            ctor.emitLoadLocal(0, "L" + recordName + ";");
            ctor.emitLoadLocal(slot, fieldDescriptor);
            ctor.emitPutField(recordName, component.name(), fieldDescriptor);
            slot += isTwoSlot(fieldDescriptor) ? 2 : 1;
        }
        ctor.emitReturn("V");
        writer.addMethod(0x0001, "<init>", ctorParams.toString(), ctor.assemble(),
                ctor.maxStack(), ctor.maxLocals(), new int[0],
                ctor.stackMapTable(), null);

        // accessors: public T name() { return this.name; }
        for (var component : components) {
            String fieldDescriptor = sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor();
            BytecodeEmitter accessor = new BytecodeEmitter(pool);
            accessor.reserveLocals(List.of(), true, "L" + recordName + ";");
            accessor.emitLoadLocal(0, "L" + recordName + ";");
            accessor.emitGetField(recordName, component.name(), fieldDescriptor);
            accessor.emitReturn(fieldDescriptor);
            writer.addMethod(0x0001, component.name(), "()" + fieldDescriptor,
                    accessor.assemble(), accessor.maxStack(), accessor.maxLocals(), new int[0],
                    accessor.stackMapTable(), null);
        }

        // toString(): "Name[x=1, y=2]"
        BytecodeEmitter toString = new BytecodeEmitter(pool);
        toString.reserveLocals(List.of(), true, "L" + recordName + ";");
        toString.emitNewStringBuilder();
        toString.emitLdcString(recordName.substring(recordName.lastIndexOf('/') + 1)
                + "[");
        toString.emitInvokeVirtual("java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
        boolean first = true;
        for (var component : components) {
            String fieldDescriptor = sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor();
            if (!first) {
                toString.emitLdcString(", ");
                toString.emitInvokeVirtual("java/lang/StringBuilder", "append",
                        "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
            }
            first = false;
            toString.emitLdcString(component.name() + "=");
            toString.emitInvokeVirtual("java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
            toString.emitLoadLocal(0, "L" + recordName + ";");
            toString.emitGetField(recordName, component.name(), fieldDescriptor);
            String appendDescriptor = appendDescriptorOf(fieldDescriptor);
            toString.emitInvokeVirtual("java/lang/StringBuilder", "append", appendDescriptor);
        }
        toString.emitLdcString("]");
        toString.emitInvokeVirtual("java/lang/StringBuilder", "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
        toString.emitInvokeVirtual("java/lang/StringBuilder", "toString",
                "()Ljava/lang/String;");
        toString.emitReturn("Ljava/lang/String;");
        writer.addMethod(0x0001, "toString", "()Ljava/lang/String;", toString.assemble(),
                toString.maxStack(), toString.maxLocals(), new int[0],
                toString.stackMapTable(), null);

        // equals(Object): identity, or same class with all components equal
        BytecodeEmitter equals = new BytecodeEmitter(pool);
        equals.reserveLocals(List.of("Ljava/lang/Object;"), true,
                "L" + recordName + ";");
        BytecodeEmitter.Label compareLabel = equals.newLabel();
        BytecodeEmitter.Label trueLabel = equals.newLabel();
        BytecodeEmitter.Label falseLabel = equals.newLabel();
        // this == arg -> true
        equals.emitLoadLocal(0, "L" + recordName + ";");
        equals.emitLoadLocal(1, "Ljava/lang/Object;");
        equals.emitBranch(0xa6 /* if_acmpne */, compareLabel, 2, "not identical");
        equals.emitIntConstant(1);
        equals.emitGoto(trueLabel, "identical -> true");
        // arg instanceof Name -> compare components
        equals.bind(compareLabel);
        equals.emitLoadLocal(1, "Ljava/lang/Object;");
        equals.emitInstanceof(recordName);
        equals.emitBranch(0x99 /* ifeq -> false */, falseLabel, 1, "not an instance");
        for (var component : components) {
            String fieldDescriptor = sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor();
            equals.emitLoadLocal(1, "Ljava/lang/Object;");
            equals.emitCheckCast(recordName);
            equals.emitGetField(recordName, component.name(), fieldDescriptor);
            equals.emitLoadLocal(0, "L" + recordName + ";");
            equals.emitGetField(recordName, component.name(), fieldDescriptor);
            if (fieldDescriptor.startsWith("L") || fieldDescriptor.startsWith("[")) {
                // reference: Objects.equals(a, b)
                equals.emitInvokeStatic("java/util/Objects", "equals",
                        "(Ljava/lang/Object;Ljava/lang/Object;)Z");
                equals.emitBranch(0x99 /* ifeq -> false */, falseLabel, 1,
                        "component differs");
            } else {
                // primitive family: if_icmpne -> false
                equals.emitBranch(0xa0, falseLabel, 2, "component differs");
            }
        }
        // all components equal -> true
        equals.emitIntConstant(1);
        equals.emitGoto(trueLabel, "all equal -> true");
        // exits: false then true (both bound exactly once)
        equals.bind(falseLabel);
        equals.emitIntConstant(0);
        equals.emitGoto(trueLabel, "false result");
        equals.bind(trueLabel);
        equals.emitReturn("Z");
        writer.addMethod(0x0001, "equals", "(Ljava/lang/Object;)Z", equals.assemble(),
                equals.maxStack(), equals.maxLocals(), new int[0],
                equals.stackMapTable(), null);

        // hashCode(): the sum of component hashCodes (int components)
        BytecodeEmitter hashCode = new BytecodeEmitter(pool);
        hashCode.reserveLocals(List.of(), true, "L" + recordName + ";");
        for (var component : components) {
            String fieldDescriptor = sourceTypeToDescriptor(component.type().name(),
                    component.type().arrayDimensions()).descriptor();
            hashCode.emitLoadLocal(0, "L" + recordName + ";");
            hashCode.emitGetField(recordName, component.name(), fieldDescriptor);
            if (fieldDescriptor.length() == 1) {
                // int components: use the value itself (Integer.hashCode)
                hashCode.emitInvokeStatic("java/lang/Integer", "hashCode",
                        "(I)I");
            } else {
                hashCode.emitCheckCast("java/lang/Object");
                hashCode.emitInvokeStatic("java/util/Objects", "hashCode",
                        "(Ljava/lang/Object;)I");
            }
        }
        // sum: iadd per component beyond the first
        for (int i = 1; i < components.size(); i++) {
            hashCode.emit(0x60, "iadd");
        }
        hashCode.emitReturn("I");
        writer.addMethod(0x0001, "hashCode", "()I", hashCode.assemble(),
                hashCode.maxStack(), hashCode.maxLocals(), new int[0],
                hashCode.stackMapTable(), null);

        // the record's own declared methods (norm, contains...)
        for (var method : declaringType.methods()) {
            if (method.body() == null) {
                continue;
            }
            String descriptor = methodDescriptorOf(method);
            MethodResult result = generateMethodBody(method, descriptor,
                    "L" + internalClassName + ";");
            writer.addMethod(methodAccessFlags(method), method.name(), descriptor,
                    result.code, result.maxStack, result.maxLocals, result.lineNumbers,
                    result.stackMapTable, result.exceptionTableOrNull());
        }
    }

    /** append() descriptor of StringBuilder for a field type. */
    private String appendDescriptorOf(String fieldDescriptor) {
        return switch (fieldDescriptor) {
            case "I" -> "(I)Ljava/lang/StringBuilder;";
            case "J" -> "(J)Ljava/lang/StringBuilder;";
            case "Z" -> "(Z)Ljava/lang/StringBuilder;";
            case "C" -> "(C)Ljava/lang/StringBuilder;";
            case "B" -> "(B)Ljava/lang/StringBuilder;";
            case "S" -> "(S)Ljava/lang/StringBuilder;";
            case "F" -> "(F)Ljava/lang/StringBuilder;";
            case "D" -> "(D)Ljava/lang/StringBuilder;";
            default -> "(Ljava/lang/Object;)Ljava/lang/StringBuilder;";
        };
    }

    /** True when a descriptor occupies two local slots (long/double). */
    private boolean isTwoSlot(String descriptor) {
        return descriptor.equals("J") || descriptor.equals("D");
    }

    private String constructorDescriptorOf(io.jocompiler.frontend.ast.ConstructorDeclaration ctor) {
        StringBuilder sb = new StringBuilder("(");
        for (var p : ctor.parameters()) {
            sb.append(sourceTypeToDescriptor(p.type().name(), p.type().arrayDimensions()).descriptor());
        }
        sb.append(")V");
        return sb.toString();
    }

    private int constructorAccessFlags(io.jocompiler.frontend.ast.ConstructorDeclaration ctor) {
        int flags = 0;
        if (ctor.hasModifier(Modifier.PUBLIC)) {
            flags |= 0x0001;
        }
        if (ctor.hasModifier(Modifier.PRIVATE)) {
            flags |= 0x0002;
        }
        if (ctor.hasModifier(Modifier.PROTECTED)) {
            flags |= 0x0004;
        }
        return flags == 0 ? 0x0000 : flags;
    }

    private int fieldAccessFlags(io.jocompiler.frontend.ast.FieldDeclaration field) {
        int flags = 0;
        if (field.hasModifier(Modifier.PUBLIC)) {
            flags |= 0x0001;
        }
        if (field.hasModifier(Modifier.PRIVATE)) {
            flags |= 0x0002;
        }
        if (field.hasModifier(Modifier.PROTECTED)) {
            flags |= 0x0004;
        }
        if (field.hasModifier(Modifier.STATIC)) {
            flags |= 0x0008;
        }
        if (field.hasModifier(Modifier.FINAL)) {
            flags |= 0x0010;
        }
        return flags;
    }

    private String internalNameOf(CompilationUnit unit) {
        return internalNameOf(unit, unit.type());
    }

    private String internalNameOf(CompilationUnit unit, ClassDeclaration type) {
        String pkg = unit.packageName().replace('.', '/');
        String name = type.name();
        return pkg.isEmpty() ? name : pkg + "/" + name;
    }

    private byte[] defaultConstructorCode() {
        BytecodeEmitter emitter = new BytecodeEmitter(pool);
        emitter.declareLocal(0, "L" + superInternalName + ";");
        emitter.emit(0x2a, "aload_0");
        emitter.pushRaw(1); // this reference on the stack
        // the default constructor calls the REAL super class constructor
        emitter.emitInvokeSpecial(superInternalName, "<init>", "()V");
        emitter.emit(BytecodeEmitter.RETURN, "return");
        return emitter.assemble();
    }

    // ------------------------------------------------------------------
    // Constructors

    /**
     * Generates a constructor body: implicit {@code super(...)} call (or the
     * explicit one when the body starts with a this/super constructor
     * invocation), then the field initializers of the class.
     */
    private MethodResult generateConstructorBody(
            io.jocompiler.frontend.ast.ConstructorDeclaration ctor, String descriptor,
            java.util.List<io.jocompiler.frontend.ast.FieldDeclaration> fields) {
        BytecodeEmitter emitter = new BytecodeEmitter(pool);
        emitter.reserveLocals(parameterDescriptorsOf(ctor), true);

        Map<String, Integer> localSlots = new HashMap<>();
        int slot = 1; // slot 0 = this
        for (var p : ctor.parameters()) {
            String d = sourceTypeToDescriptor(p.type().name(), p.type().arrayDimensions()).descriptor();
            localSlots.put(p.name(), slot);
            slot += d.equals("J") || d.equals("D") ? 2 : 1;
        }
        loops.clear();
        boolean explicitCtorCall = false;
        var statements = ctor.body().statements();
        if (!statements.isEmpty()) {
            var first = statements.get(0);
            if (first instanceof ExpressionStatement es
                    && es.expression() instanceof io.jocompiler.frontend.ast.expr.MethodInvocationExpression call
                    && (call.name().equals("super") || call.name().equals("this"))
                    && call.receiver() == null) {
                // explicit super(...) / this(...): lower to invokespecial
                emitter.emit(0x2a, "aload_0"); // only for super(); this() also pushes this
                emitter.pushRaw(1);
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                }
                String targetDescriptor = ctorCallDescriptor(call);
                emitter.emitInvokeSpecial(
                        call.name().equals("super") ? superInternalName : internalClassName,
                        "<init>", targetDescriptor);
                explicitCtorCall = true;
                // note: statements list is immutable; remaining statements follow
            }
        }
        if (!explicitCtorCall) {
            // implicit super()
            emitter.emit(0x2a, "aload_0");
            emitter.pushRaw(1);
            emitter.emitInvokeSpecial(superInternalName, "<init>", "()V");
        }
        // field initializers (instance fields only)
        for (var field : fields) {
            if (field.hasModifier(Modifier.STATIC)) {
                continue; // static init handled by <clinit> later (M3 subset: in ctor? no)
            }
            String fieldDescriptor = sourceTypeToDescriptor(field.type().name(),
                    field.type().arrayDimensions()).descriptor();
            for (var v : field.variables()) {
                if (v.initializer() == null) {
                    continue;
                }
                emitter.emit(0x2a, "aload_0");
                emitter.pushRaw(1);
                generateExpression(v.initializer(), emitter, localSlots);
                emitter.emitPutField(internalClassName, v.name(), fieldDescriptor);
            }
        }
        // remaining constructor statements (skipping the explicit ctor call)
        int start = explicitCtorCall ? 1 : 0;
        for (int i = start; i < statements.size(); i++) {
            generateStatement(statements.get(i), emitter, localSlots);
        }
        emitter.emitReturn("V");

        byte[] code = emitter.assemble();
        resolveExceptionEntries();
        return new MethodResult(code, emitter.maxStack(), emitter.maxLocals(),
                emitter.lineNumberPairs(), emitter.stackMapTable(), emitter);
    }

    private String ctorCallDescriptor(io.jocompiler.frontend.ast.expr.MethodInvocationExpression call) {
        StringBuilder sb = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            sb.append(typeOf(arg).descriptor());
        }
        sb.append(")V");
        return sb.toString();
    }

    private java.util.List<String> parameterDescriptorsOf(
            io.jocompiler.frontend.ast.ConstructorDeclaration ctor) {
        java.util.List<String> descriptors = new java.util.ArrayList<>();
        for (var p : ctor.parameters()) {
            descriptors.add(sourceTypeToDescriptor(p.type().name(),
                    p.type().arrayDimensions()).descriptor());
        }
        return descriptors;
    }

    // ------------------------------------------------------------------
    // Method bodies

    private record MethodResult(byte[] code, int maxStack, int maxLocals, int[] lineNumbers,
                                byte[] stackMapTable, BytecodeEmitter emitter) {

        byte[] exceptionTableOrNull() {
            return emitter.exceptionTable();
        }
    }

    private MethodResult generateMethodBody(io.jocompiler.frontend.ast.MethodDeclaration method,
                                            String descriptor) {
        return generateMethodBody(method, descriptor, "Ljava/lang/Object;");
    }

    private MethodResult generateMethodBody(io.jocompiler.frontend.ast.MethodDeclaration method,
                                            String descriptor, String receiverDescriptor) {
        BytecodeEmitter emitter = new BytecodeEmitter(pool);
        boolean isStatic = method.hasModifier(Modifier.STATIC);
        emitter.reserveLocals(parameterDescriptors(method), !isStatic,
                isStatic ? "Ljava/lang/Object;" : receiverDescriptor);

        // locals: declare parameter slots, then walk the body
        Map<String, Integer> localSlots = new HashMap<>();
        int slot = isStatic ? 0 : 1;
        if (!isStatic) {
            // occupy slot 0 ('this') so nextFreeSlot never reuses it
            localSlots.put("$this", 0);
            slotDescriptors.put("$this", "L" + internalClassName + ";");
        }
        for (var p : method.parameters()) {
            String d = sourceTypeToDescriptor(p.type().name(), p.type().arrayDimensions()).descriptor();
            localSlots.put(p.name(), slot);
            slot += d.equals("J") || d.equals("D") ? 2 : 1;
        }
        loops.clear();
        generateBlock(method.body(), emitter, localSlots);
        // implicit return at the end of the method body — unless the body
        // already ends in a return or throw statement
        String returnType = descriptor.substring(descriptor.indexOf(')') + 1);
        var lastStatement = method.body().statements().isEmpty() ? null
                : method.body().statements().get(method.body().statements().size() - 1);
        boolean endsInJump = lastStatement instanceof io.jocompiler.frontend.ast.stmt.ReturnStatement
                || lastStatement instanceof io.jocompiler.frontend.ast.stmt.ThrowStatement;
        if (!endsInJump && statementCanCompleteNormally(method.body())) {
            emitter.emitReturn(returnType);
        }

        byte[] code = emitter.assemble();
        resolveExceptionEntries();
        return new MethodResult(code, emitter.maxStack(), emitter.maxLocals(),
                emitter.lineNumberPairs(), emitter.stackMapTable(), emitter);
    }

    private List<String> parameterDescriptors(io.jocompiler.frontend.ast.MethodDeclaration method) {
        List<String> descriptors = new ArrayList<>();
        for (var p : method.parameters()) {
            descriptors.add(sourceTypeToDescriptor(p.type().name(),
                    p.type().arrayDimensions()).descriptor());
        }
        return descriptors;
    }

    // ------------------------------------------------------------------
    // Statements

    private void generateBlock(BlockStatement block, BytecodeEmitter emitter,
                               Map<String, Integer> localSlots) {
        // locals declared in this block shadow outer ones for the generator
        Map<String, Integer> shadowed = new HashMap<>(localSlots);
        for (Statement stmt : block.statements()) {
            generateStatement(stmt, emitter, shadowed);
        }
    }

    private void generateStatement(Statement stmt, BytecodeEmitter emitter,
                                    Map<String, Integer> localSlots) {
        if (stmt instanceof LocalVariableStatement local) {
            emitter.markLine(stmt.position().line());
            String typeDescriptor = sourceTypeToDescriptor(local.type().name(),
                    local.type().arrayDimensions()).descriptor();
            for (var declarator : local.variables()) {
                if (declarator.initializer() != null) {
                    generateExpression(declarator.initializer(), emitter, localSlots);
                    TypeDescriptor valueTypeDescriptor = typeOf(declarator.initializer());
                    String valueType = valueTypeDescriptor.descriptor();
                    emitConversionTo(emitter, valueTypeDescriptor, typeDescriptor);
                    // erased generic return stored into a typed slot:
                    // insert the checked cast (unchecked conversion)
                    if (valueTypeDescriptor.descriptor().equals("Ljava/lang/Object;")
                            && (typeDescriptor.startsWith("L") || typeDescriptor.startsWith("["))
                            && !typeDescriptor.equals("Ljava/lang/Object;")) {
                        String targetInternal = typeDescriptor.startsWith("L")
                                ? typeDescriptor.substring(1, typeDescriptor.length() - 1)
                                : typeDescriptor;
                        emitter.emitCheckCast(targetInternal);
                    }
                    // boxing: Integer num = 41 -> Integer.valueOf(41);
                    // Object o = 42 boxes the primitive to its wrapper.
                    // Short/Byte targets narrow first (handled below).
                    String boxedWrapper = boxingWrapperOf(valueType, typeDescriptor);
                    if (boxedWrapper == null && valueType.length() == 1
                            && !valueType.equals("V")
                            && !typeDescriptor.equals("Ljava/lang/Short;")
                            && !typeDescriptor.equals("Ljava/lang/Byte;")
                            && (typeDescriptor.startsWith("L") || typeDescriptor.startsWith("["))) {
                        String w = wrapperOf(valueType);
                        if (w != null) {
                            emitter.emitInvokeStatic(w, "valueOf",
                                    "(" + valueType + ")L" + w + ";");
                        }
                    }
                    if (boxedWrapper != null) {
                        emitter.emitInvokeStatic(boxedWrapper, "valueOf",
                                "(" + valueType + ")L" + boxedWrapper + ";");
                    } else if (valueType.equals("I")
                            && (typeDescriptor.equals("Ljava/lang/Short;")
                                || typeDescriptor.equals("Ljava/lang/Byte;"))) {
                        // narrowing constant boxing: Short sh = 7, Byte by = 3
                        emitter.emitConversion(
                                typeDescriptor.equals("Ljava/lang/Short;") ? 0x93 : 0x91,
                                typeDescriptor.equals("Ljava/lang/Short;") ? "S" : "B");
                        String wrapper = typeDescriptor.equals("Ljava/lang/Short;")
                                ? "java/lang/Short" : "java/lang/Byte";
                        String prim = typeDescriptor.equals("Ljava/lang/Short;") ? "S" : "B";
                        emitter.emitInvokeStatic(wrapper, "valueOf",
                                "(" + prim + ")L" + wrapper + ";");
                    }
                    int slot = allocateSlot(localSlots, declarator.name(), typeDescriptor, emitter);
                    if (typeDescriptor.startsWith("L") && valueType.startsWith("L")
                            && !typeDescriptor.equals(valueType)) {
                        // wider declared type: the verifier types the slot
                        // from the stored value
                        emitter.emitStoreTypedValue(slot, typeDescriptor, valueType);
                    } else {
                        emitter.emitStoreLocal(slot, typeDescriptor);
                    }
                } else {
                    // reserve the slot with a TOP (unusable) type until assigned
                    allocateSlot(localSlots, declarator.name(), typeDescriptor, emitter);
                }
            }
            return;
        }
        if (stmt instanceof ExpressionStatement es) {
            emitter.markLine(stmt.position().line());
            generateExpression(es.expression(), emitter, localSlots);
            // discard a non-void result on the stack
            TypeDescriptor type = typeOf(es.expression());
            if (type != null && !type.isVoid()) {
                emitter.emitPop();
            }
            // a statement always completes with an empty operand stack at
            // runtime: drop any simulation residue so later branch frames
            // never transport phantom values
            emitter.clearSimulationStack();
            return;
        }
        if (stmt instanceof IfStatement iff) {
            emitter.markLine(stmt.position().line());
            BytecodeEmitter.Label elseLabel = emitter.newLabel();
            BytecodeEmitter.Label endLabel = emitter.newLabel();
            // pattern bindings die at the if's join: their slot must read
            // TOP in every join frame (the skip path never assigns it)
            int patternSlot = patternBindingSlotOf(iff.condition());
            // Boolean wrapper condition (if (bo)): unbox to boolean first
            TypeDescriptor condType = attribution.get(iff.condition());
            if (condType != null
                    && "Ljava/lang/Boolean;".equals(condType.descriptor())) {
                generateExpression(iff.condition(), emitter, localSlots);
                emitter.emitInvokeVirtual("java/lang/Boolean", "booleanValue",
                        "()Z");
                emitBranchFalse(emitter, elseLabel);
            } else {
                generateCondition(iff.condition(), elseLabel, emitter, localSlots);
            }
            generateStatement(iff.thenBranch(), emitter, localSlots);
            // If the then-branch ends in an unconditional jump (break/
            // continue/return), the goto end would be dead code — emit it
            // only when the then-branch can fall through.
            if (statementCanCompleteNormally(iff.thenBranch())) {
                emitter.emitGoto(endLabel, "goto end");
            }
            emitter.bindStatement(elseLabel);
            if (iff.elseBranch() != null) {
                generateStatement(iff.elseBranch(), emitter, localSlots);
            }
            if (patternSlot >= 0) {
                emitter.invalidateLocal(patternSlot);
                localSlots.remove(patternBindingNameOf(iff.condition()));
            }
            emitter.bindStatement(endLabel);
            return;
        }
        if (stmt instanceof WhileStatement whiles && !whiles.isDoWhile()) {
            emitter.markLine(stmt.position().line());
            BytecodeEmitter.Label start = emitter.newLabel();
            BytecodeEmitter.Label end = emitter.newLabel();
            emitter.bindStatement(start);
            generateCondition(whiles.condition(), end, emitter, localSlots);
            pushLoop(end, start);
            generateStatement(whiles.body(), emitter, localSlots);
            loops.pop();
            emitter.emitGoto(start, "goto cond");
            emitter.bindStatement(end);
            return;
        }
        if (stmt instanceof WhileStatement doWhile) {
            // do { body } while (cond): body first, then condition, branch back
            emitter.markLine(stmt.position().line());
            BytecodeEmitter.Label start = emitter.newLabel();
            BytecodeEmitter.Label end = emitter.newLabel();
            emitter.bindStatement(start);
            pushLoop(end, start);
            generateStatement(doWhile.body(), emitter, localSlots);
            loops.pop();
            generateCondition(doWhile.condition(), end, emitter, localSlots);
            emitter.emitGoto(start, "goto body");
            emitter.bindStatement(end);
            return;
        }
        if (stmt instanceof ForStatement fors) {
            emitter.markLine(stmt.position().line());
            Map<String, Integer> loopSlots = new HashMap<>(localSlots);
            if (fors.initializer() != null) {
                generateStatement(fors.initializer(), emitter, loopSlots);
            }
            BytecodeEmitter.Label start = emitter.newLabel();
            BytecodeEmitter.Label end = emitter.newLabel();
            BytecodeEmitter.Label update = emitter.newLabel();
            emitter.bindStatement(start);
            if (fors.condition() != null) {
                generateCondition(fors.condition(), end, emitter, loopSlots);
            }
            pushLoop(end, update);
            generateStatement(fors.body(), emitter, loopSlots);
            loops.pop();
            emitter.bindStatement(update);
            if (fors.update() != null) {
                TypeDescriptor updateType = typeOf(fors.update());
                generateExpression(fors.update(), emitter, loopSlots);
                if (updateType != null && !updateType.isVoid()) {
                    emitter.emitPop();
                }
            }
            emitter.emitGoto(start, "goto cond");
            emitter.bindStatement(end);
            return;
        }
        if (stmt instanceof ReturnStatement ret) {
            emitter.markLine(stmt.position().line());
            if (ret.value() != null) {
                generateExpression(ret.value(), emitter, localSlots);
                // conversion handled by emitReturn's descriptor (from attribution)
                emitter.emitReturn(typeOf(ret.value()).descriptor());
            } else {
                emitter.emitReturn("V");
            }
            return;
        }
        if (stmt instanceof BlockStatement block) {
            generateBlock(block, emitter, localSlots);
            return;
        }
        if (stmt instanceof BreakStatement brk) {
            if (brk.label() != null) {
                for (int i = loops.size() - 1; i >= 0; i--) {
                    if (brk.label().equals(loops.get(i).label())) {
                        emitter.emitGoto(loops.get(i).breakTarget(), "break " + brk.label());
                        return;
                    }
                }
                internalError("no loop labeled '" + brk.label() + "' encloses this break",
                        stmt.position());
                return;
            }
            if (loops.isEmpty()) {
                internalError("break outside of a loop or switch", stmt.position());
                return;
            }
            emitter.emitGoto(loops.peek().breakTarget(), "break");
            return;
        }
        if (stmt instanceof ContinueStatement cont) {
            if (cont.label() != null) {
                for (int i = loops.size() - 1; i >= 0; i--) {
                    if (cont.label().equals(loops.get(i).label())) {
                        emitter.emitGoto(loops.get(i).continueTarget(),
                                "continue " + cont.label());
                        return;
                    }
                }
                internalError("no loop labeled '" + cont.label() + "' encloses this continue",
                        stmt.position());
                return;
            }
            if (loops.isEmpty()) {
                internalError("continue outside of a loop", stmt.position());
                return;
            }
            emitter.emitGoto(loops.peek().continueTarget(), "continue");
            return;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.LabeledStatement lbl) {
            labeledLoopName = lbl.label();
            generateStatement(lbl.body(), emitter, localSlots);
            labeledLoopName = null;
            return;
        }
        if (stmt instanceof SwitchStatement sw) {
            generateSwitch(sw, emitter, localSlots);
            return;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ThrowStatement ts) {
            emitter.markLine(stmt.position().line());
            generateExpression(ts.expression(), emitter, localSlots);
            emitter.emitAthrow();
            return;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.TryStatement ts) {
            generateTry(ts, emitter, localSlots);
            return;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ForEachStatement fs) {
            generateForEach(fs, emitter, localSlots);
            return;
        }
        internalError("statement " + stmt.getClass().getSimpleName()
                + " is not implemented in the M2 generator", stmt.position());
    }

    /** Highest slot ever allocated in this method (catch vars must not
     * collide with try-body locals across separate shadow maps). */
    private int slotCeiling = 0;

    private int allocateSlot(Map<String, Integer> localSlots, String name, String descriptor,
                             BytecodeEmitter emitter) {
        int slot = nextFreeSlot(localSlots);
        if (slot > slotCeiling) {
            slotCeiling = slot;
        }
        localSlots.put(name, slot);
        slotDescriptors.put(name, descriptor);
        return slot;
    }

    /** First slot index unused by the live locals (fills holes). */
    /** Slot index by local name, with descriptors for two-word tracking. */
    private final java.util.Map<String, String> slotDescriptors =
            new java.util.HashMap<>();

    private int nextFreeSlot(Map<String, Integer> localSlots) {
        java.util.Set<Integer> used = new java.util.HashSet<>();
        for (var entry : localSlots.entrySet()) {
            int s = entry.getValue();
            used.add(s);
            String descriptor = slotDescriptors.get(entry.getKey());
            if (descriptor != null && (descriptor.equals("J") || descriptor.equals("D"))) {
                // the second word of a long/double is unusable
                used.add(s + 1);
            }
        }
        int slot = 0;
        while (used.contains(slot)) {
            slot++;
        }
        return slot;
    }

    // ------------------------------------------------------------------
    // Switch

    /**
     * Conservative approximation of JLS "can complete normally": a statement
     * that always transfers control away (return/break/continue in tail
     * position) cannot fall through.
     */
    private boolean statementCanCompleteNormally(Statement stmt) {
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ReturnStatement
                || stmt instanceof io.jocompiler.frontend.ast.stmt.ThrowStatement
                || stmt instanceof BreakStatement
                || stmt instanceof ContinueStatement) {
            return false;
        }
        if (stmt instanceof BlockStatement block) {
            // only the last statement matters for fall-through
            return block.statements().isEmpty()
                    || statementCanCompleteNormally(block.statements().get(block.statements().size() - 1));
        }
        if (stmt instanceof IfStatement iff) {
            if (iff.elseBranch() == null) {
                return true; // the empty else path falls through
            }
            return statementCanCompleteNormally(iff.thenBranch())
                    || statementCanCompleteNormally(iff.elseBranch());
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.TryStatement ts) {
            // completes normally only when the try AND every handler can
            boolean can = statementCanCompleteNormally(ts.tryBody());
            for (var clause : ts.catches()) {
                can = can || statementCanCompleteNormally(clause.body());
            }
            if (ts.finallyBody() != null) {
                can = can && statementCanCompleteNormally(ts.finallyBody());
            }
            return can;
        }
        return true;
    }

    private void generateSwitch(SwitchStatement sw, BytecodeEmitter emitter,
                                Map<String, Integer> localSlots) {
        emitter.markLine(sw.position().line());
        String selectorDescriptor = typeOf(sw.selector()).descriptor();
        if (selectorDescriptor.startsWith("L")) {
            generateEnumSwitch(sw, emitter, localSlots);
            return;
        }
        generateExpression(sw.selector(), emitter, localSlots);
        // selector must be int on the stack: convert narrower integral types
        emitConversionTo(emitter, typeOf(sw.selector()), "I");

        BytecodeEmitter.Label defaultLabel = emitter.newLabel();
        BytecodeEmitter.Label endLabel = emitter.newLabel();
        List<BytecodeEmitter.SwitchEntry> entries = new ArrayList<>();
        // case labels and bodies in SOURCE order (bind order must match
        // program order for the StackMapTable deltas).
        List<BytecodeEmitter.Label> caseLabels = new ArrayList<>();
        List<List<Statement>> caseBodies = new ArrayList<>();
        List<Statement> defaultBody = List.of();

        for (var c : sw.cases()) {
            if (c.isDefault()) {
                defaultBody = c.statements();
                continue;
            }
            BytecodeEmitter.Label caseLabel = emitter.newLabel();
            entries.add(new BytecodeEmitter.SwitchEntry(intValueOf(c.constant()), caseLabel));
            caseLabels.add(caseLabel);
            caseBodies.add(c.statements());
        }
        emitter.emitSwitch(entries, defaultLabel, "switch");
        for (int i = 0; i < caseLabels.size(); i++) {
            emitter.bindStatement(caseLabels.get(i));
            pushLoop(endLabel, endLabel);
            for (Statement s : caseBodies.get(i)) {
                generateStatement(s, emitter, localSlots);
            }
            loops.pop();
        }
        emitter.bindStatement(defaultLabel);
        if (!defaultBody.isEmpty()) {
            pushLoop(endLabel, endLabel);
            for (Statement s : defaultBody) {
                generateStatement(s, emitter, localSlots);
            }
            loops.pop();
        }
        emitter.bindStatement(endLabel);
    }

    /**
     * Switch over an enum: lowered to a chain of reference comparisons
     * (getstatic constant, if_acmpeq), one per case; default last.
     */
    private void generateEnumSwitch(SwitchStatement sw, BytecodeEmitter emitter,
                                   Map<String, Integer> localSlots) {
        String enumInternal = typeOf(sw.selector()).internalClassName();
        BytecodeEmitter.Label endLabel = emitter.newLabel();
        // the selector lives in a temp local; each comparison re-reads it
        Map<String, Integer> switchSlots = new HashMap<>(localSlots);
        int selectorSlot = allocateSlot(switchSlots, "$sw" + System.identityHashCode(sw),
                "L" + enumInternal + ";", emitter);
        generateExpression(sw.selector(), emitter, localSlots);
        emitter.emitStoreLocal(selectorSlot, "L" + enumInternal + ";");

        // compare against each constant: if_acmpne -> next comparison
        BytecodeEmitter.Label nextComparison = emitter.newLabel();
        emitter.bind(nextComparison);
        for (var c : sw.cases()) {
            if (c.isDefault()) {
                continue;
            }
            BytecodeEmitter.Label thisNext = emitter.newLabel();
            emitter.emitLoadLocal(selectorSlot, "L" + enumInternal + ";");
            String constantName = enumConstantName(c.constant());
            emitter.emitGetStatic(enumInternal, constantName, "L" + enumInternal + ";");
            // not equal -> next comparison; equal -> body
            emitter.emitBranch(0xa6 /* if_acmpne */, thisNext, 2, "if not this case");
            pushLoop(endLabel, endLabel);
            for (Statement s : c.statements()) {
                generateStatement(s, emitter, localSlots);
            }
            loops.pop();
            if (bodyCanFallThrough(c)) {
                emitter.emitGoto(endLabel, "break");
            }
            emitter.bind(thisNext);
        }
        // default body (or fall out when no default)
        for (var c : sw.cases()) {
            if (c.isDefault()) {
                pushLoop(endLabel, endLabel);
                for (Statement s : c.statements()) {
                    generateStatement(s, emitter, localSlots);
                }
                loops.pop();
            }
        }
        emitter.bind(endLabel);
    }

    /** True when the case body ends with a jump (no fall-through). */
    private boolean bodyCanFallThrough(io.jocompiler.frontend.ast.stmt.SwitchStatement.SwitchCase c) {
        return c.statements().isEmpty()
                || statementCanCompleteNormally(c.statements().get(c.statements().size() - 1));
    }

    /** Name of an enum case constant: unqualified RED or qualified Color.RED. */
    private String enumConstantName(Expression constant) {
        if (constant instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression id) {
            return id.name();
        }
        if (constant instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa) {
            return fa.name();
        }
        internalError("enum case constant must be a name", constant.position());
        return "<error>";
    }

    private int intValueOf(Expression constant) {
        if (constant instanceof IntLiteral lit) {
            return lit.value();
        }
        if (constant instanceof io.jocompiler.frontend.ast.expr.CharLiteral lit) {
            return lit.value();
        }
        internalError("switch case constant must be an int or char literal",
                constant.position());
        return 0;
    }

    // ------------------------------------------------------------------
    // Expressions

    private void generateExpression(Expression expr, BytecodeEmitter emitter,
                                    Map<String, Integer> localSlots) {
        if (expr instanceof StringLiteral sl) {
            emitter.emitLdcString(sl.value());
            return;
        }
        if (expr instanceof IntLiteral lit) {
            emitter.emitIntConstant(lit.value());
            return;
        }
        if (expr instanceof LongLiteral lit) {
            emitter.emitLongConstant(lit.value());
            return;
        }
        if (expr instanceof FloatLiteral lit) {
            emitter.emitLdcFloat(lit.value());
            return;
        }
        if (expr instanceof DoubleLiteral lit) {
            emitter.emitDoubleConstant(lit.value());
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.BooleanLiteral lit) {
            emitter.emitIntConstant(lit.value() ? 1 : 0);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.CharLiteral lit) {
            emitter.emitIntConstant(lit.value());
            return;
        }
        if (expr instanceof IdentifierExpression id) {
            // local variable or class name qualifier or implicit this.field
            Integer slot = localSlots.get(id.name());
            if (slot != null) {
                String descriptor = typeOf(expr).descriptor();
                emitter.emitLoadLocal(slot, descriptor);
                return;
            }
            boolean implicitThisField = attribution.get(
                    "implicitThis:" + System.identityHashCode(id)) != null;
            if (implicitThisField) {
                emitter.emitLoadLocal(0, "L" + internalClassName + ";");
                emitter.emitGetField(internalClassName, id.name(), typeOf(expr).descriptor());
                return;
            }
            // static field of the own class: getstatic (instances)
            boolean staticSelfField = attribution.get(
                    "staticField:" + System.identityHashCode(id)) != null;
            if (staticSelfField) {
                emitter.emitGetStatic(internalClassName, id.name(), typeOf(expr).descriptor());
                return;
            }
            // class-name qualifier (System): pushes nothing
            TypeDescriptor type = typeOf(expr);
            if (type.internalClassName() == null) {
                internalError("identifier '" + id.name() + "' does not name a class or local",
                        expr.position());
            }
            return;
        }
        if (expr instanceof AssignmentExpression assign) {
            generateAssignment(assign.target(), assign.value(), null, emitter, localSlots);
            // the assignment expression's value: re-load the variable/field
            if (assign.target() instanceof IdentifierExpression id
                    && localSlots.containsKey(id.name())) {
                emitter.emitLoadLocal(localSlots.get(id.name()), typeOf(assign).descriptor());
            } else if (assign.target() instanceof IdentifierExpression idf
                    && !localSlots.containsKey(idf.name())) {
                boolean staticSelf = attribution.get(
                        "staticField:" + System.identityHashCode(idf)) != null;
                if (staticSelf) {
                    emitter.emitGetStatic(internalClassName, idf.name(),
                            typeOf(assign).descriptor());
                }
            }
            return;
        }
        if (expr instanceof CompoundAssignmentExpression assign) {
            generateCompoundAssignment(assign, emitter, localSlots);
            if (assign.target() instanceof IdentifierExpression id
                    && localSlots.containsKey(id.name())) {
                emitter.emitLoadLocal(localSlots.get(id.name()), typeOf(assign).descriptor());
            }
            return;
        }
        if (expr instanceof ConditionalExpression cond) {
            BytecodeEmitter.Label elseLabel = emitter.newLabel();
            BytecodeEmitter.Label endLabel = emitter.newLabel();
            generateCondition(cond.condition(), elseLabel, emitter, localSlots);
            generateExpression(cond.thenValue(), emitter, localSlots);
            emitter.emitGoto(endLabel, "goto end");
            emitter.bind(elseLabel);
            generateExpression(cond.elseValue(), emitter, localSlots);
            emitter.bind(endLabel);
            return;
        }
        if (expr instanceof UnaryExpression unary) {
            generateUnary(unary, emitter, localSlots);
            return;
        }
        if (expr instanceof BinaryExpression bin) {
            generateBinary(bin, emitter, localSlots);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.CastExpression cast) {
            generateExpression(cast.operand, emitter, localSlots);
            TypeDescriptor target = sourceTypeToDescriptor(cast.type.name(),
                    cast.type.arrayDimensions());
            String targetDescriptor = target.descriptor();
            String operandDescriptor = typeOf(cast.operand).descriptor();
            if (targetDescriptor.startsWith("L") || targetDescriptor.startsWith("[")) {
                // reference cast: checkcast (skip Object)
                if (!targetDescriptor.equals("Ljava/lang/Object;")) {
                    String internal = targetDescriptor.startsWith("L")
                            ? targetDescriptor.substring(1, targetDescriptor.length() - 1)
                            : targetDescriptor;
                    emitter.emitCheckCast(internal);
                }
            } else {
                // numeric/char conversion: i2c, i2l, l2i, i2d, d2i...
                emitConversionTo(emitter, typeOf(cast.operand), targetDescriptor);
            }
            // the cast narrows the static type of the expression
            attribution.put(expr, target);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.SwitchExpression se) {
            generateSwitchExpression(se, emitter, localSlots);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.InstanceOfExpression io) {
            // operand; instanceof T (pattern binding handled by the caller's
            // condition lowering: dup + branch + checkcast + astore)
            generateExpression(io.operand(), emitter, localSlots);
            String tested = testedTypeInternal(io);
            emitter.emitInstanceof(tested);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NullLiteral) {
            emitter.emitAconstNull();
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ThisExpression) {
            emitter.emitLoadLocal(0, "L" + internalClassName + ";");
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.SuperExpression) {
            // super.member: the instance on the stack is 'this'
            emitter.emitLoadLocal(0, "L" + internalClassName + ";");
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NewObjectExpression news) {
            // new T(args): NEW, dup, args, invokespecial T.<init>
            String className = newObjectInternalName(news);
            emitter.emitNew(className);
            emitter.emit(0x59, "dup");
            // the emitter's emitNew pushed one; dup pushes one more
            emitter.pushRaw(1);
            String ctorDescriptor = newCtorDescriptor(news);
            for (int i = 0; i < news.arguments().size(); i++) {
                Expression arg = news.arguments().get(i);
                generateExpression(arg, emitter, localSlots);
                // boxing: a primitive argument to an Object parameter
                emitBoxingIfNeeded(emitter, arg, ctorDescriptor, i);
                // widening: int argument into a double/long parameter
                emitWideningIfNeeded(emitter, arg, ctorDescriptor, i);
            }
            emitter.emitInvokeSpecial(className, "<init>", ctorDescriptor);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NewArrayExpression na) {
            generateNewArray(na, emitter, localSlots);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ArrayInitializerExpression ai) {
            generateArrayInitializer(ai, typeOf(ai).descriptor(), emitter, localSlots);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ArrayAccessExpression aa) {
            generateExpression(aa.array(), emitter, localSlots);
            generateExpression(aa.index(), emitter, localSlots);
            String element = typeOf(aa).descriptor();
            String arrayType = typeOf(aa.array()).descriptor();
            if (arrayType != null && arrayType.startsWith("[")) {
                element = arrayType.substring(1);
            }
            emitter.emitArrayLoad(element);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa) {
            generateExpression(fa.receiver(), emitter, localSlots);
            // array .length
            TypeDescriptor receiverType = typeOf(fa.receiver());
            if (receiverType.descriptor().startsWith("[")) {
                emitter.emitArrayLength();
                return;
            }
            String owner = resolveOwner(fa.receiver());
            TypeDescriptor fieldType = typeOf(fa);
            boolean receiverIsClassQualifier = fa.receiver() instanceof IdentifierExpression id
                    && !localSlots.containsKey(id.name());
            if (receiverIsClassQualifier) {
                emitter.emitGetStatic(owner, fa.name(), fieldType.descriptor());
            } else {
                emitter.emitGetField(owner, fa.name(), fieldType.descriptor());
            }
            return;
        }
        if (expr instanceof MethodInvocationExpression call) {
            boolean staticSelfCall = attribution.get(
                    "staticSelfCall:" + System.identityHashCode(call)) != null;
            if (staticSelfCall) {
                String callDescriptor = attribution.get(
                        "callDescriptor:" + System.identityHashCode(call)).descriptor();
                int argIndex = 0;
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                    emitBoxingIfNeeded(emitter, arg, callDescriptor, argIndex);
                    argIndex++;
                }
                emitter.emitInvokeStatic(internalClassName, call.name(), callDescriptor);
                return;
            }
            boolean implicitThis = attribution.get(
                    "implicitThis:" + System.identityHashCode(call)) != null;
            if (implicitThis) {
                emitter.emitLoadLocal(0, "L" + internalClassName + ";");
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                }
                String callDescriptor = attribution.get(
                        "callDescriptor:" + System.identityHashCode(call)).descriptor();
                if (generatingInterfaceMethod) {
                    // calling an interface method from a default body:
                    // the receiver is the interface type
                    emitter.emitInvokeInterface(internalClassName, call.name(), callDescriptor);
                } else {
                    emitter.emitInvokeVirtual(internalClassName, call.name(), callDescriptor);
                }
                return;
            }
            generateExpression(call.receiver(), emitter, localSlots);
            int stackBase = 1; // receiver under the args
            TypeDescriptor resolvedEarly = attribution.get(
                    "callDescriptor:" + System.identityHashCode(call));
            String earlyDescriptor = resolvedEarly != null ? resolvedEarly.descriptor() : null;
            // static calls through a CLASS qualifier (Color.valueOf(x)) push
            // no receiver: arguments are generated in the qualifier block,
            // not here (generating them twice duplicated the arguments)
            boolean classQualifierEarly = call.receiver() instanceof IdentifierExpression idqe
                    && !localSlots.containsKey(idqe.name());
            boolean staticResolvedEarly = attribution.get(
                    "staticMethod:" + System.identityHashCode(call)) != null;
            if (!(classQualifierEarly && staticResolvedEarly)) {
                int argIndex = 0;
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                    if (earlyDescriptor != null) {
                        emitBoxingIfNeeded(emitter, arg, earlyDescriptor, argIndex);
                        emitWideningIfNeeded(emitter, arg, earlyDescriptor, argIndex);
                    }
                    emitter.raiseStack(stackBase + 1);
                    argIndex++;
                }
            }
            String owner = resolveOwner(call.receiver());
            // prefer the resolved method descriptor from the attribution:
            // erased signatures (e.g. add(Object)) must be emitted as resolved
            TypeDescriptor resolved = attribution.get(
                    "callDescriptor:" + System.identityHashCode(call));
            String callDescriptor = resolved != null ? resolved.descriptor()
                    : callDescriptor(call);
            // static method through a class qualifier (Color.values()): the
            // receiver expression pushed nothing — invokestatic
            boolean classQualifier = call.receiver() instanceof IdentifierExpression idq
                    && !localSlots.containsKey(idq.name());
            boolean staticResolved = attribution.get(
                    "staticMethod:" + System.identityHashCode(call)) != null;
            if (classQualifier && staticResolved) {
                int qualifierArgIndex = 0;
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                    emitBoxingIfNeeded(emitter, arg, callDescriptor, qualifierArgIndex);
                    emitWideningIfNeeded(emitter, arg, callDescriptor, qualifierArgIndex);
                    qualifierArgIndex++;
                }
                emitter.emitInvokeStatic(owner, call.name(), callDescriptor);
                return;
            }
            if (staticResolved && !classQualifier) {
                // static method called through an INSTANCE (b.count()):
                // the receiver was already generated and must be popped
                emitter.emitPop();
                for (Expression arg : call.arguments()) {
                    generateExpression(arg, emitter, localSlots);
                }
                emitter.emitInvokeStatic(owner, call.name(), callDescriptor);
                return;
            }
            // interface-typed receiver: invokeinterface through the
            // interface itself (marked by the semantic pass)
            TypeDescriptor receiverType = typeOf(call.receiver());
            if (receiverType != null && receiverType.internalClassName() != null
                    && attribution.get("interfaceMethod:" + System.identityHashCode(call)) != null) {
                String interfaceOwner = receiverType.internalClassName();
                emitter.emitInvokeInterface(interfaceOwner, call.name(), callDescriptor);
                // generics: cast the erased Object return
                if (attribution.get("castAfterCall:" + System.identityHashCode(call)) != null) {
                    String substituted = typeOf(call).descriptor();
                    if (substituted.startsWith("L")) {
                        emitter.emitCheckCast(substituted.substring(1, substituted.length() - 1));
                    }
                }
                return;
            }
            boolean superReceiver = call.receiver()
                    instanceof io.jocompiler.frontend.ast.expr.SuperExpression;
            if (superReceiver) {
                emitter.emitInvokeSpecial(owner, call.name(), callDescriptor);
            } else {
                emitter.emitInvokeVirtual(owner, call.name(), callDescriptor);
            }
            // generics: cast the erased Object return to the substituted type
            if (attribution.get("castAfterCall:" + System.identityHashCode(call)) != null) {
                String substituted = typeOf(call).descriptor();
                if (substituted.startsWith("L")) {
                    emitter.emitCheckCast(substituted.substring(1, substituted.length() - 1));
                }
            }
            return;
        }
        internalError("expression " + expr.getClass().getSimpleName()
                + " is not implemented in the M2 generator", expr.position());
    }

    // ------------------------------------------------------------------
    // M4: try/catch and foreach lowering

    /** A lowered try: pcs and catch types resolved after assembly. */
    private static final class PendingTry {
        BytecodeEmitter emitter;
        BytecodeEmitter.Label start;
        BytecodeEmitter.Label end;
        /** -1 = label-based; -2 = use first handler pc; else literal pc. */
        int endPc = -1;
        java.util.List<BytecodeEmitter.Label> handlers = new java.util.ArrayList<>();
        java.util.List<String> catchTypes = new java.util.ArrayList<>();
    }

    private final java.util.List<PendingTry> pendingTries = new java.util.ArrayList<>();

    /**
     * try/catch/finally: the try range is registered in the exception
     * table; each catch is a handler that receives the exception on the
     * stack. Finally runs on the normal exit (the exceptional path is
     * covered by a catch-all that runs finally and rethrows).
     */
    private void generateTry(io.jocompiler.frontend.ast.stmt.TryStatement ts,
                             BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        emitter.markLine(ts.position().line());
        BytecodeEmitter.Label start = emitter.newLabel();
        BytecodeEmitter.Label end = emitter.newLabel();
        BytecodeEmitter.Label afterCatch = emitter.newLabel();

        PendingTry pending = new PendingTry();
        pending.emitter = emitter;
        pending.start = start;
        pending.end = end;

        emitter.bindStatement(start);
        Frame tryEntry = emitter.currentFrame();
        // locals alive at entry: the try body may declare new ones on shadow
        // maps we cannot see; remember the entry map to invalidate them all
        java.util.Map<String, Integer> entryLocals = new HashMap<>(localSlots);
        int slotsAtEntry = localSlots.values().stream().max(Integer::compare).orElse(0);
        generateStatement(ts.tryBody(), emitter, localSlots);
        // try-body locals die at the try exit: every path to afterCatch must
        // agree on their slots being dead (top) or the verifier rejects the
        // merge with the catch paths
        java.util.Set<String> entryNames = new java.util.HashSet<>(entryLocals.keySet());
        for (var entry2 : localSlots.entrySet()) {
            if (!entryNames.contains(entry2.getKey())) {
                emitter.invalidateLocal(entry2.getValue());
            }
        }
        // the try body declares locals on shadow maps invisible here: any
        // slot above the entry ceiling is a try-body local and dies now
        int entryCeiling = 0;
        for (int s : entryLocals.values()) {
            if (s > entryCeiling) {
                entryCeiling = s;
            }
        }
        for (int s = entryCeiling + 1; s <= emitter.highestDeclaredSlot(); s++) {
            emitter.invalidateLocal(s);
        }
        Frame tryExit = emitter.currentFrame();
        boolean tryFallsThrough = statementCanCompleteNormally(ts.tryBody());
        emitter.bindStatement(end);
        if (tryFallsThrough) {
            emitter.emitGoto(afterCatch, "try done");
        }

        // handlers: one per catch clause. Handlers enter with the locals of
        // the try body start (any point of the range must be compatible).
        Map<String, Integer> catchSlots = new HashMap<>(localSlots);
        for (var c : ts.catches()) {
            BytecodeEmitter.Label handler = emitter.newLabel();
            emitter.bindExceptionHandler(handler, caughtTypeOf(c), tryEntry);
            // the exception reference arrives on the operand stack: store it
            // above every slot the try body may have used (its shadow map is
            // not visible here) so the handler frame never conflicts with a
            // try-body local of the same slot
            String caught = caughtTypeOf(c);
            int slot = slotCeiling + 1;
            slotCeiling = slot;
            catchSlots.put(c.variableName(), slot);
            emitter.declareLocal(slot, caught);
            emitter.emitStoreLocal(slot, caught);
            generateStatement(c.body(), emitter, catchSlots);
            // a catch body that returns/throws needs no join goto
            if (statementCanCompleteNormally(c.body())) {
                emitter.emitGoto(afterCatch, "catch done");
            }
            pending.handlers.add(handler);
            pending.catchTypes.add(caught);
        }

        if (ts.finallyBody() != null) {
            BytecodeEmitter.Label anyHandler = emitter.newLabel();
            // the any-handler covers the try range and the catch handlers
            emitter.bindExceptionHandler(anyHandler, "Ljava/lang/Throwable;", tryEntry);
            // exception on stack: run finally, then rethrow
            String caught = "Ljava/lang/Throwable;";
            int tmpSlot = allocateSlot(catchSlots, "$ex" + System.identityHashCode(ts), caught,
                    emitter);
            emitter.emitStoreLocal(tmpSlot, caught);
            generateStatement(ts.finallyBody(), emitter, catchSlots);
            emitter.emitLoadLocal(tmpSlot, caught);
            emitter.emitAthrow();
            // register after pcs are final: handled in resolveExceptionEntries
            pendingTries.add(pending);
            // we need the anyHandler in the pending structure too
            pending.handlers.add(anyHandler);
            pending.catchTypes.add(null); // catch-all
            // normal-exit finally AFTER every handler: control jumps over
            // the handlers to it, so nothing falls linearly into a handler.
            // When NO path can reach it (body and catches all return or
            // throw), it is dead code that would fall into whatever
            // follows — skip it entirely (javac does the same).
            boolean reachable = tryFallsThrough || ts.catches().stream()
                    .anyMatch(c -> statementCanCompleteNormally(c.body()));
            if (reachable) {
                emitter.adoptLocals(tryExit);
                emitter.bindStatement(afterCatch);
                generateStatement(ts.finallyBody(), emitter, localSlots);
            }
        } else {
            emitter.adoptLocals(tryExit);
            // afterCatch needs a frame only when some path jumps to it
            if (tryFallsThrough || ts.catches().stream()
                    .anyMatch(c -> statementCanCompleteNormally(c.body()))) {
                emitter.bindStatement(afterCatch);
            }
            pendingTries.add(pending);
        }
    }

    /** Internal name of the caught exception type. */
    private String caughtTypeOf(io.jocompiler.frontend.ast.stmt.TryStatement.CatchClause c) {
        String name = c.exceptionType().name();
        if (name == null) {
            return "java/lang/Throwable";
        }
        if (name.contains(".")) {
            return name.replace('.', '/');
        }
        return "java/lang/" + name;
    }

    /** Resolves pending exception entries after assembly (pcs are final). */
    private void resolveExceptionEntries() {
        for (PendingTry pending : pendingTries) {
            BytecodeEmitter emitter = pending.emitter;
            int startPc = emitter.pcOf(pending.start);
            int endPc;
            if (pending.endPc == -2) {
                // range ends at the first handler pc (body never fell
                // through; no goto was emitted)
                endPc = emitter.pcOf(pending.handlers.get(0));
            } else {
                endPc = emitter.pcOf(pending.end);
            }
            for (int i = 0; i < pending.handlers.size(); i++) {
                int handlerPc = emitter.pcOf(pending.handlers.get(i));
                if (Boolean.getBoolean("jo.debug.frames")) {
                    System.err.println("xtable " + startPc + " " + endPc + " " + handlerPc
                            + " " + pending.catchTypes.get(i));
                }
                emitter.addExceptionEntry(startPc, endPc, handlerPc, pending.catchTypes.get(i));
            }
        }
        pendingTries.clear();
    }

    /** foreach over arrays: index local, length bound, element store, body. */
    /** Allocates an array of {@code elementDescriptor} (top count pushed). */
    private void emitAllocateArrayOf(String elementDescriptor, BytecodeEmitter emitter) {
        if (elementDescriptor.startsWith("L") || elementDescriptor.startsWith("[")) {
            String internal = elementDescriptor.startsWith("L")
                    ? elementDescriptor.substring(1, elementDescriptor.length() - 1)
                    : elementDescriptor;
            emitter.emitANewArray(internal);
        } else {
            emitter.emitNewArray(elementDescriptor);
        }
    }

    /** Lowers {@code new T[d0][d1]...}: recursive nested allocation. */
    private void generateNewArray(io.jocompiler.frontend.ast.expr.NewArrayExpression na,
                                   BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        String arrayDescriptor = typeOf(na).descriptor();
        boolean hasEmpty = na.dimensions().stream().anyMatch(java.util.Objects::isNull);
        if (hasEmpty) {
            // new T[n][][]: allocate ONLY the leading explicit dims; the
            // trailing empty levels stay null (JLS jagged creation)
            int explicitCount = 0;
            for (io.jocompiler.frontend.ast.Expression d : na.dimensions()) {
                if (d == null) {
                    break;
                }
                explicitCount++;
            }
            if (explicitCount == 0) {
                internalError("new T[]{} needs an initializer", na.position());
                return;
            }
            // element descriptor of the explicit part: the array's overall
            // type with one '[' removed per trailing empty level
            int trailing = na.dimensions().size() - explicitCount;
            String elementDescriptor = arrayDescriptor;
            for (int i = 0; i < trailing; i++) {
                elementDescriptor = elementDescriptor.substring(1);
            }
            // emit: dim0, anewarray<row-element>, [dim1, anewarray<...>...]
            java.util.List<io.jocompiler.frontend.ast.Expression> dims =
                    na.dimensions().subList(0, explicitCount);
            String currentRow = arrayDescriptor;
            generateExpression(dims.get(0), emitter, localSlots);
            String firstElement = currentRow.substring(1);
            emitAllocateArrayOf(firstElement, emitter);
            for (int lv = 1; lv < explicitCount; lv++) {
                // rows: loop filling like the multi-dim path
                int arraySlot = emitter.freshTempSlot();
                emitter.emitStoreLocal(arraySlot, currentRow);
                int indexSlot = emitter.freshTempSlot();
                emitter.emitIntConstant(0);
                emitter.emitStoreLocal(indexSlot, "I");
                BytecodeEmitter.Label loopStart = emitter.newLabel();
                BytecodeEmitter.Label loopEnd = emitter.newLabel();
                emitter.bindStatement(loopStart);
                emitter.emitLoadLocal(indexSlot, "I");
                emitter.emitLoadLocal(arraySlot, currentRow);
                emitter.emitArrayLength();
                emitter.emitBranch(0xa2, loopEnd, 2, "i >= rows");
                emitter.emitLoadLocal(arraySlot, currentRow);
                emitter.emitLoadLocal(indexSlot, "I");
                currentRow = currentRow.substring(1);
                String innerElement = currentRow.substring(1);
                generateExpression(dims.get(lv), emitter, localSlots);
                emitAllocateArrayOf(innerElement, emitter);
                emitter.emitArrayStore(currentRow);
                emitter.emitIinc(indexSlot, 1);
                emitter.emitGoto(loopStart, "loop");
                emitter.bindStatement(loopEnd);
                emitter.emitLoadLocal(arraySlot, currentRow);
            }
            return;
        }
        if (na.dimensions().size() == 1) {
            generateExpression(na.dimensions().get(0), emitter, localSlots);
            String element = arrayDescriptor.substring(1);
            if (element.startsWith("L") || element.startsWith("[")) {
                String internal = element.startsWith("L")
                        ? element.substring(1, element.length() - 1) : element;
                emitter.emitANewArray(internal);
            } else {
                emitter.emitNewArray(element);
            }
            return;
        }
        String rowType = arrayDescriptor.substring(1);
        generateExpression(na.dimensions().get(0), emitter, localSlots);
        String internal = rowType.startsWith("L")
                ? rowType.substring(1, rowType.length() - 1) : rowType;
        emitter.emitANewArray(internal);
        int outerSlot = emitter.freshTempSlot();
        emitter.emitStoreLocal(outerSlot, arrayDescriptor);
        int indexSlot = emitter.freshTempSlot();
        emitter.emitIntConstant(0);
        emitter.emitStoreLocal(indexSlot, "I");
        BytecodeEmitter.Label loopStart = emitter.newLabel();
        BytecodeEmitter.Label loopEnd = emitter.newLabel();
        emitter.bindStatement(loopStart);
        emitter.emitLoadLocal(indexSlot, "I");
        emitter.emitLoadLocal(outerSlot, arrayDescriptor);
        emitter.emitArrayLength();
        emitter.emitBranch(0xa2, loopEnd, 2, "i >= rows");
        emitter.emitLoadLocal(outerSlot, arrayDescriptor);
        emitter.emitLoadLocal(indexSlot, "I");
        generateInnerArray(na, 1, rowType, emitter, localSlots);
        emitter.emitArrayStore(rowType);
        emitter.emitIinc(indexSlot, 1);
        emitter.emitGoto(loopStart, "loop");
        emitter.bindStatement(loopEnd);
        emitter.emitLoadLocal(outerSlot, arrayDescriptor);
    }

    /** Inner allocation for {@code new T[..][dk]...} at dimension {@code k}. */
    private void generateInnerArray(
            io.jocompiler.frontend.ast.expr.NewArrayExpression na, int k,
            String currentType, BytecodeEmitter emitter,
            Map<String, Integer> localSlots) {
        generateExpression(na.dimensions().get(k), emitter, localSlots);
        String subType = currentType.substring(1);
        if (k == na.dimensions().size() - 1) {
            String internal = subType.startsWith("L")
                    ? subType.substring(1, subType.length() - 1) : subType;
            if (internal.startsWith("[") || internal.startsWith("L")) {
                emitter.emitANewArray(internal);
            } else {
                emitter.emitNewArray(subType);
            }
            return;
        }
        String internal = subType.startsWith("L")
                ? subType.substring(1, subType.length() - 1) : subType;
        emitter.emitANewArray(internal);
        int arraySlot = emitter.freshTempSlot();
        emitter.emitStoreLocal(arraySlot, currentType);
        int indexSlot = emitter.freshTempSlot();
        emitter.emitIntConstant(0);
        emitter.emitStoreLocal(indexSlot, "I");
        BytecodeEmitter.Label loopStart = emitter.newLabel();
        BytecodeEmitter.Label loopEnd = emitter.newLabel();
        emitter.bindStatement(loopStart);
        emitter.emitLoadLocal(indexSlot, "I");
        emitter.emitLoadLocal(arraySlot, currentType);
        emitter.emitArrayLength();
        emitter.emitBranch(0xa2, loopEnd, 2, "i >= rows");
        emitter.emitLoadLocal(arraySlot, currentType);
        emitter.emitLoadLocal(indexSlot, "I");
        generateInnerArray(na, k + 1, subType, emitter, localSlots);
        emitter.emitArrayStore(subType);
        emitter.emitIinc(indexSlot, 1);
        emitter.emitGoto(loopStart, "loop");
        emitter.bindStatement(loopEnd);
        emitter.emitLoadLocal(arraySlot, currentType);
    }

    /** Lowers {@code {e0, e1, ...}}: array allocation + element stores. */
    private void generateArrayInitializer(
            io.jocompiler.frontend.ast.expr.ArrayInitializerExpression ai,
            String arrayDescriptor, BytecodeEmitter emitter,
            Map<String, Integer> localSlots) {
        String element = arrayDescriptor != null && arrayDescriptor.startsWith("[")
                ? arrayDescriptor.substring(1) : "Ljava/lang/Object;";
        int size = ai.elements().size();
        emitter.emitIntConstant(size);
        if (element.startsWith("L") || element.startsWith("[")) {
            String internal = element.startsWith("L")
                    ? element.substring(1, element.length() - 1) : element;
            emitter.emitANewArray(internal);
        } else {
            emitter.emitNewArray(element);
        }
        for (int i = 0; i < size; i++) {
            io.jocompiler.frontend.ast.Expression elementExpr = ai.elements().get(i);
            emitter.emitDup();
            emitter.emitIntConstant(i);
            if (elementExpr instanceof io.jocompiler.frontend.ast.expr.ArrayInitializerExpression nested) {
                generateArrayInitializer(nested, element, emitter, localSlots);
            } else {
                generateExpression(elementExpr, emitter, localSlots);
                emitConversionTo(emitter, typeOf(elementExpr), element);
                // boxing: primitive element into a reference array
                // (Integer[] arr = {10, 20})
                if (element.startsWith("L") || element.startsWith("[")) {
                    if (Boolean.getBoolean("jo.debug.box")) {
                        System.err.println("initbox elem=" + element
                                + " arg=" + typeOf(elementExpr).descriptor());
                    }
                    emitBoxingIfNeeded(emitter, elementExpr,
                            "(" + element + ")V", 0);
                }
            }
            emitter.emitArrayStore(element);
        }
    }

    /** Lowers {@code for (T x : collection)} via the iterator protocol. */
    private void generateIterableForEach(io.jocompiler.frontend.ast.stmt.ForEachStatement fs,
                                           BytecodeEmitter emitter,
                                           Map<String, Integer> localSlots) {
        String collectionDescriptor = typeOf(fs.iterable()).descriptor();
        String varDescriptor = attribution.get(
                "iterableVar:" + System.identityHashCode(fs)).descriptor();
        String elementDescriptor = attribution.get(
                "iterableElement:" + System.identityHashCode(fs)) != null
                ? attribution.get("iterableElement:" + System.identityHashCode(fs)).descriptor()
                : "Ljava/lang/Object;";
        // coll.iterator()
        generateExpression(fs.iterable(), emitter, localSlots);
        emitter.emitInvokeInterface("java/util/Collection", "iterator",
                "()Ljava/util/Iterator;");
        int iteratorSlot = emitter.freshTempSlot();
        emitter.emitStoreLocal(iteratorSlot, "Ljava/util/Iterator;");
        // the loop variable slot
        int varSlot = allocateSlot(localSlots, fs.variableName(), varDescriptor, emitter);
        // pre-init the variable (frames see a defined value)
        emitter.emitAconstNull();
        emitter.emitStoreLocal(varSlot, varDescriptor);
        BytecodeEmitter.Label start = emitter.newLabel();
        BytecodeEmitter.Label end = emitter.newLabel();
        emitter.bindStatement(start);
        emitter.emitLoadLocal(iteratorSlot, "Ljava/util/Iterator;");
        emitter.emitInvokeInterface("java/util/Iterator", "hasNext", "()Z");
        emitter.emitBranch(0x99 /* ifeq */, end, 1, "no next");
        emitter.emitLoadLocal(iteratorSlot, "Ljava/util/Iterator;");
        emitter.emitInvokeInterface("java/util/Iterator", "next",
                "()Ljava/lang/Object;");
        // cast to the element type
        if (elementDescriptor.startsWith("L") && !elementDescriptor.equals("Ljava/lang/Object;")) {
            String internal = elementDescriptor.substring(1, elementDescriptor.length() - 1);
            emitter.emitCheckCast(internal);
        } else if (elementDescriptor.startsWith("[")) {
            emitter.emitCheckCast(elementDescriptor.substring(1));
        }
        emitter.emitStoreLocal(varSlot, varDescriptor);
        generateStatement(fs.body(), emitter, localSlots);
        emitter.emitGoto(start, "loop");
        emitter.bindStatement(end);
    }

    private void generateForEach(io.jocompiler.frontend.ast.stmt.ForEachStatement fs,
                                  BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        emitter.markLine(fs.position().line());
        // java.util.Collection iteration: the iterator() protocol
        if (attribution.get("iterableForeach:" + System.identityHashCode(fs)) != null) {
            generateIterableForEach(fs, emitter, localSlots);
            return;
        }
        String arrayDescriptor = typeOf(fs.iterable()).descriptor();
        String elementDescriptor = arrayDescriptor.substring(1);
        String idxKey = "$idx" + System.identityHashCode(fs);
        String arrKey = "$arr" + System.identityHashCode(fs);
        int indexSlot = allocateSlot(localSlots, idxKey, "I", emitter);
        int arraySlot = allocateSlot(localSlots, arrKey, arrayDescriptor, emitter);

        generateExpression(fs.iterable(), emitter, localSlots);
        emitter.emitStoreLocal(arraySlot, arrayDescriptor);
        emitter.emitIntConstant(0);
        emitter.emitStoreLocal(indexSlot, "I");
        // initialise the element variable so every frame at the loop end
        // sees a defined value (branch and goto paths must agree)
        int varSlotPre = allocateSlot(localSlots, fs.variableName(), elementDescriptor, emitter);
        if (elementDescriptor.startsWith("L") || elementDescriptor.startsWith("[")) {
            emitter.emitAconstNull();
        } else if (elementDescriptor.equals("J")) {
            emitter.emitLongConstant(0);
        } else if (elementDescriptor.equals("D")) {
            emitter.emitDoubleConstant(0);
        } else if (elementDescriptor.equals("F")) {
            emitter.emitFloatConstant(0);
        } else {
            emitter.emitIntConstant(0);
        }
        emitter.emitStoreLocal(varSlotPre, elementDescriptor);

        BytecodeEmitter.Label start = emitter.newLabel();
        BytecodeEmitter.Label update = emitter.newLabel();
        BytecodeEmitter.Label end = emitter.newLabel();
        emitter.bindStatement(start);
        emitter.emitLoadLocal(indexSlot, "I");
        emitter.emitLoadLocal(arraySlot, arrayDescriptor);
        emitter.emitArrayLength();
        emitter.emitBranch(0xa2 /* if_icmpge: idx >= len -> end */, end, 2, "if idx >= len");
        emitter.emitLoadLocal(arraySlot, arrayDescriptor);
        emitter.emitLoadLocal(indexSlot, "I");
        emitter.emitArrayLoad(elementDescriptor);
        // varSlotPre already reserved this name in localSlots: reuse it
        int varSlot = localSlots.get(fs.variableName());
        emitter.emitStoreLocal(varSlot, elementDescriptor);

        pushLoop(end, update);
        generateStatement(fs.body(), emitter, localSlots);
        loops.pop();

        emitter.bindStatement(update);
        emitter.emitIinc(indexSlot, 1);
        emitter.emitGoto(start, "loop");
        emitter.bindStatement(end);
        // recycle the temporaries so later statements reuse these slots
        localSlots.remove(idxKey);
        localSlots.remove(arrKey);
        localSlots.remove(fs.variableName());
    }

    /**
     * Boxes a primitive argument on the stack when the corresponding
     * parameter of the invoked constructor is the erased Object (Integer/
     * Long/... valueOf).
     */
    private void emitBoxingIfNeeded(BytecodeEmitter emitter, Expression arg,
                                     String ctorDescriptor, int argumentIndex) {
        String argDescriptor = typeOf(arg).descriptor();
        if (argDescriptor.length() != 1 || "VJ".contains(argDescriptor)) {
            if (argDescriptor.length() != 1) {
                return; // reference: no boxing
            }
        }
        // find the i-th parameter descriptor of the constructor
        String params = ctorDescriptor.substring(1, ctorDescriptor.indexOf(')'));
        java.util.List<String> descriptors = new java.util.ArrayList<>();
        int i = 0;
        while (i < params.length()) {
            char c = params.charAt(i);
            if (c == 'L') {
                int semi = params.indexOf(';', i);
                descriptors.add(params.substring(i, semi + 1));
                i = semi + 1;
            } else if (c == '[') {
                int j = i;
                while (j < params.length() && params.charAt(j) == '[') {
                    j++;
                }
                if (j < params.length() && params.charAt(j) == 'L') {
                    int semi = params.indexOf(';', j);
                    descriptors.add(params.substring(i, semi + 1));
                    i = semi + 1;
                } else {
                    descriptors.add(params.substring(i, j + 1));
                    i = j + 1;
                }
            } else {
                descriptors.add(params.substring(i, i + 1));
                i++;
            }
        }
        if (argumentIndex >= descriptors.size()) {
            return;
        }
        String paramDescriptor = descriptors.get(argumentIndex);
        if (paramDescriptor.length() == 1) {
            return; // primitive parameter: no boxing
        }
        String wrapper = wrapperOf(argDescriptor);
        if (wrapper == null) {
            return;
        }
        // the parameter must be the wrapper itself or one of its
        // supertypes (Object, Number): verify through the wrapper's name
        if (!paramDescriptor.equals("L" + wrapper + ";")
                && !paramDescriptor.equals("Ljava/lang/Object;")
                && !paramDescriptor.equals("Ljava/lang/Number;")) {
            return;
        }
        // valueOf(primitive) returns the wrapper type (Integer, Long, ...)
        String wrapperDescriptor = "L" + wrapper + ";";
        String valueOfDescriptor = "(" + argDescriptor + ")" + wrapperDescriptor;
        emitter.emitInvokeStatic(wrapper, "valueOf", valueOfDescriptor);
    }

    /** Wrapper class for a primitive descriptor, null for non-boxables. */
    private String wrapperOf(String primitiveDescriptor) {
        return switch (primitiveDescriptor) {
            case "I" -> "java/lang/Integer";
            case "J" -> "java/lang/Long";
            case "Z" -> "java/lang/Boolean";
            case "C" -> "java/lang/Character";
            case "B" -> "java/lang/Byte";
            case "S" -> "java/lang/Short";
            case "F" -> "java/lang/Float";
            case "D" -> "java/lang/Double";
            default -> null;
        };
    }

    /**
     * Switch expression lowering: comparison chain (int or enum selector);
     * the matched case evaluates its result expression, every path jumps
     * to end where the value sits on the operand stack.
     */
    private void generateSwitchExpression(io.jocompiler.frontend.ast.expr.SwitchExpression se,
                                         BytecodeEmitter emitter,
                                         Map<String, Integer> localSlots) {
        TypeDescriptor selectorType = typeOf(se.selector);
        TypeDescriptor resultType = typeOf(se);
        String resultDescriptor = resultType.descriptor();
        boolean enumSelector = selectorType.descriptor().startsWith("L");
        BytecodeEmitter.Label endLabel = emitter.newLabel();
        // selector in a temp local; each comparison re-reads it
        Map<String, Integer> switchSlots = new HashMap<>(localSlots);
        int selectorSlot = allocateSlot(switchSlots, "$swx" + System.identityHashCode(se),
                selectorType.descriptor(), emitter);
        generateExpression(se.selector, emitter, localSlots);
        emitter.emitStoreLocal(selectorSlot, selectorType.descriptor());

        boolean hasDefault = se.cases.stream().anyMatch(c -> c.isDefault);
        int caseCount = (int) se.cases.stream().filter(c -> !c.isDefault).count();
        int caseIndex = 0;
        for (var c : se.cases) {
            if (c.isDefault) {
                continue;
            }
            caseIndex++;
            boolean lastWithoutDefault = !hasDefault && caseIndex == caseCount;
            if (lastWithoutDefault) {
                // exhaustive switch without default: the last case is the
                // fall-through — no comparison, its value is the result
                generateExpression(c.result, emitter, localSlots);
                emitter.emitGoto(endLabel, "value ready");
                continue;
            }
            BytecodeEmitter.Label thisNext = emitter.newLabel();
            emitter.emitLoadLocal(selectorSlot, selectorType.descriptor());
            if (enumSelector) {
                String enumInternal = selectorType.internalClassName();
                String constantName = enumConstantNameOf(c.constant);
                emitter.emitGetStatic(enumInternal, constantName, "L" + enumInternal + ";");
                emitter.emitBranch(0xa6 /* if_acmpne */, thisNext, 2, "if not this case");
            } else {
                // int selector: constant must be an int literal
                int constantValue = intConstantOf(c.constant);
                emitter.emitIntConstant(constantValue);
                emitter.emitBranch(0xa0 /* if_icmpne */, thisNext, 2,
                        "if not this case");
            }
            // result expression then jump to end
            generateExpression(c.result, emitter, localSlots);
            emitter.emitGoto(endLabel, "value ready");
            emitter.bind(thisNext);
        }
        // default: its result expression
        for (var c : se.cases) {
            if (c.isDefault) {
                generateExpression(c.result, emitter, localSlots);
                break;
            }
        }
        emitter.bind(endLabel);
        // the value may be narrower than the expression's type: widen
        emitConversionTo(emitter, resultType, resultDescriptor);
        // the selector temp is dead: its slot will be reused (locals of the
        // enclosing method, catch variables...) and must not leak its type
        emitter.invalidateLocal(selectorSlot);
    }

    /** Int constant of a case label (int literal or char). */
    private int intConstantOf(Expression constant) {
        if (constant instanceof io.jocompiler.frontend.ast.expr.IntLiteral lit) {
            return lit.value();
        }
        internalError("int switch case must be an int literal", constant.position());
        return 0;
    }

    /** Name of an enum case constant of a switch expression. */
    private String enumConstantNameOf(Expression constant) {
        if (constant instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression id) {
            return id.name();
        }
        if (constant instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa) {
            return fa.name();
        }
        internalError("enum case must be a constant name", constant.position());
        return "<error>";
    }

    /** Internal name of the own class if the named static field exists. */
    private String resolveSelfStaticField(String fieldName, String fieldDescriptor) {
        // the own class's static fields are compiled in this same unit
        return internalClassName;
    }

    /** Puts a static field of the own class. */
    private void emitStoreStaticValue(io.jocompiler.backend.classfile.BytecodeEmitter emitter,
                                       String owner, String name, String descriptor) {
        emitter.emitPutStatic(owner, name, descriptor);
    }

    /** Slot of the pattern binding of an if condition, -1 when none. */
    private int patternBindingSlotOf(Expression condition) {
        if (condition instanceof io.jocompiler.frontend.ast.expr.InstanceOfExpression io
                && io.bindingName() != null) {
            TypeDescriptor slotDescriptor = attribution.get(
                    "patternSlot:" + System.identityHashCode(io));
            if (slotDescriptor != null) {
                return Integer.parseInt(slotDescriptor.descriptor());
            }
        }
        return -1;
    }

    /** Binding name of an if condition's pattern, null when none. */
    private String patternBindingNameOf(Expression condition) {
        if (condition instanceof io.jocompiler.frontend.ast.expr.InstanceOfExpression io
                && io.bindingName() != null) {
            return io.bindingName();
        }
        return null;
    }

    /** Internal name of an instanceof tested type. */
    private String testedTypeInternal(io.jocompiler.frontend.ast.expr.InstanceOfExpression io) {
        String name = io.type().name();
        if (name.contains(".")) {
            return name.replace('.', '/');
        }
        // a class of this batch keeps its unqualified internal name
        if (currentUnit != null) {
            for (io.jocompiler.frontend.ast.ClassDeclaration type : currentUnit.types()) {
                if (type.name().equals(name)) {
                    return currentUnit.packageName().isEmpty()
                            ? name
                            : currentUnit.packageName().replace('.', '/') + "/" + name;
                }
            }
        }
        return "java/lang/" + name;
    }

    /** Internal name of the class being instantiated. */
    private String newObjectInternalName(io.jocompiler.frontend.ast.expr.NewObjectExpression news) {
        TypeDescriptor t = typeOf(news);
        return t.internalClassName() != null ? t.internalClassName() : news.typeName().replace('.', '/');
    }

    /** Descriptor of the resolved constructor of a new-expression. */
    private String newCtorDescriptor(io.jocompiler.frontend.ast.expr.NewObjectExpression news) {
        TypeDescriptor d = attribution.get("newCtor:" + System.identityHashCode(news));
        return d != null ? d.descriptor() : "()V";
    }

    /** Emits a plain assignment to an identifier or field. */
    private void generateAssignment(Expression target, Expression value,
                                    String extraOperator, BytecodeEmitter emitter,
                                    Map<String, Integer> localSlots) {
        // static field through a class qualifier: Counter.instances = v
        if (target instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression sfa
                && sfa.receiver() instanceof IdentifierExpression rid
                && !localSlots.containsKey(rid.name())) {
            String owner = resolveOwner(sfa.receiver());
            generateExpression(value, emitter, localSlots);
            emitConversionTo(emitter, typeOf(value), typeOf(target).descriptor());
            emitter.emitPutStatic(owner, sfa.name(), typeOf(target).descriptor());
            emitter.emitGetStatic(owner, sfa.name(), typeOf(target).descriptor());
            return;
        }
        // this.value = expr (field access target): receiver, value, putfield
        if (target instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa
                && !(fa.receiver() instanceof IdentifierExpression rid
                     && !localSlots.containsKey(rid.name()))) {
            generateExpression(fa.receiver(), emitter, localSlots);
            generateExpression(value, emitter, localSlots);
            emitConversionTo(emitter, typeOf(value), typeOf(target).descriptor());
            String owner = resolveOwner(fa.receiver());
            emitter.emitPutField(owner, fa.name(), typeOf(target).descriptor());
            // as an expression, an assignment has the assigned value
            generateExpression(target, emitter, localSlots);
            return;
        }
        // array[index] = value: array, index, value, store
        if (target instanceof io.jocompiler.frontend.ast.expr.ArrayAccessExpression aa) {
            String element = typeOf(target).descriptor();
            generateExpression(aa.array(), emitter, localSlots);
            generateExpression(aa.index(), emitter, localSlots);
            generateExpression(value, emitter, localSlots);
            emitConversionTo(emitter, typeOf(value), element);
            emitter.emitArrayStore(element);
            // assignment value for expression contexts
            generateExpression(target, emitter, localSlots);
            return;
        }
        if (target instanceof IdentifierExpression id) {
            Integer slot = localSlots.get(id.name());
            if (slot != null) {
                generateExpression(value, emitter, localSlots);
                emitConversionTo(emitter, typeOf(value), typeOf(target).descriptor());
                emitter.emitStoreLocal(slot, typeOf(target).descriptor());
                return;
            }
            // static field of the own class: putstatic (Counter.n = v)
            boolean staticSelfField = attribution.get(
                    "staticField:" + System.identityHashCode(id)) != null;
            if (staticSelfField) {
                generateExpression(value, emitter, localSlots);
                emitConversionTo(emitter, typeOf(value), typeOf(target).descriptor());
                emitter.emitPutStatic(internalClassName, id.name(),
                        typeOf(target).descriptor());
                return;
            }
            boolean implicitThisField = attribution.get(
                    "implicitThis:" + System.identityHashCode(id)) != null;
            if (implicitThisField) {
                // this first, then the value, then putfield; the assignment
                // as an expression re-reads the field (javac-style)
                emitter.emitLoadLocal(0, "L" + internalClassName + ";");
                generateExpression(value, emitter, localSlots);
                emitConversionTo(emitter, typeOf(value), typeOf(target).descriptor());
                emitter.emitPutField(internalClassName, id.name(), typeOf(target).descriptor());
                emitter.emitLoadLocal(0, "L" + internalClassName + ";");
                emitter.emitGetField(internalClassName, id.name(), typeOf(target).descriptor());
                return;
            }
            internalError("assignment to unknown variable '" + id.name() + "'",
                    target.position());
            return;
        }
        internalError("assignment target " + target.getClass().getSimpleName()
                + " is not implemented in the M3 generator",
                target.position());
    }

    private void generateCompoundAssignment(CompoundAssignmentExpression assign,
                                             BytecodeEmitter emitter,
                                             Map<String, Integer> localSlots) {
        if (!(assign.target() instanceof IdentifierExpression id)) {
            internalError("compound assignment target must be a variable in M3",
                    assign.position());
            return;
        }
        Integer slot = localSlots.get(id.name());
        if (slot == null) {
            // implicit this.field += value
            boolean implicitThisField = attribution.get(
                    "implicitThis:" + System.identityHashCode(id)) != null;
            if (implicitThisField) {
                String fieldDescriptor = typeOf(assign.target()).descriptor();
                emitter.emitLoadLocal(0, "L" + internalClassName + ";");
                emitter.emitGetField(internalClassName, id.name(), fieldDescriptor);
                generateExpression(assign.value(), emitter, localSlots);
                emitConversionTo(emitter, typeOf(assign.value()), fieldDescriptor);
                emitBinaryOperation(emitter, assign.operator(), fieldDescriptor);
                emitter.emitPutField(internalClassName, id.name(), fieldDescriptor);
                return;
            }
            internalError("compound assignment to unknown variable '" + id.name() + "'",
                    assign.position());
            return;
        }
        String targetDescriptor = typeOf(assign.target()).descriptor();
        // iinc fast path for int ++/-- style compound with constant
        if (assign.operator() == CompoundAssignmentExpression.Operator.PLUS
                && assign.value() instanceof IntLiteral lit && targetDescriptor.equals("I")) {
            emitter.emitIinc(slot, lit.value());
            return;
        }
        if (assign.operator() == CompoundAssignmentExpression.Operator.MINUS
                && assign.value() instanceof IntLiteral lit && targetDescriptor.equals("I")) {
            emitter.emitIinc(slot, -lit.value());
            return;
        }
        emitter.emitLoadLocal(slot, targetDescriptor);
        generateExpression(assign.value(), emitter, localSlots);
        emitConversionTo(emitter, typeOf(assign.value()), targetDescriptor);
        emitBinaryOperation(emitter, assign.operator(), targetDescriptor);
        emitter.emitStoreLocal(slot, targetDescriptor);
    }

    private void generateUnary(UnaryExpression unary, BytecodeEmitter emitter,
                               Map<String, Integer> localSlots) {
        switch (unary.operator()) {
            case NOT -> {
                generateExpression(unary.operand(), emitter, localSlots);
                emitBranchFalseInPlace(emitter);
            }
            case MINUS -> {
                generateExpression(unary.operand(), emitter, localSlots);
                // negation is a UNARY opcode (pop 1, push 1): ineg/lneg/fneg/dneg
                String result = typeOf(unary).descriptor();
                int opcode = switch (result.charAt(0)) {
                    case 'J' -> 0x75;
                    case 'F' -> 0x76;
                    case 'D' -> 0x77;
                    default -> 0x74;
                };
                emitter.emitNegation(opcode, result);
            }
            case PLUS -> generateExpression(unary.operand(), emitter, localSlots);
            case BIT_NOT -> {
                generateExpression(unary.operand(), emitter, localSlots);
                // ~x = -x - 1 (negation is unary, then subtract 1)
                String d = typeOf(unary).descriptor();
                int negOpcode = switch (d.charAt(0)) {
                    case 'J' -> 0x75;
                    default -> 0x74;
                };
                emitter.emitNegation(negOpcode, d);
                emitter.emitIntConstant(1);
                emitConversionTo(emitter, TypeDescriptor.INT, d);
                emitter.emitArithmetic(0x64, 0x65, 0x66, 0x67, d);
            }
            case PREFIX_INCREMENT, PREFIX_DECREMENT -> {
                if (!(unary.operand() instanceof IdentifierExpression id)) {
                    internalError("++/-- requires a variable", unary.position());
                    return;
                }
                Integer slot = localSlots.get(id.name());
                String d = typeOf(unary.operand()).descriptor();
                int delta = unary.operator() == UnaryExpression.Operator.PREFIX_INCREMENT ? 1 : -1;
                if (slot == null) {
                    // static field of the own class: getstatic, add, putstatic
                    String field = resolveSelfStaticField(id.name(), d);
                    if (field != null) {
                        emitter.emitGetStatic(field, id.name(), d);
                        emitter.emitIntConstant(delta);
                        emitConversionTo(emitter, TypeDescriptor.INT, d);
                        emitter.emitArithmetic(0x60, 0x61, 0x62, 0x63, d);
                        emitter.emitPutStatic(field, id.name(), d);
                        // prefix leaves the NEW value: reload
                        emitter.emitGetStatic(field, id.name(), d);
                    } else {
                        internalError("++/-- to unknown variable", unary.position());
                    }
                    return;
                }
                if (d.equals("I")) {
                    emitter.emitIinc(slot, delta);
                    // prefix leaves the NEW value on the stack
                    emitter.emitLoadLocal(slot, d);
                } else {
                    emitter.emitLoadLocal(slot, d);
                    emitter.emitIntConstant(delta);
                    emitConversionTo(emitter, TypeDescriptor.INT, d);
                    emitter.emitArithmetic(0x60, 0x61, 0x62, 0x63, d);
                    emitter.emitStoreLocal(slot, d);
                    // prefix leaves the NEW value on the stack
                    emitter.emitLoadLocal(slot, d);
                }
            }
            case POSTFIX_INCREMENT, POSTFIX_DECREMENT -> {
                if (!(unary.operand() instanceof IdentifierExpression id)) {
                    internalError("++/-- requires a variable", unary.position());
                    return;
                }
                Integer slot = localSlots.get(id.name());
                if (slot == null) {
                    internalError("++/-- to unknown variable", unary.position());
                    return;
                }
                String d = typeOf(unary.operand()).descriptor();
                int delta = unary.operator() == UnaryExpression.Operator.POSTFIX_INCREMENT ? 1 : -1;
                if (d.equals("I")) {
                    // postfix must leave the OLD value on the stack
                    emitter.emitLoadLocal(slot, d);
                    emitter.emitIinc(slot, delta);
                } else {
                    // long etc: old value stays; new stored
                    emitter.emitLoadLocal(slot, d);
                    emitter.emitLoadLocal(slot, d);
                    emitter.emitIntConstant(delta);
                    emitConversionTo(emitter, TypeDescriptor.INT, d);
                    emitter.emitArithmetic(0x60, 0x61, 0x62, 0x63, d);
                    emitter.emitStoreLocal(slot, d);
                }
            }
        }
    }

    private void generateBinary(BinaryExpression bin, BytecodeEmitter emitter,
                                Map<String, Integer> localSlots) {
        // short-circuit logical operators
        if (bin.operator() == BinaryExpression.Operator.LOGICAL_AND
                || bin.operator() == BinaryExpression.Operator.LOGICAL_OR) {
            BytecodeEmitter.Label shortCircuit = emitter.newLabel();
            BytecodeEmitter.Label end = emitter.newLabel();
            generateExpression(bin.left(), emitter, localSlots);
            if (bin.operator() == BinaryExpression.Operator.LOGICAL_AND) {
                // false short-circuits
                emitter.emitBranch(0x99 /* ifeq */, shortCircuit, 1, "if false -> short");
            } else {
                // true short-circuits
                emitter.emitBranch(0x9a /* ifne */, shortCircuit, 1, "if true -> short");
            }
            generateExpression(bin.right(), emitter, localSlots);
            emitter.emitGoto(end, "goto end");
            emitter.bind(shortCircuit);
            emitter.emitIntConstant(bin.operator() == BinaryExpression.Operator.LOGICAL_AND ? 0 : 1);
            emitter.bind(end);
            return;
        }
        if (bin.operator() == BinaryExpression.Operator.INSTANCEOF) {
            internalError("instanceof lowering arrives in M3", bin.position());
            return;
        }
        // string concatenation: dedicated path (operands generated once)
        if (bin.operator() == BinaryExpression.Operator.PLUS
                && (isStringType(typeOf(bin.left())) || isStringType(typeOf(bin.right())))) {
            generateStringConcat(bin, emitter, localSlots);
            return;
        }
        if (isComparison(bin.operator())) {
            generateComparison(bin, emitter, localSlots);
            return;
        }
        // arithmetic / bitwise / shift: operands then operation
        String promotion = promotionTypeOf(bin);
        generateExpression(bin.left(), emitter, localSlots);
        unboxMarkedOperand(emitter, bin.left());
        emitConversionTo(emitter, unboxedTypeOf(bin.left(), typeOf(bin.left())), promotion);
        generateExpression(bin.right(), emitter, localSlots);
        unboxMarkedOperand(emitter, bin.right());
        if (!isShiftOperator(bin.operator())) {
            emitConversionTo(emitter, unboxedTypeOf(bin.right(), typeOf(bin.right())), promotion);
        }
        emitBinaryOperation(emitter, bin.operator(), promotion);
    }

    private boolean isStringType(TypeDescriptor type) {
        return type != null && "Ljava/lang/String;".equals(type.descriptor());
    }

    /** String concatenation: StringBuilder chain (M2: locals as operands). */
    private void generateStringConcat(BinaryExpression bin, BytecodeEmitter emitter,
                                      Map<String, Integer> localSlots) {
        // JLS 15.28 constant folding: literal + literal folds to one ldc
        String folded = foldStringConstant(bin);
        if (folded != null) {
            emitter.emitLdcString(folded);
            return;
        }
        emitter.emitNewStringBuilder();
        // left side
        if (isStringType(typeOf(bin.left()))) {
            generateExpression(bin.left(), emitter, localSlots);
        } else {
            // non-string left: value_of style — M2 handles int/long/etc. via
            // StringBuilder.append overloads resolved at generation time
            generateExpression(bin.left(), emitter, localSlots);
        }
        emitter.emitInvokeVirtual("java/lang/StringBuilder", "append",
                appendDescriptorOf(bin.left()));
        generateExpression(bin.right(), emitter, localSlots);
        emitter.emitInvokeVirtual("java/lang/StringBuilder", "append",
                appendDescriptorOf(bin.right()));
        emitter.emitInvokeVirtual("java/lang/StringBuilder", "toString",
                "()Ljava/lang/String;");
    }

    /** Folds literal-only string concatenations (JLS 15.28), null if not. */
    private String foldStringConstant(Expression expr) {
        if (expr instanceof io.jocompiler.frontend.ast.expr.StringLiteral lit) {
            return lit.value();
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.BinaryExpression bin
                && bin.operator() == BinaryExpression.Operator.PLUS
                && isStringType(typeOf(bin))) {
            String left = foldStringConstant(bin.left());
            String right = foldStringConstant(bin.right());
            if (left != null && right != null) {
                return left + right;
            }
            return null;
        }
        return null;
    }

    /** Descriptor of StringBuilder.append for the operand's type. */
    private String appendDescriptorOf(Expression operand) {
        String d = typeOf(operand).descriptor();
        return "(" + d + ")Ljava/lang/StringBuilder;";
    }

    /**
     * Lowers a boolean expression in branch context: emits code that leaves
     * the decision to conditional jumps instead of materialising 0/1, so
     * branch targets have a clean (empty) operand stack.
     */
    private void generateCondition(Expression condition, BytecodeEmitter.Label falseTarget,
                                   BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        // instanceof pattern in condition context: slot pre-nulled so every
        // branch frame sees it defined; operand, dup, instanceof, ifeq
        // false; checkcast, astore binding
        if (condition instanceof io.jocompiler.frontend.ast.expr.InstanceOfExpression io
                && io.bindingName() != null) {
            String tested = testedTypeInternal(io);
            String patternSlotValue = attribution.get(
                    "patternSlot:" + System.identityHashCode(io)).descriptor();
            int slot = Integer.parseInt(patternSlotValue);
            // pattern on a variable (M6 subset). The binding slot is
            // pre-nulled with the binding type so every branch frame sees
            // it defined (null is assignable to the binding type).
            emitter.emit(0x01, "aconst_null");
            emitter.pushRaw(1);
            emitter.emitStoreLocal(slot, "L" + tested + ";");
            // test
            generateExpression(io.operand(), emitter, localSlots);
            emitter.emitInstanceof(tested);
            emitter.emitBranch(0x99 /* ifeq */, falseTarget, 1, "if not instance -> false");
            // then-path: reload the operand, cast and store the binding
            generateExpression(io.operand(), emitter, localSlots);
            emitter.emitCheckCast(tested);
            emitter.emitStoreLocal(slot, "L" + tested + ";");
            // the binding name resolves to this slot inside the then-branch
            localSlots.put(io.bindingName(), slot);
            return;
        }
        if (condition instanceof BinaryExpression bin && isComparison(bin.operator())) {
            // reference equality (== / !=): if_acmp* on the raw references
            TypeDescriptor leftType = typeOf(bin.left());
            TypeDescriptor rightType = typeOf(bin.right());
            boolean refCompare = leftType != null && rightType != null
                    && leftType.isReference() && rightType.isReference()
                    && (bin.operator() == BinaryExpression.Operator.EQ
                        || bin.operator() == BinaryExpression.Operator.NE);
            if (refCompare) {
                generateExpression(bin.left(), emitter, localSlots);
                generateExpression(bin.right(), emitter, localSlots);
                int opcode = bin.operator() == BinaryExpression.Operator.EQ
                        ? 0xa6 /* if_acmpne to false */ : 0xa5 /* if_acmpeq to false */;
                emitter.emitBranch(opcode, falseTarget, 2, "if_acmp false");
                return;
            }
            // direct comparison: operands then if_icmp<op> to falseTarget
            String promotion = promotionTypeOf(bin);
            generateExpression(bin.left(), emitter, localSlots);
            emitConversionTo(emitter, typeOf(bin.left()), promotion);
            generateExpression(bin.right(), emitter, localSlots);
            emitConversionTo(emitter, typeOf(bin.right()), promotion);
            int falseOpcode = intComparisonOpcode(negate(bin.operator()));
            switch (promotion) {
                case "J" -> {
                    emitter.emitCompare(0x94, "J");
                    emitter.emitBranch(comparisonOpcode(negate(bin.operator())), falseTarget, 1,
                            "lcmp if false");
                }
                case "F" -> {
                    emitter.emitCompare(0x95, "F");
                    emitter.emitBranch(comparisonOpcode(negate(bin.operator())), falseTarget, 1,
                            "fcmpl if false");
                }
                case "D" -> {
                    emitter.emitCompare(0x97, "D");
                    emitter.emitBranch(comparisonOpcode(negate(bin.operator())), falseTarget, 1,
                            "dcmpl if false");
                }
                default -> {
                    emitter.emitBranch(falseOpcode, falseTarget, 2, "if_icmp false");
                }
            }
            return;
        }
        if (condition instanceof BinaryExpression bin
                && (bin.operator() == BinaryExpression.Operator.LOGICAL_AND
                    || bin.operator() == BinaryExpression.Operator.LOGICAL_OR)) {
            // short-circuit in branch context: jump to falseTarget directly
            
            BytecodeEmitter.Label end = emitter.newLabel();
            if (bin.operator() == BinaryExpression.Operator.LOGICAL_AND) {
                generateCondition(bin.left(), falseTarget, emitter, localSlots);
                generateCondition(bin.right(), falseTarget, emitter, localSlots);
            } else {
                // a || b: if a true -> fall through (true), else evaluate b
                BytecodeEmitter.Label evaluateRight = emitter.newLabel();
                generateBranchTrue(bin.left(), evaluateRight, emitter, localSlots);
                generateCondition(bin.right(), falseTarget, emitter, localSlots);
                emitter.emitGoto(end, "and-done");
                emitter.bind(evaluateRight);
                emitter.emitGoto(end, "or-true");
                emitter.bind(end);
            }
            return;
        }
        if (condition instanceof UnaryExpression unary
                && unary.operator() == UnaryExpression.Operator.NOT) {
            // !x in branch context: swap the target sense
            generateConditionTrue(unary.operand(), falseTarget, emitter, localSlots);
            return;
        }
        // general expression: evaluate and branch on the boolean value
        generateExpression(condition, emitter, localSlots);
        emitter.emitBranch(0x99 /* ifeq */, falseTarget, 1, "if false");
    }

    /** Branches to {@code trueTarget} when the condition evaluates to true. */
    private void generateBranchTrue(Expression condition, BytecodeEmitter.Label trueTarget,
                                    BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        // condition == true equivalent: negate comparison against the target
        BytecodeEmitter.Label skip = emitter.newLabel();
        generateCondition(condition, skip, emitter, localSlots);
        emitter.emitGoto(trueTarget, "true");
        emitter.bind(skip);
    }

    /** Like {@link #generateCondition} but branches when the operand is true. */
    private void generateConditionTrue(Expression condition, BytecodeEmitter.Label trueTarget,
                                        BytecodeEmitter emitter, Map<String, Integer> localSlots) {
        if (condition instanceof BinaryExpression bin && isComparison(bin.operator())) {
            String promotion = promotionTypeOf(bin);
            generateExpression(bin.left(), emitter, localSlots);
            emitConversionTo(emitter, typeOf(bin.left()), promotion);
            generateExpression(bin.right(), emitter, localSlots);
            emitConversionTo(emitter, typeOf(bin.right()), promotion);
            switch (promotion) {
                case "J" -> {
                    emitter.emitCompare(0x94, "J");
                    emitter.emitBranch(comparisonOpcode(bin.operator()), trueTarget, 1,
                            "lcmp if true");
                }
                case "F" -> {
                    emitter.emitCompare(0x95, "F");
                    emitter.emitBranch(comparisonOpcode(bin.operator()), trueTarget, 1,
                            "fcmpl if true");
                }
                case "D" -> {
                    emitter.emitCompare(0x97, "D");
                    emitter.emitBranch(comparisonOpcode(bin.operator()), trueTarget, 1,
                            "dcmpl if true");
                }
                default -> emitter.emitBranch(intComparisonOpcode(bin.operator()), trueTarget, 2,
                        "if_icmp true");
            }
            return;
        }
        generateExpression(condition, emitter, localSlots);
        emitter.emitBranch(0x9a /* ifne */, trueTarget, 1, "if true");
    }

    /** Negated comparison operator (for false branches). */
    private BinaryExpression.Operator negate(BinaryExpression.Operator op) {
        return switch (op) {
            case LT -> BinaryExpression.Operator.GE;
            case GE -> BinaryExpression.Operator.LT;
            case GT -> BinaryExpression.Operator.LE;
            case LE -> BinaryExpression.Operator.GT;
            case EQ -> BinaryExpression.Operator.NE;
            case NE -> BinaryExpression.Operator.EQ;
            default -> op;
        };
    }

    private void generateComparison(BinaryExpression bin, BytecodeEmitter emitter,
                                    Map<String, Integer> localSlots) {
        // comparisons produce boolean: load both, compare, iconst, or if-cmp
        String leftType = typeOf(bin.left()).descriptor();
        String rightType = typeOf(bin.right()).descriptor();
        // reference equality (== / !=): if_acmp* over raw references
        boolean refCompare = (leftType.startsWith("L") || leftType.startsWith("["))
                && (rightType.startsWith("L") || rightType.startsWith("["))
                && (bin.operator() == BinaryExpression.Operator.EQ
                    || bin.operator() == BinaryExpression.Operator.NE);
        if (refCompare) {
            generateExpression(bin.left(), emitter, localSlots);
            generateExpression(bin.right(), emitter, localSlots);
            BytecodeEmitter.Label trueLabel = emitter.newLabel();
            BytecodeEmitter.Label end = emitter.newLabel();
            // EQ -> if_acmpeq jumps when equal; NE -> if_acmpne
            int opcode = bin.operator() == BinaryExpression.Operator.EQ
                    ? 0xa5 : 0xa6;
            emitter.emitBranch(opcode, trueLabel, 2, "if_acmp true");
            emitter.emitIntConstant(0);
            emitter.emitGoto(end, "goto end");
            emitter.bind(trueLabel);
            emitter.emitIntConstant(1);
            emitter.bind(end);
            return;
        }
        String promotion = promotionTypeOf(bin);
        generateExpression(bin.left(), emitter, localSlots);
        emitConversionTo(emitter, typeOf(bin.left()), promotion);
        generateExpression(bin.right(), emitter, localSlots);
        emitConversionTo(emitter, typeOf(bin.right()), promotion);

        BytecodeEmitter.Label trueLabel = emitter.newLabel();
        BytecodeEmitter.Label end = emitter.newLabel();
        switch (promotion) {
            case "J" -> emitter.emitCompare(0x94, "J"); // lcmp -> int
            case "F" -> emitter.emitCompare(0x95, "F"); // fcmpl -> int
            case "D" -> emitter.emitCompare(0x97, "D"); // dcmpl -> int
            default -> {
                // int operands: if_icmp<op> consumes both
                emitter.emitBranch(intComparisonOpcode(bin.operator()), trueLabel, 2,
                        "if_icmp true");
                emitter.emitIntConstant(0);
                emitter.emitGoto(end, "goto end");
                emitter.bind(trueLabel);
                emitter.emitIntConstant(1);
                emitter.bind(end);
                return;
            }
        }
        // long/float/double: comparison result (int) on the stack; if<op> on it
        emitter.emitBranch(comparisonOpcode(bin.operator()), trueLabel, 1, "if cmp true");
        emitter.emitIntConstant(0);
        emitter.emitGoto(end, "goto end");
        emitter.bind(trueLabel);
        emitter.emitIntConstant(1);
        emitter.bind(end);
    }

    /** Unary comparison opcodes: applied to one int already on the stack. */
    private int comparisonOpcode(BinaryExpression.Operator operator) {
        return switch (operator) {
            case LT -> 0x9b; // iflt
            case GE -> 0x9c; // ifge
            case GT -> 0x9d; // ifgt
            case LE -> 0x9e; // ifle
            case EQ -> 0x99; // ifeq
            case NE -> 0x9a; // ifne
            default -> throw new IllegalArgumentException("not a comparison: " + operator);
        };
    }

    /** Binary int comparisons: if_icmp* consumes two operands. */
    private int intComparisonOpcode(BinaryExpression.Operator operator) {
        return switch (operator) {
            case LT -> 0xa1; // if_icmplt
            case GE -> 0xa2; // if_icmpge
            case GT -> 0xa3; // if_icmpgt
            case LE -> 0xa4; // if_icmple
            case EQ -> 0x9f; // if_icmpeq
            case NE -> 0xa0; // if_icmpne
            default -> throw new IllegalArgumentException("not a comparison: " + operator);
        };
    }

    private boolean isComparison(BinaryExpression.Operator operator) {
        return switch (operator) {
            case LT, GT, LE, GE, EQ, NE -> true;
            default -> false;
        };
    }

    /** Emits the arithmetic/bitwise/shift opcode for the promotion type. */
    private void emitBinaryOperation(BytecodeEmitter emitter,
                                     io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator operator,
                                     String promotion) {
        switch (operator) {
            case PLUS -> emitter.emitArithmetic(0x60, 0x61, 0x62, 0x63, promotion);
            case MINUS -> emitter.emitArithmetic(0x64, 0x65, 0x66, 0x67, promotion);
            case STAR -> emitter.emitArithmetic(0x68, 0x69, 0x6a, 0x6b, promotion);
            case SLASH -> emitter.emitArithmetic(0x6c, 0x6d, 0x6e, 0x6f, promotion);
            case PERCENT -> emitter.emitArithmetic(0x70, 0x71, 0x72, 0x73, promotion);
            case AND -> emitter.emitArithmetic(0x7e, 0x7f, -1, -1, promotion);
            case OR -> emitter.emitArithmetic(0x80, 0x81, -1, -1, promotion);
            case XOR -> emitter.emitArithmetic(0x82, 0x83, -1, -1, promotion);
            case SHL -> emitShift(emitter, 0x78, 0x79, promotion);
            case SHR -> emitShift(emitter, 0x7a, 0x7b, promotion);
            case USHR -> emitShift(emitter, 0x7c, 0x7d, promotion);
        }
    }

    private void emitBinaryOperation(BytecodeEmitter emitter,
                                     BinaryExpression.Operator operator, String promotion) {
        switch (operator) {
            case PLUS -> emitter.emitArithmetic(0x60, 0x61, 0x62, 0x63, promotion);
            case MINUS -> emitter.emitArithmetic(0x64, 0x65, 0x66, 0x67, promotion);
            case STAR -> emitter.emitArithmetic(0x68, 0x69, 0x6a, 0x6b, promotion);
            case SLASH -> emitter.emitArithmetic(0x6c, 0x6d, 0x6e, 0x6f, promotion);
            case PERCENT -> emitter.emitArithmetic(0x70, 0x71, 0x72, 0x73, promotion);
            case AND -> emitter.emitArithmetic(0x7e, 0x7f, -1, -1, promotion);
            case OR -> emitter.emitArithmetic(0x80, 0x81, -1, -1, promotion);
            case XOR -> emitter.emitArithmetic(0x82, 0x83, -1, -1, promotion);
            case SHL -> emitShift(emitter, 0x78, 0x79, promotion);
            case SHR -> emitShift(emitter, 0x7a, 0x7b, promotion);
            case USHR -> emitShift(emitter, 0x7c, 0x7d, promotion);
            default -> internalError("binary operator " + operator + " is not arithmetic",
                    null);
        }
    }

    private void emitShift(BytecodeEmitter emitter, int intOpcode, int longOpcode, String promotion) {
        // shifts: left operand determines type; right is int
        if (promotion.equals("J")) {
            emitter.emit(intOpcode + 1, "lshift");
        } else {
            emitter.emit(intOpcode, "ishift");
        }
    }

    /** Promotion type of the binary operation from attribution. */
    private boolean isShiftOperator(BinaryExpression.Operator op) {
        return op == BinaryExpression.Operator.SHL
                || op == BinaryExpression.Operator.SHR
                || op == BinaryExpression.Operator.USHR;
    }

    /** Unboxes a wrapper operand the semantic pass marked for unboxing. */
    private void unboxMarkedOperand(BytecodeEmitter emitter, Expression operand) {
        TypeDescriptor unboxed = attribution.get(
                "unbox:" + System.identityHashCode(operand));
        if (unboxed != null) {
            emitConversionTo(emitter, typeOf(operand), unboxed.descriptor());
        }
    }

    /** Effective operand type after the semantic unboxing substitution. */
    private TypeDescriptor unboxedTypeOf(Expression operand, TypeDescriptor fallback) {
        TypeDescriptor unboxed = attribution.get(
                "unbox:" + System.identityHashCode(operand));
        return unboxed != null ? unboxed : typeOf(operand);
    }

    private String promotionTypeOf(BinaryExpression bin) {
        TypeDescriptor result = typeOf(bin);
        if (isStringType(result)) {
            return result.descriptor();
        }
        if (isShiftOperator(bin.operator())) {
            // shifts: the LEFT operand's type decides (long<<int stays long)
            return unboxedTypeOf(bin.left(), typeOf(bin.left())).descriptor();
        }
        if (isComparison(bin.operator())) {
            // operands promote among themselves; result is boolean
            String left = typeOf(bin.left()).descriptor();
            String right = typeOf(bin.right()).descriptor();
            if (left.equals("D") || right.equals("D")) {
                return "D";
            }
            if (left.equals("F") || right.equals("F")) {
                return "F";
            }
            if (left.equals("J") || right.equals("J")) {
                return "J";
            }
            return "I";
        }
        return result.descriptor();
    }

    // ------------------------------------------------------------------
    // Branch helpers

    /** Emits a branch that skips when the boolean on the stack is false. */
    private void emitBranchFalse(BytecodeEmitter emitter, BytecodeEmitter.Label target) {
        emitter.emitBranch(0x99 /* ifeq */, target, 1, "if false -> skip");
    }

    /** Negates a boolean value in place: xor with 1. */
    private void emitBranchFalseInPlace(BytecodeEmitter emitter) {
        // NOT: xor the boolean with 1
        emitter.emitIntConstant(1);
        emitter.emitArithmetic(0x82, -1, -1, -1, "I");
    }

    // ------------------------------------------------------------------
    // Conversions

    /** Emits a widening/narrowing conversion between primitive descriptors. */

    /** Wrapper class when boxing primitive {@code value} into {@code target}, else null. */
    private String boxingWrapperOf(String valueDescriptor, String targetDescriptor) {
        if (valueDescriptor == null || targetDescriptor == null
                || valueDescriptor.length() != 1 || valueDescriptor.equals("V")
                || !targetDescriptor.startsWith("L") || targetDescriptor.startsWith("[LLength")) {
            return null;
        }
        if (!targetDescriptor.startsWith("L") || targetDescriptor.length() < 3) {
            return null;
        }
        return switch (targetDescriptor) {
            case "Ljava/lang/Byte;" -> valueDescriptor.equals("B") ? "java/lang/Byte" : null;
            case "Ljava/lang/Short;" -> valueDescriptor.equals("S") ? "java/lang/Short" : null;
            case "Ljava/lang/Integer;" -> valueDescriptor.equals("I") ? "java/lang/Integer" : null;
            case "Ljava/lang/Long;" -> valueDescriptor.equals("J") ? "java/lang/Long" : null;
            case "Ljava/lang/Float;" -> valueDescriptor.equals("F") ? "java/lang/Float" : null;
            case "Ljava/lang/Double;" -> valueDescriptor.equals("D") ? "java/lang/Double" : null;
            case "Ljava/lang/Character;" -> valueDescriptor.equals("C") ? "java/lang/Character" : null;
            case "Ljava/lang/Boolean;" -> valueDescriptor.equals("Z") ? "java/lang/Boolean" : null;
            default -> null;
        };
    }


    /** Widens a primitive argument to a wider primitive parameter. */
    private void emitWideningIfNeeded(BytecodeEmitter emitter, Expression arg,
                                      String targetDescriptor, int argumentIndex) {
        String argDescriptor = typeOf(arg).descriptor();
        if (argDescriptor.length() != 1 || argDescriptor.equals("V")
                || !targetDescriptor.startsWith("(")) {
            return;
        }
        String params = targetDescriptor.substring(1, targetDescriptor.indexOf(')'));
        int idx = argumentIndex;
        int pos = 0;
        while (pos < params.length() && idx > 0) {
            char c = params.charAt(pos);
            if (c == 'L') {
                pos = params.indexOf(';', pos) + 1;
            } else if (c == '[') {
                pos++;
            } else {
                pos++;
            }
            idx--;
        }
        if (pos >= params.length()) {
            return;
        }
        String param = String.valueOf(params.charAt(pos));
        if (param.equals("L") || param.equals("[")) {
            return;
        }
        if (param.equals(argDescriptor)) {
            return;
        }
        int opcode = conversionOpcode(argDescriptor, param);
        if (opcode != -1) {
            emitter.emitConversion(opcode, param);
        }
    }

    /** Boxes a primitive argument when the target parameter is a reference. */

    private void emitConversionTo(BytecodeEmitter emitter, TypeDescriptor from, String to) {
        if (from == null || to == null) {
            return;
        }
        String f = from.descriptor();
        if (f.equals(to)) {
            return;
        }
        // unboxing: wrapper on the stack converted to a primitive calls the
        // wrapper's xxxValue() method (Integer -> intValue())
        boolean fWrapper = f.startsWith("L") && !f.startsWith("[");
        boolean tPrimitive = to.length() == 1 && !to.equals("V");
        if (fWrapper && tPrimitive) {
            String wrapperInternal = f.substring(1, f.length() - 1);
            String valueMethod = switch (wrapperInternal) {
                case "java/lang/Byte" -> "byteValue";
                case "java/lang/Short" -> "shortValue";
                case "java/lang/Integer" -> "intValue";
                case "java/lang/Long" -> "longValue";
                case "java/lang/Float" -> "floatValue";
                case "java/lang/Double" -> "doubleValue";
                case "java/lang/Character" -> "charValue";
                case "java/lang/Boolean" -> "booleanValue";
                default -> null;
            };
            if (valueMethod != null) {
                String wrapperReturn = switch (wrapperInternal) {
                    case "java/lang/Byte" -> "B";
                    case "java/lang/Short" -> "S";
                    case "java/lang/Integer" -> "I";
                    case "java/lang/Long" -> "J";
                    case "java/lang/Float" -> "F";
                    case "java/lang/Double" -> "D";
                    case "java/lang/Character" -> "C";
                    case "java/lang/Boolean" -> "Z";
                    default -> to;
                };
                emitter.emitInvokeVirtual(wrapperInternal, valueMethod,
                        "()" + wrapperReturn);
                if (!wrapperReturn.equals(to)) {
                    // widen after unboxing (Byte -> int arithmetic)
                    int opcode = conversionOpcode(wrapperReturn, to);
                    if (opcode != -1) {
                        emitter.emitConversion(opcode, to);
                    }
                }
                return;
            }
        }
        if (to.startsWith("L") || to.startsWith("[") || f.startsWith("L") || f.startsWith("[")) {
            return;
        }
        int opcode = conversionOpcode(f, to);
        if (opcode != -1) {
            emitter.emitConversion(opcode, to);
        }
    }

    private int conversionOpcode(String from, String to) {
        return switch (from + "->" + to) {
            case "I->J" -> 0x85; // i2l
            case "I->F" -> 0x86; // i2f
            case "I->D" -> 0x87; // i2d
            case "J->I" -> 0x88; // l2i
            case "J->F" -> 0x89; // l2f
            case "J->D" -> 0x8a; // l2d
            case "F->I" -> 0x8b; // f2i
            case "F->J" -> 0x8c; // f2l
            case "F->D" -> 0x8d; // f2d
            case "D->I" -> 0x8e; // d2i
            case "D->J" -> 0x8f; // d2l
            case "D->F" -> 0x90; // d2f
            case "I->B" -> 0x91; // i2b
            case "I->C" -> 0x92; // i2c
            case "I->S" -> 0x93; // i2s
            case "B->I", "S->I", "C->I" -> -1; // no opcode needed: verifier widens
            case "B->J", "S->J", "C->J" -> 0x85; // widen to int first? bytecode uses i2l
            case "B->F", "S->F", "C->F" -> 0x86;
            case "B->D", "S->D", "C->D" -> 0x87;
            default -> -1;
        };
    }

    // ------------------------------------------------------------------
    // Descriptors and helpers

    private String callDescriptor(MethodInvocationExpression call) {
        StringBuilder sb = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            sb.append(typeOf(arg).descriptor());
        }
        sb.append(")");
        sb.append(typeOf(call).descriptor());
        return sb.toString();
    }

    private String methodDescriptorOf(io.jocompiler.frontend.ast.MethodDeclaration method) {
        StringBuilder sb = new StringBuilder("(");
        for (var p : method.parameters()) {
            sb.append(sourceTypeToDescriptor(p.type().name(), p.type().arrayDimensions()).descriptor());
        }
        sb.append(")");
        sb.append(sourceTypeToDescriptor(method.returnType().name(),
                method.returnType().arrayDimensions()).descriptor());
        return sb.toString();
    }

    private TypeDescriptor sourceTypeToDescriptor(String name, int dims) {
        if (name == null) {
            return TypeDescriptor.OBJECT; // error-recovery artifact
        }
        // generic type parameter: erased to Object (matches the semantic pass)
        if (name.length() == 1 && Character.isUpperCase(name.charAt(0))) {
            TypeDescriptor erased = TypeDescriptor.OBJECT;
            for (int i = 0; i < dims; i++) {
                erased = TypeDescriptor.arrayOf(erased);
            }
            return erased;
        }
        TypeDescriptor base = switch (name) {
            case "void" -> TypeDescriptor.VOID;
            case "int" -> TypeDescriptor.INT;
            case "long" -> TypeDescriptor.LONG;
            case "float" -> TypeDescriptor.FLOAT;
            case "double" -> TypeDescriptor.DOUBLE;
            case "boolean" -> TypeDescriptor.BOOLEAN;
            case "byte" -> TypeDescriptor.BYTE;
            case "short" -> TypeDescriptor.SHORT;
            case "char" -> TypeDescriptor.CHAR;
            case "String" -> TypeDescriptor.STRING;
            case "Object" -> TypeDescriptor.OBJECT;
            case "StringBuilder" -> TypeDescriptor.ofClass("java/lang/StringBuilder");
            case "Integer" -> TypeDescriptor.ofClass("java/lang/Integer");
            case "Long" -> TypeDescriptor.ofClass("java/lang/Long");
            case "Double" -> TypeDescriptor.ofClass("java/lang/Double");
            case "Float" -> TypeDescriptor.ofClass("java/lang/Float");
            case "Boolean" -> TypeDescriptor.ofClass("java/lang/Boolean");
            case "Character" -> TypeDescriptor.ofClass("java/lang/Character");
            case "Byte" -> TypeDescriptor.ofClass("java/lang/Byte");
            case "Short" -> TypeDescriptor.ofClass("java/lang/Short");
            case "Number" -> TypeDescriptor.ofClass("java/lang/Number");
            default -> TypeDescriptor.ofClass(name.replace('.', '/'));
        };
        TypeDescriptor result = base;
        for (int i = 0; i < dims; i++) {
            result = TypeDescriptor.arrayOf(result);
        }
        return result;
    }

    private int methodAccessFlags(io.jocompiler.frontend.ast.MethodDeclaration method) {
        int flags = 0;
        if (method.hasModifier(Modifier.PUBLIC)) {
            flags |= 0x0001;
        }
        if (method.hasModifier(Modifier.STATIC)) {
            flags |= 0x0008;
        }
        if (method.hasModifier(Modifier.FINAL)) {
            flags |= 0x0010;
        }
        return flags;
    }

    private String resolveOwner(Expression receiver) {
        TypeDescriptor t = typeOf(receiver);
        if (t == null || t.internalClassName() == null) {
            internalError("receiver has no class type", receiver.position());
            return "<error>";
        }
        return t.internalClassName();
    }

    private TypeDescriptor typeOf(Expression expr) {
        if (expr == null) {
            return TypeDescriptor.OBJECT;
        }
        TypeDescriptor t = attribution.get(expr);
        if (t == null) {
            internalError("expression was not attributed", expr.position());
            return TypeDescriptor.OBJECT;
        }
        return t;
    }

    private void internalError(String message, io.jocompiler.api.source.SourcePosition position) {
        diagnostics.report(Diagnostic.of(DiagnosticSeverity.ERROR, DiagnosticCategory.INTERNAL,
                DiagnosticCode.INTERNAL_ERROR, message, position));
    }
}
