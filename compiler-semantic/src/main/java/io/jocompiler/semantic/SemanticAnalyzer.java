package io.jocompiler.semantic;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.classpath.ClassMetadata;
import io.jocompiler.classpath.ClasspathManager;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.expr.FieldAccessExpression;
import io.jocompiler.frontend.ast.expr.IdentifierExpression;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.StringLiteral;

import java.io.IOException;
import java.io.UncheckedIOException;

/**
 * M1 semantic analysis: attributes expressions to JVM type descriptors and
 * validates member access against classpath metadata.
 *
 * <p>M1 scope: static field access on {@code java.lang.System}, method
 * calls on statically known receivers, string literals, and the
 * {@code main} entry-point signature. Other constructs are diagnosed as
 * unsupported rather than passed silently.</p>
 */
public final class SemanticAnalyzer {

    private final ClasspathManager classpath;
    private final DiagnosticReporter diagnostics;
    private final String classInternalName;

    public SemanticAnalyzer(ClasspathManager classpath, DiagnosticReporter diagnostics,
                            String classInternalName) {
        this.classpath = classpath;
        this.diagnostics = diagnostics;
        this.classInternalName = classInternalName;
    }

    /**
     * Analyses the unit and fills the attribution map. Returns false when
     * semantic errors were reported.
     */
    public boolean analyze(CompilationUnit unit, Attribution attribution) {
        if (unit.type() == null) {
            // parse already failed; nothing to attribute.
            return false;
        }
        boolean ok = true;
        for (var method : unit.type().methods()) {
            if (method.body() == null) {
                continue;
            }
            // verify main entry point when present
            if (isMain(method.name(), method.parameters().size())) {
                ok &= checkMainMethod(method);
            }
            for (var stmt : method.body().statements()) {
                if (stmt instanceof io.jocompiler.frontend.ast.stmt.ExpressionStatement es) {
                    ok &= analyzeExpression(es.expression(), attribution);
                }
            }
        }
        return ok;
    }

    private boolean isMain(String name, int parameterCount) {
        return "main".equals(name) && parameterCount == 1;
    }

