package io.jocompiler.backend.jvm;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.backend.classfile.BytecodeEmitter;
import io.jocompiler.backend.classfile.ClassFileWriter;
import io.jocompiler.backend.classfile.ConstantPoolBuilder;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.expr.FieldAccessExpression;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.StringLiteral;
import io.jocompiler.frontend.ast.stmt.BlockStatement;
import io.jocompiler.frontend.ast.stmt.ExpressionStatement;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.semantic.Attribution;
import io.jocompiler.semantic.TypeDescriptor;

/**
 * JVM bytecode generator for the M1 language subset.
 *
 * <p>Lowers the attributed AST directly to instructions (no separate IR,
 * as specified for v1). The constant pool is built during generation and
 * shared with the class writer, so pool indices are final when
 * instructions are assembled. An expression without attribution is an
 * internal error that aborts the method's emission.</p>
 */
public final class JvmBytecodeGenerator {

    private final Attribution attribution;
    private final DiagnosticReporter diagnostics;
    private final int targetVersion;
    private final ConstantPoolBuilder pool = new ConstantPoolBuilder();

    public JvmBytecodeGenerator(Attribution attribution, DiagnosticReporter diagnostics,
                                int targetVersion) {
        this.attribution = attribution;
        this.diagnostics = diagnostics;
        this.targetVersion = targetVersion;
    }

    /**
     * Generates the class file bytes for one compilation unit.
     *
     * @param sourceFileName file name for the SourceFile attribute
     */
    public byte[] generate(CompilationUnit unit, String sourceFileName) {
        String internalName = internalNameOf(unit);
        // ACC_PUBLIC | ACC_SUPER
        ClassFileWriter writer = new ClassFileWriter(targetVersion, internalName,
                "java/lang/Object", 0x0021, sourceFileName, pool);

        writer.addMethod(0x0001, "<init>", "()V",
                defaultConstructorCode(), 1, 1, new int[0]);

        for (var method : unit.type().methods()) {
            if (method.body() == null) {
                continue;
            }
            String descriptor = methodDescriptorOf(method);
            MethodResult result = generateMethodBody(method.body(), method);
            writer.addMethod(methodAccessFlags(method), method.name(), descriptor,
                    result.code, result.maxStack, result.maxLocals, result.lineNumbers);
        }

        return writer.toByteArray();
    }

    // ------------------------------------------------------------------
    // Default constructor

    private byte[] defaultConstructorCode() {
        BytecodeEmitter emitter = new BytecodeEmitter(pool);
        emitter.emit(0x2a, "aload_0");
        emitter.emitInvokeSpecial("java/lang/Object", "<init>", "()V");
        emitter.emit(0xb1, "return");
        return emitter.assemble();
    }

    // ------------------------------------------------------------------
    // Method bodies

    private record MethodResult(byte[] code, int maxStack, int maxLocals, int[] lineNumbers) {
    }

    private MethodResult generateMethodBody(BlockStatement body,
                                            io.jocompiler.frontend.ast.MethodDeclaration method) {
        BytecodeEmitter emitter = new BytecodeEmitter(pool);
        emitter.setMaxLocals(method.parameters().size());
        boolean isStatic = method.hasModifier(io.jocompiler.frontend.ast.Modifier.STATIC);
        if (!isStatic) {
            // slot 0 is `this`
            emitter.setMaxLocals(method.parameters().size() + 1);
        }

        for (Statement stmt : body.statements()) {
            generateStatement(stmt, emitter);
        }
        // implicit return at the end of a void method
        emitter.emit(BytecodeEmitter.RETURN, "return");
        return new MethodResult(emitter.assemble(), emitter.maxStack(),
                emitter.maxLocals(), emitter.lineNumberPairs());
    }

    private void generateStatement(Statement stmt, BytecodeEmitter emitter) {
        if (stmt instanceof ExpressionStatement es) {
            emitter.markLine(stmt.position().line());
            generateExpression(es.expression(), emitter);
            return;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ReturnStatement rs) {
            emitter.markLine(stmt.position().line());
            if (rs.value() != null) {
                generateExpression(rs.value(), emitter);
                // M1 generates void or String-returning methods only.
                emitter.emit(BytecodeEmitter.RETURN, "areturn");
            } else {
                emitter.emit(BytecodeEmitter.RETURN, "return");
            }
            return;
        }
        internalError("statement " + stmt.getClass().getSimpleName()
                + " is not implemented in the M1 generator", stmt.position());
    }