    private boolean checkMainMethod(io.jocompiler.frontend.ast.MethodDeclaration method) {
        boolean ok = true;
        var returnType = method.returnType();
        if (!"void".equals(returnType.name()) || returnType.arrayDimensions() != 0) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "main must return void", returnType.position());
            ok = false;
        }
        var parameter = method.parameters().get(0);
        if (!"String".equals(parameter.type().name())
                || parameter.type().arrayDimensions() != 1) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "main must take String[] (found " + parameter.type().name()
                            + " with " + parameter.type().arrayDimensions() + " array dimensions)",
                    parameter.position());
            ok = false;
        }
        if (!method.hasModifier(io.jocompiler.frontend.ast.Modifier.STATIC)
                || !method.hasModifier(io.jocompiler.frontend.ast.Modifier.PUBLIC)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "main must be public static", method.position());
            ok = false;
        }
        return ok;
    }

    // ------------------------------------------------------------------
    // Expression attribution

    private boolean analyzeExpression(Expression expr, Attribution attribution) {
        if (expr == null) {
            return true;
        }
        if (expr instanceof StringLiteral sl) {
            attribution.put(sl, TypeDescriptor.STRING);
            return true;
        }
        if (expr instanceof IdentifierExpression id) {
            // Qualified-name resolution: a bare identifier that names a class
            // reachable from the java.lang default import resolves to that
            // class — exactly what "System" in System.out.println is.
            String candidate = "java/lang/" + id.name();
            ClassMetadata cls = lookup(candidate);
            if (cls != null) {
                attribution.put(id, TypeDescriptor.ofClass(candidate));
                return true;
            }
            error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                    "identifier '" + id.name() + "' cannot be resolved in Milestone 1 "
                            + "(locals are planned for M2, fields and this for M3)",
                    id.position());
            return false;
        }
        if (expr instanceof FieldAccessExpression fa) {
            return analyzeFieldAccess(fa, attribution);
        }
        if (expr instanceof MethodInvocationExpression call) {
            return analyzeMethodCall(call, attribution);
        }
        if (expr instanceof BinaryExpression bin) {
            // M1: string concatenation only (arithmetic arrives in M2)
            if (bin.operator() == BinaryExpression.Operator.PLUS) {
                boolean leftOk = analyzeExpression(bin.left(), attribution);
                boolean rightOk = analyzeExpression(bin.right(), attribution);
                TypeDescriptor left = attribution.get(bin.left());
                TypeDescriptor right = attribution.get(bin.right());
                if (leftOk && rightOk && TypeDescriptor.STRING.equals(left)) {
                    // String + anything: String (right side must still be valid).
                    attribution.put(bin, TypeDescriptor.STRING);
                    return true;
                }
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "arithmetic operands are not supported in Milestone 1 "
                                + "(numeric expressions are planned for M2)", bin.position());
                return false;
            }
            error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                    "operator " + bin.operator() + " is not supported in Milestone 1 "
                            + "(arithmetic arrives in M2)", bin.position());
            return false;
        }
        error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                "expression " + expr.getClass().getSimpleName() + " is not supported in Milestone 1",
                expr.position());
        return false;
    }

    private boolean analyzeFieldAccess(FieldAccessExpression fa, Attribution attribution) {
        boolean ok = analyzeExpression(fa.receiver(), attribution);
        if (!ok) {
            return false;
        }
        TypeDescriptor receiverType = attribution.get(fa.receiver());
        if (receiverType == null || receiverType.internalClassName() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "cannot access field '" + fa.name() + "' on non-class receiver", fa.position());
            return false;
        }
        String owner = receiverType.internalClassName();
        ClassMetadata ownerClass = lookup(owner);
        if (ownerClass == null) {
            error(DiagnosticCode.CP_CLASS_NOT_FOUND,
                    "class " + owner + " is not on the classpath", fa.position());
            return false;
        }
        ClassMetadata.Member field = ownerClass.findField(fa.name());
        if (field == null) {
            error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                    "no field '" + fa.name() + "' in " + owner, fa.position());
            return false;
        }
        if (!field.isPublic() && !owner.equals(classInternalName)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "field '" + fa.name() + "' in " + owner + " is not visible", fa.position());
            return false;
        }
        TypeDescriptor fieldType = fieldTypeOf(field);
        attribution.put(fa, fieldType);
        return true;
    }

    private TypeDescriptor fieldTypeOf(ClassMetadata.Member field) {
        return new TypeDescriptor(field.descriptor());
    }

    private boolean analyzeMethodCall(MethodInvocationExpression call, Attribution attribution) {
        boolean ok = analyzeExpression(call.receiver(), attribution);
        if (!ok || call.receiver() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "unqualified method calls require 'this' (not supported before M3)",
                    call.position());
            return false;
        }
        TypeDescriptor receiverType = attribution.get(call.receiver());
        if (receiverType == null || receiverType.internalClassName() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "cannot invoke '" + call.name() + "' on non-class receiver", call.position());
            return false;
        }
        String owner = receiverType.internalClassName();
        ClassMetadata ownerClass = lookup(owner);
        if (ownerClass == null) {
            error(DiagnosticCode.CP_CLASS_NOT_FOUND,
                    "class " + owner + " is not on the classpath", call.position());
            return false;
        }
        // Argument types must all be attributed first.
        StringBuilder methodDescriptor = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            boolean argOk = analyzeExpression(arg, attribution);
            if (!argOk) {
                return false;
            }
            TypeDescriptor argType = attribution.get(arg);
            if (argType == null) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "argument type could not be determined", arg.position());
                return false;
            }
            methodDescriptor.append(argType.descriptor());
        }
        methodDescriptor.append(")");
        // Overload resolution: exact match first, then by name with one arg of
        // assignable type (java.lang.Object for any reference argument).
        ClassMetadata.Member exact = ownerClass.findMethod(call.name(), methodDescriptor + "V");
        if (exact == null) {
            exact = findFlexibleMatch(ownerClass, call.name(), methodDescriptor.toString(),
                    call, attribution);
        }
        if (exact == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "no method '" + call.name() + "' with descriptor (" + methodDescriptor + ") in "
                            + owner, call.position());
            return false;
        }
        if (!exact.isPublic() && !owner.equals(classInternalName)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "method '" + call.name() + "' in " + owner + " is not visible", call.position());
            return false;
        }
        String returnDescriptor = methodReturnDescriptor(exact.descriptor());
        attribution.put(call, new TypeDescriptor(returnDescriptor));
        return true;
    }

    /**
     * Flexible matching: a method whose single parameter is
     * java.lang.Object accepts the attributed argument type.
     */
    private ClassMetadata.Member findFlexibleMatch(ClassMetadata owner, String name,
                                                   String argsDescriptor,
                                                   MethodInvocationExpression call,
                                                   Attribution attribution) {
        for (ClassMetadata.Member m : owner.methods()) {
            if (!m.name().equals(name)) {
                continue;
            }
            String params = methodParametersDescriptor(m.descriptor());
            if (argsDescriptor.equals(params)
                    || (params.equals("(Ljava/lang/Object;)")
                        && call.arguments().size() == 1
                        && isReferenceArg(call.arguments().get(0), attribution))) {
                return m;
            }
        }
        return null;
    }

    private boolean isReferenceArg(Expression arg, Attribution attribution) {
        TypeDescriptor t = attribution.get(arg);
        return t != null && t.isReference();
    }

    /** Parameter part of a method descriptor, including parentheses. */
    private String methodParametersDescriptor(String descriptor) {
        int end = descriptor.indexOf(')');
        return descriptor.substring(0, end + 1);
    }

    private String methodReturnDescriptor(String descriptor) {
        int end = descriptor.indexOf(')');
        return descriptor.substring(end + 1);
    }

    private ClassMetadata lookup(String internalName) {
        try {
            return classpath.lookup(internalName);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void error(DiagnosticCode code, String message, io.jocompiler.api.source.SourcePosition position) {
        diagnostics.report(Diagnostic.of(DiagnosticSeverity.ERROR, DiagnosticCategory.SEMANTIC,
                code, message, position));
    }
}