    private void generateExpression(Expression expr, BytecodeEmitter emitter) {
        if (expr instanceof StringLiteral sl) {
            emitter.emitLdcString(sl.value());
            emitter.raiseStack(1);
            return;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression id) {
            // A class name used as a qualifier (System in System.out...):
            // nothing is pushed on the stack; the member access that
            // follows is a static access.
            TypeDescriptor type = typeDescriptorOf(expr);
            if (type.internalClassName() == null) {
                internalError("identifier '" + id.name() + "' does not name a class",
                        expr.position());
            }
            return;
        }
        if (expr instanceof BinaryExpression bin
                && bin.operator() == BinaryExpression.Operator.PLUS) {
            // string concatenation: StringBuilder.append chain (M1).
            // On the stack the chain holds: [args...] StringBuilder (value
            // being appended) — peak of 3 for this subtree.
            emitter.emitNewStringBuilder();
            generateExpression(bin.left(), emitter);
            emitter.emitInvokeVirtual("java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
            generateExpression(bin.right(), emitter);
            emitter.emitInvokeVirtual("java/lang/StringBuilder", "append",
                    "(Ljava/lang/String;)Ljava/lang/StringBuilder;");
            emitter.emitInvokeVirtual("java/lang/StringBuilder", "toString",
                    "()Ljava/lang/String;");
            emitter.raiseStack(3);
            return;
        }
        if (expr instanceof FieldAccessExpression fa) {
            generateExpression(fa.receiver(), emitter);
            String owner = resolveOwner(fa.receiver());
            TypeDescriptor fieldType = typeDescriptorOf(fa);
            emitter.emitGetStatic(owner, fa.name(), fieldType.descriptor());
            emitter.raiseStack(stackDepthOf(expr));
            return;
        }
        if (expr instanceof MethodInvocationExpression call) {
            generateExpression(call.receiver(), emitter);
            int peak = 1;
            for (Expression arg : call.arguments()) {
                generateExpression(arg, emitter);
                peak++;
                emitter.raiseStack(peak);
            }
            emitter.raiseStack(stackDepthOf(expr));
            String owner = resolveOwner(call.receiver());
            emitter.emitInvokeVirtual(owner, call.name(), callDescriptor(call));
            // result discarded or consumed by the statement
            return;
        }
        internalError("expression " + expr.getClass().getSimpleName()
                + " is not implemented in the M1 generator", expr.position());
    }

    /**
     * Operand stack depth an expression needs while being evaluated,
     * counted above whatever the enclosing context already holds.
     *
     * <ul>
     *   <li>literals and static-field reads: 1</li>
     *   <li>string concatenation: 3 (value, StringBuilder, copy)</li>
     *   <li>method calls: receiver + deepest argument + 1</li>
     * </ul>
     */
    private int stackDepthOf(Expression expr) {
        if (expr instanceof StringLiteral) {
            return 1;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression) {
            return 0; // class-name qualifier pushes nothing
        }
        if (expr instanceof BinaryExpression bin
                && bin.operator() == BinaryExpression.Operator.PLUS) {
            // StringBuilder chain: 1 (builder) + 1 (value) + 1 (dup/new) = 3
            return 3;
        }
        if (expr instanceof FieldAccessExpression fa) {
            return stackDepthOf(fa.receiver()) + 1;
        }
        if (expr instanceof MethodInvocationExpression call) {
            int depth = stackDepthOf(call.receiver()) + 1; // receiver
            int argBase = depth; // receiver stays under the args
            int argPeak = 0;
            for (Expression arg : call.arguments()) {
                argPeak = Math.max(argPeak, stackDepthOf(arg));
            }
            return Math.max(depth + argPeak, argBase + call.arguments().size());
        }
        return 1;
    }

    // ------------------------------------------------------------------
    // Descriptors and names

    private String internalNameOf(CompilationUnit unit) {
        String pkg = unit.packageName().replace('.', '/');
        String name = unit.type().name();
        return pkg.isEmpty() ? name : pkg + "/" + name;
    }

    private String callDescriptor(MethodInvocationExpression call) {
        StringBuilder sb = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            sb.append(typeDescriptorOf(arg).descriptor());
        }
        sb.append(")");
        sb.append(typeDescriptorOf(call).descriptor());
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
        if (method.hasModifier(io.jocompiler.frontend.ast.Modifier.PUBLIC)) {
            flags |= 0x0001;
        }
        if (method.hasModifier(io.jocompiler.frontend.ast.Modifier.STATIC)) {
            flags |= 0x0008;
        }
        if (method.hasModifier(io.jocompiler.frontend.ast.Modifier.FINAL)) {
            flags |= 0x0010;
        }
        return flags;
    }

    private String resolveOwner(Expression receiver) {
        TypeDescriptor t = attribution.get(receiver);
        if (t == null || t.internalClassName() == null) {
            internalError("receiver has no class type", receiver.position());
            return "<error>";
        }
        return t.internalClassName();
    }

    private TypeDescriptor typeDescriptorOf(Expression expr) {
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
