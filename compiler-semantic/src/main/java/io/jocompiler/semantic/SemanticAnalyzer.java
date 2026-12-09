package io.jocompiler.semantic;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.api.source.SourcePosition;
import io.jocompiler.classpath.ClassMetadata;
import io.jocompiler.classpath.ClasspathManager;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Modifier;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.expr.AssignmentExpression;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression;
import io.jocompiler.frontend.ast.expr.ConditionalExpression;
import io.jocompiler.frontend.ast.expr.IdentifierExpression;
import io.jocompiler.frontend.ast.expr.InstanceOfExpression;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.UnaryExpression;
import io.jocompiler.frontend.ast.stmt.BlockStatement;
import io.jocompiler.frontend.ast.stmt.BreakStatement;
import io.jocompiler.frontend.ast.stmt.ContinueStatement;
import io.jocompiler.frontend.ast.stmt.ExpressionStatement;
import io.jocompiler.frontend.ast.stmt.ForStatement;
import io.jocompiler.frontend.ast.stmt.IfStatement;
import io.jocompiler.frontend.ast.stmt.LocalVariableStatement;
import io.jocompiler.frontend.ast.stmt.ReturnStatement;
import io.jocompiler.frontend.ast.stmt.SwitchStatement;
import io.jocompiler.frontend.ast.stmt.WhileStatement;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * M2 semantic analysis: attribution of expressions to JVM type descriptors,
 * local-variable scoping and definite assignment, numeric typing rules and
 * member resolution against classpath metadata.
 *
 * <p>Scope rules: each block opens a nested scope; the for-init variable
 * lives in the loop scope; switch-case statements share the switch scope.
 * A variable must be assigned before its value is read (statement-order
 * definite assignment).</p>
 */
public final class SemanticAnalyzer {

    private final ClasspathManager classpath;
    private final DiagnosticReporter diagnostics;
    private final String classInternalName;

    /** Local slot allocation for the method under analysis. */
    private int nextLocalSlot = 0;
    private int maxLocals = 1;

    /** Return type of the method under analysis (checked by return statements). */
    private TypeDescriptor currentReturnType = TypeDescriptor.VOID;

    /** Symbol table of the class under analysis. */
    private ClassSymbolTable symbols;

    /** True while analysing a static method. */
    private boolean isStaticMethod;

    /** True while analysing the first statement of a constructor body. */
    private boolean inConstructorBody;

    /** Call-site metadata keyed by AST identity: resolved descriptor. */
    private final Map<Object, TypeDescriptor> callDescriptors = new HashMap<>();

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
        return analyze(unit, unit.type(), attribution);
    }

    /** Analyzes ONE declared type of the unit (M6 multi-type files). */
    /** Unit under analysis: its imports take part in name resolution. */
    private CompilationUnit currentUnit;

    /** Types of every unit in the compilation batch (cross-file generics). */
    public static final java.util.List<io.jocompiler.frontend.ast.ClassDeclaration>
            BATCH_TYPES = new java.util.ArrayList<>();

    public boolean analyze(CompilationUnit unit,
                           io.jocompiler.frontend.ast.ClassDeclaration declaringType,
                           Attribution attribution) {
        this.currentUnit = unit;
        for (io.jocompiler.frontend.ast.ClassDeclaration type : unit.types()) {
            if (!BATCH_TYPES.contains(type)) {
                BATCH_TYPES.add(type);
            }
        }
        if (declaringType == null) {
            return false; // parse already failed
        }
        String internalName = (unit.packageName().isEmpty() ? "" : unit.packageName().replace('.', '/') + "/")
                + declaringType.name();
        this.symbols = new ClassSymbolTable(declaringType, internalName, classpath);
        boolean ok = true;
        // field initializers (instance and static): attribute them once in a
        // neutral context so the generator has their types
        isStaticMethod = false;
        for (var field : declaringType.fields()) {
            for (var v : field.variables()) {
                if (v.initializer() != null) {
                    Scope initScope = new Scope(null);
                    ok &= analyzeExpression(v.initializer(), initScope, attribution);
                }
            }
        }
        // constructors: analyse bodies; the first statement may be an
        // explicit this(...)/super(...) call, analysed as an expression
        for (var ctor : declaringType.constructors()) {
            isStaticMethod = false;
            inConstructorBody = true;
            nextLocalSlot = 1; // slot 0 = this
            maxLocals = 1;
            Scope scope = new Scope(null);
            for (var parameter : ctor.parameters()) {
                TypeDescriptor type = sourceTypeToDescriptor(parameter.type().name(),
                        parameter.type().arrayDimensions());
                Scope.LocalVariable variable = new Scope.LocalVariable(parameter.name(),
                        type, nextLocalSlot);
                variable.markAssigned();
                scope.declare(variable);
                nextLocalSlot += variable.isTwoSlot() ? 2 : 1;
            }
            maxLocals = Math.max(maxLocals, nextLocalSlot);
            currentReturnType = TypeDescriptor.VOID;
            ok &= analyzeBlock(ctor.body(), scope, attribution);
            inConstructorBody = false;
        }
        for (var method : declaringType.methods()) {
            if (method.body() == null) {
                continue;
            }
            if ("main".equals(method.name()) && method.parameters().size() == 1) {
                ok &= checkMainMethod(method);
            }
            isStaticMethod = method.hasModifier(Modifier.STATIC);
            nextLocalSlot = method.hasModifier(Modifier.STATIC) ? 0 : 1;
            maxLocals = Math.max(1, nextLocalSlot);
            Scope scope = new Scope(null);
            for (var parameter : method.parameters()) {
                TypeDescriptor type = sourceTypeToDescriptor(parameter.type().name(),
                        parameter.type().arrayDimensions());
                Scope.LocalVariable variable = new Scope.LocalVariable(parameter.name(),
                        type, nextLocalSlot);
                variable.markAssigned();
                scope.declare(variable);
                nextLocalSlot += variable.isTwoSlot() ? 2 : 1;
            }
            maxLocals = Math.max(maxLocals, nextLocalSlot);
            currentReturnType = sourceTypeToDescriptor(method.returnType().name(),
                    method.returnType().arrayDimensions());
            ok &= analyzeBlock(method.body(), scope, attribution);
            attribution.put("maxLocals:" + System.identityHashCode(method),
                    new TypeDescriptor(String.valueOf(maxLocals)));
        }
        return ok;
    }

    // ------------------------------------------------------------------
    // Statements

    private boolean analyzeBlock(BlockStatement block, Scope scope, Attribution attribution) {
        boolean ok = true;
        Scope blockScope = new Scope(scope);
        for (Statement stmt : block.statements()) {
            ok &= analyzeStatement(stmt, blockScope, attribution);
        }
        return ok;
    }

    private boolean analyzeStatement(Statement stmt, Scope scope, Attribution attribution) {
        if (stmt instanceof LocalVariableStatement local) {
            TypeDescriptor type = sourceTypeToDescriptor(local.type().name(),
                    local.type().arrayDimensions());
            // M5 generics: remember the parameterized type arguments for
            // casts: ALL args per position (first arg also kept for the
            // single-arg fast path used by the receiver substitution)
            if (local.type().isParameterized()
                    && !local.type().typeArguments().isEmpty()) {
                // substitution of erased Object returns is only sound for
                // single-argument generics (List<String>, Box<T>)
                String argName = local.type().typeArguments().get(0).name();
                String resolvedArg = resolveClassName(argName);
                TypeDescriptor argType = sourceTypeToDescriptor(
                        resolvedArg != null ? resolvedArg : argName,
                        local.type().typeArguments().get(0).arrayDimensions());
                for (var declarator : local.variables()) {
                    declaredParameterizedTypes.put(declarator.name(), argType.descriptor());
                    // all-args list for per-position substitution
                    java.util.List<String> allArgs = new java.util.ArrayList<>();
                    for (io.jocompiler.frontend.ast.TypeReference targ : local.type().typeArguments()) {
                        if (Boolean.getBoolean("jo.debug.genpos")) {
                            System.err.println("allargs var=" + declarator.name()
                                    + " arg=" + targ.name());
                        }
                        String resolved = resolveClassName(targ.name());
                        TypeDescriptor tType = sourceTypeToDescriptor(
                                resolved != null ? resolved : targ.name(), targ.arrayDimensions());
                        allArgs.add(tType.descriptor());
                    }
                    declaredParameterizedArgs.put(declarator.name(), allArgs);
                }
            }
            boolean ok = true;
            for (var declarator : local.variables()) {
                if (declarator.initializer() != null) {
                    boolean initOk;
                    if (declarator.initializer()
                            instanceof io.jocompiler.frontend.ast.expr.ArrayInitializerExpression ai) {
                        // {…}: analyze against the declared type's element
                        String declared = type.descriptor();
                        initOk = analyzeArrayInitializer(ai,
                                declared.startsWith("[") ? declared.substring(1) : null,
                                scope, attribution);
                        // the initializer IS the array of the declared type
                        attribution.put(ai, TypeDescriptor.ofPrimitiveOrClass(declared));
                    } else {
                        initOk = analyzeExpression(declarator.initializer(), scope, attribution);
                    }
                    TypeDescriptor initType = attribution.get(declarator.initializer());
                    if (initOk && !isAssignable(type, initType)) {
                        error(DiagnosticCode.SEM_TYPE_MISMATCH,
                                "cannot assign " + initType + " to " + type
                                        + " for variable '" + declarator.name() + "'",
                                declarator.position());
                        ok = false;
                    } else if (!initOk) {
                        ok = false;
                    }
                }
                Scope.LocalVariable variable = new Scope.LocalVariable(declarator.name(),
                        type, nextLocalSlot);
                if (declarator.initializer() != null) {
                    variable.markAssigned();
                }
                nextLocalSlot += variable.isTwoSlot() ? 2 : 1;
                maxLocals = Math.max(maxLocals, nextLocalSlot);
                if (!scope.declare(variable)) {
                    error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                            "duplicate local variable '" + declarator.name() + "'",
                            declarator.position());
                    ok = false;
                }
            }
            return ok;
        }
        if (stmt instanceof ExpressionStatement es) {
            return analyzeExpression(es.expression(), scope, attribution);
        }
        if (stmt instanceof IfStatement iff) {
            boolean ok = analyzeExpression(iff.condition(), scope, attribution);
            if (ok && !isBoolean(attribution.get(iff.condition()))) {
                // Boolean wrapper: unboxes at runtime (JLS 5.2)
                String condDescriptor = attribution.get(iff.condition()).descriptor();
                if ("Ljava/lang/Boolean;".equals(condDescriptor)) {
                    attribution.put("unbox:" + System.identityHashCode(iff.condition()),
                            TypeDescriptor.BOOLEAN);
                } else {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "if condition must be boolean, found "
                                    + attribution.get(iff.condition()),
                            iff.condition().position());
                    ok = false;
                }
            }
            ok &= analyzeStatement(iff.thenBranch(), new Scope(scope), attribution);
            if (iff.elseBranch() != null) {
                ok &= analyzeStatement(iff.elseBranch(), new Scope(scope), attribution);
            }
            return ok;
        }
        if (stmt instanceof WhileStatement whiles) {
            boolean ok = analyzeExpression(whiles.condition(), scope, attribution);
            if (ok && !isBoolean(attribution.get(whiles.condition()))) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "while condition must be boolean, found "
                                + attribution.get(whiles.condition()),
                        whiles.condition().position());
                ok = false;
            }
            ok &= analyzeStatement(whiles.body(), new Scope(scope), attribution);
            return ok;
        }
        if (stmt instanceof ForStatement fors) {
            Scope loopScope = new Scope(scope);
            boolean ok = true;
            if (fors.initializer() != null) {
                ok &= analyzeStatement(fors.initializer(), loopScope, attribution);
            }
            if (fors.condition() != null) {
                ok &= analyzeExpression(fors.condition(), loopScope, attribution);
                if (ok && !isBoolean(attribution.get(fors.condition()))) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "for condition must be boolean", fors.condition().position());
                    ok = false;
                }
            }
            if (fors.update() != null) {
                ok &= analyzeExpression(fors.update(), loopScope, attribution);
            }
            ok &= analyzeStatement(fors.body(), loopScope, attribution);
            return ok;
        }
        if (stmt instanceof ReturnStatement ret) {
            if (ret.value() == null) {
                if (!currentReturnType.isVoid()) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "missing return value in method returning " + currentReturnType,
                            ret.position());
                    return false;
                }
                return true;
            }
            boolean ok = analyzeExpression(ret.value(), scope, attribution);
            TypeDescriptor valueType = attribution.get(ret.value());
            if (ok && !currentReturnType.isVoid() && !isAssignable(currentReturnType, valueType)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "cannot return " + valueType + " from method returning " + currentReturnType,
                        ret.position());
                return false;
            }
            return ok;
        }
        if (stmt instanceof BlockStatement block) {
            return analyzeBlock(block, scope, attribution);
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.LabeledStatement lbl) {
            return analyzeStatement(lbl.body(), scope, attribution);
        }
        if (stmt instanceof BreakStatement || stmt instanceof ContinueStatement) {
            return true;
        }
        if (stmt instanceof SwitchStatement sw) {
            return analyzeSwitch(sw, scope, attribution);
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ThrowStatement ts) {
            boolean ok = analyzeExpression(ts.expression(), scope, attribution);
            TypeDescriptor type = attribution.get(ts.expression());
            if (ok && (type == null || !type.isReference()
                    || !isThrowable(type))) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "can only throw Throwable types, found " + type, ts.expression().position());
                return false;
            }
            return ok;
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.TryStatement ts) {
            return analyzeTry(ts, scope, attribution);
        }
        if (stmt instanceof io.jocompiler.frontend.ast.stmt.ForEachStatement fs) {
            return analyzeForEach(fs, scope, attribution);
        }
        error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                "statement " + stmt.getClass().getSimpleName()
                        + " is not supported in Milestone 4",
                stmt.position());
        return false;
    }

    private boolean analyzeSwitch(SwitchStatement sw, Scope scope, Attribution attribution) {
        boolean ok = analyzeExpression(sw.selector(), scope, attribution);
        TypeDescriptor selectorType = attribution.get(sw.selector());
        if (!ok) {
            return false;
        }
        if (selectorType == null
                || (!isIntegral(selectorType) && !isStringType(selectorType)
                    && !isEnumType(selectorType))) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "switch selector must be an int, byte, short, char, String or enum",
                    sw.selector().position());
            return false;
        }
        // Cases share one scope for the whole switch block
        Scope switchScope = new Scope(scope);
        for (var c : sw.cases()) {
            if (c.constant() != null) {
                boolean constOk = true;
                if (isEnumType(selectorType)
                        && c.constant() instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression id
                        && scope.lookup(id.name()) == null) {
                    // unqualified enum constant: attribute to the selector
                    // enum type and mark for the if_acmpeq lowering
                    attribution.put(c.constant(), selectorType);
                    attribution.put("enumCaseConstant:" + System.identityHashCode(c.constant()),
                            TypeDescriptor.BOOLEAN);
                } else if (isEnumType(selectorType)
                        && c.constant() instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa
                        && fa.name().equals(c.constant().toString())) {
                    // qualified Color.RED: analyse normally below
                    constOk = analyzeExpression(c.constant(), switchScope, attribution);
                } else {
                    constOk = analyzeExpression(c.constant(), switchScope, attribution);
                }
                TypeDescriptor constantType = attribution.get(c.constant());
                if (constOk && selectorType != null
                        && !isCaseLabelCompatible(selectorType, constantType)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "case label type " + constantType + " does not match selector "
                                    + selectorType, c.constant().position());
                    ok = false;
                }
            }
            for (Statement s : c.statements()) {
                ok &= analyzeStatement(s, switchScope, attribution);
            }
        }
        return ok;
    }

    private boolean isCaseLabelCompatible(TypeDescriptor selector, TypeDescriptor label) {
        if (isStringType(selector)) {
            return isStringType(label);
        }
        if (isEnumType(selector)) {
            // case labels are unqualified enum constants (Color.RED or RED)
            return isEnumType(label) || label.isReference();
        }
        return isIntegral(label) && isIntegral(selector);
    }

    /** True when the descriptor names the compiled enum or extends Enum. */
    private boolean isEnumType(TypeDescriptor type) {
        if (type == null || !type.isReference()) {
            return false;
        }
        String internal = type.internalClassName();
        if (internal == null) {
            return false;
        }
        ClassMetadata metadata = classpathLookup(internal);
        if (metadata == null) {
            return false;
        }
        String ancestor = metadata.internalName();
        int depth = 0;
        while (ancestor != null && depth < 64) {
            if ("java/lang/Enum".equals(ancestor)) {
                return true;
            }
            ClassMetadata current = classpathLookup(ancestor);
            if (current == null) {
                return false;
            }
            ancestor = current.superName();
            depth++;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Expressions

    private boolean analyzeExpression(Expression expr, Scope scope, Attribution attribution) {
        if (expr == null) {
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.StringLiteral sl) {
            attribution.put(sl, TypeDescriptor.STRING);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.IntLiteral lit) {
            attribution.put(lit, TypeDescriptor.INT);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.LongLiteral lit) {
            attribution.put(lit, TypeDescriptor.LONG);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.CharLiteral lit) {
            attribution.put(lit, TypeDescriptor.CHAR);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.BooleanLiteral lit) {
            attribution.put(lit, TypeDescriptor.BOOLEAN);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.DoubleLiteral lit) {
            attribution.put(lit, TypeDescriptor.DOUBLE);
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.FloatLiteral lit) {
            attribution.put(lit, TypeDescriptor.FLOAT);
            return true;
        }
        if (expr instanceof IdentifierExpression id) {
            // 1) local variable
            Scope.LocalVariable variable = scope.lookup(id.name());
            if (variable != null) {
                if (!variable.isAssigned()) {
                    error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                            "variable '" + id.name() + "' might not have been initialized",
                            id.position());
                    return false;
                }
                attribution.put(id, variable.type());
                attribution.put("slot:" + System.identityHashCode(id),
                        new TypeDescriptor(String.valueOf(variable.slot())));
                return true;
            }
            // 2) instance field of the class (implicit this.x)
            if (!isStaticMethod) {
                ClassSymbolTable.Member field = symbols.resolveField(id.name());
                if (field != null && !field.isStatic()) {
                    attribution.put(id, new TypeDescriptor(field.descriptor()));
                    attribution.put("implicitThis:" + System.identityHashCode(id),
                            TypeDescriptor.BOOLEAN);
                    return true;
                }
            }
            // 3) static field of the own class (simple name)
            ClassSymbolTable.Member staticField = symbols.resolveField(id.name());
            if (staticField != null && staticField.isStatic()) {
                attribution.put(id, new TypeDescriptor(staticField.descriptor()));
                attribution.put("staticField:" + System.identityHashCode(id),
                        TypeDescriptor.BOOLEAN);
                return true;
            }
            // 4) any class on the classpath under its simple name (enums
            //    and compiled classes of this batch)
            ClassMetadata own = lookup(id.name());
            if (own != null) {
                attribution.put(id, TypeDescriptor.ofClass(id.name()));
                return true;
            }
            // 4b) a static field of a class of this unit or the batch
            //     reachable through the unit's own types (unqualified enum
            //     constants like RED resolve against the enum class)
            java.util.List<io.jocompiler.frontend.ast.ClassDeclaration> unitTypes =
                    currentUnit != null ? currentUnit.types()
                            : java.util.List.<io.jocompiler.frontend.ast.ClassDeclaration>of();
            for (io.jocompiler.frontend.ast.ClassDeclaration sibling : unitTypes) {
                if (!sibling.name().equals(id.name())) {
                    continue;
                }
                attribution.put(id, TypeDescriptor.ofClass(
                        currentUnit.packageName().isEmpty()
                                ? sibling.name()
                                : currentUnit.packageName().replace('.', '/') + "/" + sibling.name()));
                return true;
            }
            // 5) class of the java.lang default import (System...)
            String candidate = "java/lang/" + id.name();
            ClassMetadata cls = lookup(candidate);
            if (cls != null) {
                attribution.put(id, TypeDescriptor.ofClass(candidate));
                return true;
            }
            error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                    "identifier '" + id.name() + "' cannot be resolved", id.position());
            return false;
        }
        if (expr instanceof AssignmentExpression assign) {
            boolean targetOk = analyzeExpression(assign.target(), scope, attribution);
            boolean valueOk = analyzeExpression(assign.value(), scope, attribution);
            if (!targetOk || !valueOk) {
                return false;
            }
            TypeDescriptor target = attribution.get(assign.target());
            TypeDescriptor valueType = attribution.get(assign.value());
            if (target == null) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH, "invalid assignment target",
                        assign.position());
                return false;
            }
            if (!isAssignable(target, valueType)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "cannot assign " + valueType + " to " + target, assign.position());
                return false;
            }
            if (assign.target() instanceof IdentifierExpression id) {
                Scope.LocalVariable variable = scope.lookup(id.name());
                if (variable != null) {
                    variable.markAssigned();
                }
            }
            attribution.put(assign, target);
            return true;
        }
        if (expr instanceof CompoundAssignmentExpression assign) {
            boolean targetOk = analyzeExpression(assign.target(), scope, attribution);
            boolean valueOk = analyzeExpression(assign.value(), scope, attribution);
            if (!targetOk || !valueOk) {
                return false;
            }
            TypeDescriptor target = attribution.get(assign.target());
            TypeDescriptor valueType = attribution.get(assign.value());
            if (target != null && !isNumeric(target)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "compound assignment requires numeric target, found " + target,
                        assign.position());
                return false;
            }
            if (valueType != null && !isNumeric(valueType)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "compound assignment requires numeric value, found " + valueType,
                        assign.position());
                return false;
            }
            if (assign.target() instanceof IdentifierExpression id) {
                Scope.LocalVariable variable = scope.lookup(id.name());
                if (variable != null) {
                    variable.markAssigned();
                }
            }
            attribution.put(assign, target);
            return true;
        }
        if (expr instanceof ConditionalExpression cond) {
            boolean ok = analyzeExpression(cond.condition(), scope, attribution);
            if (ok && !isBoolean(attribution.get(cond.condition()))) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "conditional condition must be boolean", cond.condition().position());
                ok = false;
            }
            ok &= analyzeExpression(cond.thenValue(), scope, attribution);
            ok &= analyzeExpression(cond.elseValue(), scope, attribution);
            TypeDescriptor thenType = attribution.get(cond.thenValue());
            TypeDescriptor elseType = attribution.get(cond.elseValue());
            if (!ok) {
                return false;
            }
            if (thenType == null || elseType == null) {
                return false;
            }
            if (thenType.equals(elseType)) {
                attribution.put(cond, thenType);
            } else if (isNumeric(thenType) && isNumeric(elseType)) {
                attribution.put(cond, binaryNumericPromotion(thenType, elseType));
            } else if (isAssignable(thenType, elseType)) {
                attribution.put(cond, thenType);
            } else if (isAssignable(elseType, thenType)) {
                attribution.put(cond, elseType);
            } else {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "incompatible conditional branches " + thenType + " and " + elseType,
                        cond.position());
                return false;
            }
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.CastExpression cast) {
            boolean ok = analyzeExpression(cast.operand, scope, attribution);
            TypeDescriptor targetType = sourceTypeToDescriptor(
                    cast.type.name(), cast.type.arrayDimensions());
            if (ok) {
                attribution.put(expr, targetType);
            }
            return ok;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.SwitchExpression se) {
            // switch expression: analyze the selector and every result;
            // the type is the common type of the results
            boolean ok = analyzeExpression(se.selector, scope, attribution);
            TypeDescriptor selectorType = attribution.get(se.selector);
            if (ok && (selectorType == null || (!isIntegral(selectorType)
                    && !isStringType(selectorType) && !isEnumType(selectorType)))) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "switch expression selector must be an int, String or enum",
                        se.selector.position());
                ok = false;
            }
            TypeDescriptor commonType = null;
            boolean sawDefault = false;
            for (var c : se.cases) {
                if (c.isDefault) {
                    sawDefault = true;
                }
                if (c.constant != null && isEnumType(selectorType)
                        && c.constant instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression idc
                        && scope.lookup(idc.name()) == null) {
                    attribution.put(c.constant, selectorType);
                    attribution.put("enumCaseConstant:" + System.identityHashCode(c.constant),
                            TypeDescriptor.BOOLEAN);
                } else if (c.constant != null) {
                    ok &= analyzeExpression(c.constant, scope, attribution);
                }
                ok &= analyzeExpression(c.result, scope, attribution);
                TypeDescriptor resultType = attribution.get(c.result);
                if (resultType != null) {
                    if (commonType == null || isAssignable(commonType, resultType)) {
                        commonType = resultType;
                    }
                }
            }
            if (!sawDefault && !isExhaustiveEnumSwitch(se, selectorType)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "switch expression requires a default case (or all enum constants)",
                        se.position());
                ok = false;
            }
            if (commonType == null) {
                ok = false;
            } else {
                attribution.put(expr, commonType);
            }
            return ok;
        }
        if (expr instanceof InstanceOfExpression io) {
            boolean ok = analyzeExpression(io.operand(), scope, attribution);
            TypeDescriptor operandType = attribution.get(io.operand());
            if (ok && operandType != null && !operandType.isReference()) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "instanceof operand must be a reference type", io.position());
                return false;
            }
            if (io.bindingName() != null) {
                // M6 pattern binding: a local of the tested type, assigned
                // only when the test holds (flow-scoping subset: valid in
                // the then-branch of if/while conditions)
                TypeDescriptor testedType = sourceTypeToDescriptor(
                        resolveClassName(io.type().name()) != null
                                ? resolveClassName(io.type().name()) : io.type().name(),
                        io.type().arrayDimensions());
                Scope.LocalVariable binding = new Scope.LocalVariable(io.bindingName(),
                        testedType, nextLocalSlot);
                binding.markAssigned();
                nextLocalSlot += binding.isTwoSlot() ? 2 : 1;
                maxLocals = Math.max(maxLocals, nextLocalSlot);
                scope.declare(binding);
                attribution.put("patternSlot:" + System.identityHashCode(io),
                        new TypeDescriptor(String.valueOf(binding.slot())));
            }
            attribution.put(io, TypeDescriptor.BOOLEAN);
            return ok;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ThisExpression) {
            if (isStaticMethod) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "'this' cannot be used in a static context", expr.position());
                return false;
            }
            attribution.put(expr, TypeDescriptor.ofClass(symbols.internalName()));
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.SuperExpression) {
            if (isStaticMethod) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "'super' cannot be used in a static context", expr.position());
                return false;
            }
            // 'super' types as the SUPERclass: member lookups then resolve
            // against the parent (super.describe())
            attribution.put(expr, TypeDescriptor.ofClass(symbols.superInternalName()));
            return true;
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NewObjectExpression news) {
            return analyzeNewObject(news, scope, attribution);
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NewArrayExpression na) {
            return analyzeNewArray(na, scope, attribution);
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ArrayInitializerExpression ai) {
            return analyzeArrayInitializer(ai, null, scope, attribution);
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.ArrayAccessExpression aa) {
            return analyzeArrayAccess(aa, scope, attribution);
        }
        if (expr instanceof UnaryExpression unary) {
            return analyzeUnary(unary, scope, attribution);
        }
        if (expr instanceof BinaryExpression bin) {
            return analyzeBinary(bin, scope, attribution);
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fa) {
            return analyzeFieldAccess(fa, scope, attribution);
        }
        if (expr instanceof MethodInvocationExpression call) {
            if (call.receiver() == null) {
                return analyzeImplicitThisCall(call, scope, attribution);
            }
            return analyzeMethodCall(call, scope, attribution);
        }
        if (expr instanceof io.jocompiler.frontend.ast.expr.NullLiteral) {
            // null: the null type, treated as Object for assignments
            attribution.put(expr, TypeDescriptor.OBJECT);
            return true;
        }
        error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                "expression " + expr.getClass().getSimpleName()
                        + " is not supported in Milestone 2",
                expr.position());
        return false;
    }

    // ------------------------------------------------------------------
    // M3: new objects, implicit-this calls, instance fields

    /** Resolves {@code new T(args)} against constructors of T. */
    private boolean analyzeNewObject(io.jocompiler.frontend.ast.expr.NewObjectExpression news,
                                     Scope scope, Attribution attribution) {
        String typeName = news.typeName();
        String internalName = resolveClassName(typeName);
        if (internalName == null) {
            error(DiagnosticCode.SEM_UNDEFINED_TYPE,
                    "class " + typeName + " is not on the classpath", news.position());
            return false;
        }
        // attribute the arguments first
        StringBuilder params = new StringBuilder("(");
        for (Expression arg : news.arguments()) {
            boolean argOk = analyzeExpression(arg, scope, attribution);
            if (!argOk) {
                return false;
            }
            TypeDescriptor argType = attribution.get(arg);
            if (argType == null) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "argument type could not be determined", arg.position());
                return false;
            }
            params.append(argType.descriptor());
        }
        params.append(")");

        // constructor resolution: own class (compiled) or classpath
        String ctorDescriptor = null;
        if (internalName.equals(symbols.internalName())) {
            // constructors are analysed by the backend directly; accept the
            // exact parameter match from the AST later
            ctorDescriptor = params + "V";
        } else {
            for (ClassMetadata.Member ctor : symbols.constructorsOf(internalName)) {
                String ctorParams = ctor.descriptor()
                        .substring(0, ctor.descriptor().indexOf(')') + 1);
                if (ctorParams.equals(params.toString())
                        || (ctorParams.equals("(Ljava/lang/String;)")
                            && params.toString().startsWith("(Ljava/lang/String;"))
                        || isErasedConstructorCompatible(ctorParams, params.toString())) {
                    ctorDescriptor = ctor.descriptor();
                    break;
                }
            }
        }
        if (ctorDescriptor == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "no constructor of " + typeName + " for " + params, news.position());
            return false;
        }
        attribution.put(news, TypeDescriptor.ofClass(internalName));
        attribution.put("newCtor:" + System.identityHashCode(news),
                new TypeDescriptor(ctorDescriptor));
        return true;
    }

    /** Resolves an unqualified method call: a static method of the own
     * class, else {@code this.m(args)} for instance methods. */
    private boolean analyzeImplicitThisCall(MethodInvocationExpression call, Scope scope,
                                            Attribution attribution) {
        // constructor chaining: super(...) / this(...)
        if (call.name().equals("super") || call.name().equals("this")) {
            if (!inConstructorBody) {
                error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                        "'" + call.name() + "(...)' is only allowed as the first statement of a constructor",
                        call.position());
                return false;
            }
            StringBuilder params = new StringBuilder("(");
            for (Expression arg : call.arguments()) {
                boolean argOk = analyzeExpression(arg, scope, attribution);
                if (!argOk) {
                    return false;
                }
                TypeDescriptor argType = attribution.get(arg);
                if (argType == null) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "argument type could not be determined", arg.position());
                    return false;
                }
                params.append(argType.descriptor());
            }
            params.append(")");
            // resolve against the super class constructors (classpath or self)
            String target = call.name().equals("super") ? symbols.superInternalName()
                    : symbols.internalName();
            boolean found = false;
            if (target.equals(symbols.internalName())) {
                // this(...): checked against own constructors via the AST in the engine
                found = true;
            } else {
                for (ClassMetadata.Member ctor : symbols.constructorsOf(target)) {
                    String ctorParams = ctor.descriptor()
                            .substring(0, ctor.descriptor().indexOf(')') + 1);
                    if (ctorParams.equals(params.toString())) {
                        found = true;
                        break;
                    }
                }
            }
            if (!found) {
                error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                        "no constructor " + params + " in " + target, call.position());
                return false;
            }
            attribution.put(call, TypeDescriptor.VOID);
            attribution.put("ctorCall:" + System.identityHashCode(call),
                    new TypeDescriptor(params + "V"));
            return true;
        }
        // compute the parameter descriptor first
        StringBuilder params = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            boolean argOk = analyzeExpression(arg, scope, attribution);
            if (!argOk) {
                return false;
            }
            TypeDescriptor argType = attribution.get(arg);
            if (argType == null) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "argument type could not be determined", arg.position());
                return false;
            }
            params.append(argType.descriptor());
        }
        params.append(")");
        ClassSymbolTable.Member method = symbols.resolveMethod(call.name(), params.toString());
        if (method == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "no method '" + call.name() + "' with parameters " + params
                            + " in " + symbols.internalName() + " or its superclasses",
                    call.position());
            return false;
        }
        // unqualified STATIC method of the own class: invokestatic, no this
        if (method.isStatic()) {
            String returnDescriptor = method.descriptor()
                    .substring(method.descriptor().indexOf(')') + 1);
            attribution.put(call, new TypeDescriptor(returnDescriptor));
            attribution.put("callDescriptor:" + System.identityHashCode(call),
                    new TypeDescriptor(method.descriptor()));
            attribution.put("staticSelfCall:" + System.identityHashCode(call),
                    TypeDescriptor.BOOLEAN);
            return true;
        }
        if (isStaticMethod) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "cannot call instance method '" + call.name() + "' from a static context",
                    call.position());
            return false;
        }
        String returnDescriptor = method.descriptor()
                .substring(method.descriptor().indexOf(')') + 1);
        attribution.put(call, new TypeDescriptor(returnDescriptor));
        attribution.put("callDescriptor:" + System.identityHashCode(call),
                new TypeDescriptor(method.descriptor()));
        attribution.put("implicitThis:" + System.identityHashCode(call),
                TypeDescriptor.BOOLEAN); // marker used by the generator
        return true;
    }

    /**
     * True when the constructor's parameter is the erased Object and the
     * call passes one reference argument (generics erasure).
     */
    /**
     * Constructor compatibility under erasure, parameter by parameter: an
     * erased Object parameter accepts any reference or boxed primitive;
     * every other parameter must match exactly. The counts must be equal.
     */
    private boolean isErasedConstructorCompatible(String ctorParams, String callParams) {
        java.util.List<String> declared = parameterList(ctorParams);
        java.util.List<String> passed = parameterList(callParams);
        if (declared.size() != passed.size() || declared.isEmpty()) {
            return false;
        }
        for (int i = 0; i < declared.size(); i++) {
            String want = declared.get(i);
            String have = passed.get(i);
            if (want.equals(have)) {
                continue;
            }
            if (want.equals("Ljava/lang/Object;")) {
                if (have.startsWith("L") || isBoxablePrimitive(have)) {
                    continue; // any reference or boxed primitive fits
                }
            }
            // primitive widening: int argument into a double/long ctor
            if (want.length() == 1 && have.length() == 1
                    && rankOf(want) >= rankOf(have)) {
                continue;
            }
            return false;
        }
        return true;
    }

    /** Splits a "(A B C)" descriptor list into parameter descriptors. */
    private java.util.List<String> parameterList(String descriptorList) {
        String body = descriptorList.substring(1, descriptorList.length() - 1);
        java.util.List<String> list = new java.util.ArrayList<>();
        int i = 0;
        while (i < body.length()) {
            char c = body.charAt(i);
            if (c == 'L') {
                int semi = body.indexOf(';', i);
                list.add(body.substring(i, semi + 1));
                i = semi + 1;
            } else if (c == '[') {
                int j = i;
                while (j < body.length() && body.charAt(j) == '[') {
                    j++;
                }
                if (j < body.length() && body.charAt(j) == 'L') {
                    int semi = body.indexOf(';', j);
                    list.add(body.substring(i, semi + 1));
                    i = semi + 1;
                } else {
                    list.add(body.substring(i, j + 1));
                    i = j + 1;
                }
            } else {
                list.add(body.substring(i, i + 1));
                i++;
            }
        }
        return list;
    }

    private boolean isBoxablePrimitive(String descriptor) {
        return switch (descriptor) {
            case "I", "J", "Z", "C", "B", "S", "F", "D" -> true;
            default -> false;
        };
    }

    /** Class-name resolution: the class under compilation, then same
     * package, then java.lang, then qualified names. */
    /** True when the owner class shares this unit's package (package-private access). */
    private boolean samePackage(String ownerInternal) {
        String self = symbols.internalName();
        String selfPkg = self.contains("/") ? self.substring(0, self.lastIndexOf('/') + 1) : "";
        String ownerPkg = ownerInternal != null && ownerInternal.contains("/")
                ? ownerInternal.substring(0, ownerInternal.lastIndexOf('/') + 1) : "";
        return selfPkg.equals(ownerPkg);
    }

    private String resolveClassName(String typeName) {
        // the class currently being compiled first
        String simpleSelf = symbols.internalName()
                .substring(symbols.internalName().lastIndexOf('/') + 1);
        if (typeName.equals(simpleSelf) || typeName.equals(symbols.internalName())) {
            return symbols.internalName();
        }
        String pkg = symbols.internalName().contains("/")
                ? symbols.internalName().substring(0, symbols.internalName().lastIndexOf('/')) + "/"
                : "";
        if (pkg.isEmpty() ? classpathLookup(typeName) != null
                : classpathLookup(pkg + typeName) != null) {
            return pkg.isEmpty() ? typeName : pkg + typeName;
        }
        // single-type imports: the imported name may match the simple name
        if (currentUnit != null && currentUnit.imports() != null) {
            for (String importName : currentUnit.imports()) {
                if (importName.endsWith(".*")) {
                    // on-demand import: try the package prefix
                    String candidate = importName.substring(0, importName.length() - 1) + typeName;
                    if (classpathLookup(candidate) != null) {
                        return candidate;
                    }
                } else if (importName.endsWith("." + typeName)) {
                    return importName.replace('.', '/');
                }
            }
        }
        if (classpathLookup("java/lang/" + typeName) != null) {
            return "java/lang/" + typeName;
        }
        if (typeName.contains(".")) {
            return typeName.replace('.', '/');
        }
        return null;
    }

    private ClassMetadata classpathLookup(String internalName) {
        try {
            return classpath.lookup(internalName);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ------------------------------------------------------------------
    // M4: arrays, throw, try/catch, foreach

    /** {@code new T[expr]}: element type + int dimension. */
    /** Array initializer {@code {e1, e2}}: elements analyzed, nested ok. */
    private boolean analyzeArrayInitializer(
            io.jocompiler.frontend.ast.expr.ArrayInitializerExpression ai,
            String elementDescriptor, Scope scope, Attribution attribution) {
        boolean ok = true;
        for (Expression element : ai.elements()) {
            if (element instanceof io.jocompiler.frontend.ast.expr.ArrayInitializerExpression nested) {
                ok &= analyzeArrayInitializer(nested,
                        elementDescriptor == null ? null
                                : elementDescriptor.startsWith("[")
                                        ? elementDescriptor.substring(1) : null,
                        scope, attribution);
            } else {
                ok &= analyzeExpression(element, scope, attribution);
            }
        }
        attribution.put(ai, elementDescriptor != null
                ? TypeDescriptor.ofPrimitiveOrClass(elementDescriptor) : TypeDescriptor.OBJECT);
        return ok;
    }

    private boolean analyzeNewArray(io.jocompiler.frontend.ast.expr.NewArrayExpression na,
                                    Scope scope, Attribution attribution) {
        boolean ok = true;
        for (Expression dimension : na.dimensions()) {
            if (dimension == null) {
                continue; // trailing empty dimension (new T[n][])
            }
            ok &= analyzeExpression(dimension, scope, attribution);
            TypeDescriptor sizeType = attribution.get(dimension);
            if (sizeType != null && !"I".equals(sizeType.descriptor())
                    && !"C".equals(sizeType.descriptor())
                    && !"B".equals(sizeType.descriptor())
                    && !"S".equals(sizeType.descriptor())) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "array size must be an int, found " + sizeType,
                        dimension.position());
                return false;
            }
        }
        if (na.dimensions().isEmpty()) {
            error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                    "array creation needs a size or an initializer", na.position());
            return false;
        }
        // the expression type: one array level per dimension (nulls for
        // trailing empty dims count too: new int[n][] is [[I)
        TypeDescriptor element = sourceTypeToDescriptor(na.elementType().name(), 0);
        TypeDescriptor result = TypeDescriptor.arrayOf(element);
        for (int i = 1; i < na.dimensions().size(); i++) {
            result = TypeDescriptor.arrayOf(result);
        }
        attribution.put(na, result);
        return ok;
    }

    /** {@code array[index]}: element type; also {@code array.length}. */
    private boolean analyzeArrayAccess(io.jocompiler.frontend.ast.expr.ArrayAccessExpression aa,
                                       Scope scope, Attribution attribution) {
        boolean ok = analyzeExpression(aa.array(), scope, attribution);
        TypeDescriptor arrayType = attribution.get(aa.array());
        if (!ok) {
            return false;
        }
        if (arrayType == null || !arrayType.descriptor().startsWith("[")) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "not an array: " + arrayType, aa.array().position());
            return false;
        }
        boolean indexOk = analyzeExpression(aa.index(), scope, attribution);
        TypeDescriptor indexType = attribution.get(aa.index());
        if (indexOk && (indexType == null || !isIntegral(indexType))) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "array index must be an int, found " + indexType, aa.index().position());
            return false;
        }
        String element = arrayType.descriptor().substring(1);
        attribution.put(aa, new TypeDescriptor(element));
        return indexOk;
    }

    /** try/catch/finally: bodies plus catch variables as locals. */
    private boolean analyzeTry(io.jocompiler.frontend.ast.stmt.TryStatement ts, Scope scope,
                              Attribution attribution) {
        boolean ok = analyzeStatement(ts.tryBody(), new Scope(scope), attribution);
        for (var c : ts.catches()) {
            Scope catchScope = new Scope(scope);
            String caughtName = resolveExceptionName(c.exceptionType().name());
            TypeDescriptor caughtType = sourceTypeToDescriptor(caughtName,
                    c.exceptionType().arrayDimensions());
            if (!isThrowable(caughtType)) {
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "catch type " + c.exceptionType().name() + " is not a Throwable",
                        c.exceptionType().position());
                ok = false;
            }
            Scope.LocalVariable variable = new Scope.LocalVariable(c.variableName(),
                    caughtType, nextLocalSlot);
            variable.markAssigned();
            nextLocalSlot += variable.isTwoSlot() ? 2 : 1;
            maxLocals = Math.max(maxLocals, nextLocalSlot);
            catchScope.declare(variable);
            ok &= analyzeStatement(c.body(), catchScope, attribution);
        }
        if (ts.finallyBody() != null) {
            ok &= analyzeStatement(ts.finallyBody(), new Scope(scope), attribution);
        }
        return ok;
    }

    /** True when valueInternal (or an ancestor) implements targetInternal. */
    private boolean implementsInterface(String valueInternal, String targetInternal) {
        // batch AST first: the class may not be compiled yet
        for (io.jocompiler.frontend.ast.ClassDeclaration type : BATCH_TYPES) {
            if (type.name().equals(valueInternal)
                    && type.interfaceNames() != null
                    && type.interfaceNames().stream()
                            .anyMatch(i -> i.equals(targetInternal))) {
                return true;
            }
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
        queue.add(valueInternal);
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (current == null || !seen.add(current)) {
                continue;
            }
            ClassMetadata meta = lookup(current);
            if (meta == null) {
                continue;
            }
            for (String iface : meta.interfaces()) {
                if (targetInternal.equals(iface)) {
                    return true;
                }
                queue.add(iface);
            }
            if (meta.superName() != null) {
                queue.add(meta.superName());
            }
        }
        return false;
    }

    /** True when the class (or an ancestor) implements java.util.Collection. */
    private boolean implementsCollection(ClassMetadata meta) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<ClassMetadata> queue = new java.util.ArrayDeque<>();
        queue.add(meta);
        while (!queue.isEmpty()) {
            ClassMetadata current = queue.poll();
            if (current == null || !seen.add(current.internalName())) {
                continue;
            }
            for (String iface : current.interfaces()) {
                if ("java/util/Collection".equals(iface) || "java/util/List".equals(iface)
                        || "java/util/ArrayList".equals(iface)) {
                    return true;
                }
                ClassMetadata im = lookup(iface);
                if (im != null) {
                    queue.add(im);
                }
            }
            if (current.superName() != null) {
                ClassMetadata sup = lookup(current.superName());
                if (sup != null) {
                    queue.add(sup);
                }
            }
        }
        return false;
    }

    /** for (T x : array): iteration over arrays (collections arrive in M5+). */
    private boolean analyzeForEach(io.jocompiler.frontend.ast.stmt.ForEachStatement fs,
                                   Scope scope, Attribution attribution) {
        boolean ok = analyzeExpression(fs.iterable(), scope, attribution);
        TypeDescriptor iterableType = attribution.get(fs.iterable());
        if (!ok) {
            return false;
        }
        boolean isIterable = false;
        if (iterableType != null && !iterableType.descriptor().startsWith("[")) {
            // java.util.Collection/List/ArrayList: the iterator protocol
            ClassMetadata meta = lookup(iterableType.internalClassName() != null
                    ? iterableType.internalClassName() : "");
            isIterable = meta != null && implementsCollection(meta);
        }
        if (iterableType == null
                || (!iterableType.descriptor().startsWith("[") && !isIterable)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "can only iterate over arrays or collections (found " + iterableType + ")",
                    fs.iterable().position());
            return false;
        }
        if (isIterable) {
            // mark for the backend: iterator() protocol
            attribution.put("iterableForeach:" + System.identityHashCode(fs),
                    TypeDescriptor.BOOLEAN);
            // element type: the receiver's declared type argument if known,
            // else Object
            String elem = declaredParameterizedTypes.get(
                    fs.iterable() instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression iid
                            ? iid.name() : null);
            TypeDescriptor elementType = elem != null
                    ? new TypeDescriptor(elem) : TypeDescriptor.OBJECT;
            attribution.put("iterableElement:" + System.identityHashCode(fs), elementType);
            TypeDescriptor varType = sourceTypeToDescriptor(fs.variableType().name(),
                    fs.variableType().arrayDimensions());
            attribution.put("iterableVar:" + System.identityHashCode(fs), varType);
            // declare the loop variable so the body can use it
            Scope bodyScope = new Scope(scope);
            Scope.LocalVariable loopVar = new Scope.LocalVariable(fs.variableName(),
                    varType, nextLocalSlot);
            loopVar.markAssigned();
            nextLocalSlot += loopVar.isTwoSlot() ? 2 : 1;
            maxLocals = Math.max(maxLocals, nextLocalSlot);
            bodyScope.declare(loopVar);
            return analyzeStatement(fs.body(), bodyScope, attribution);
        }
        TypeDescriptor element = new TypeDescriptor(iterableType.descriptor().substring(1));
        TypeDescriptor variableType = sourceTypeToDescriptor(fs.variableType().name(),
                fs.variableType().arrayDimensions());
        if (!isAssignable(variableType, element)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "cannot assign element " + element + " to loop variable "
                            + fs.variableType().name(),
                    fs.position());
            return false;
        }
        Scope loopScope = new Scope(scope);
        Scope.LocalVariable variable = new Scope.LocalVariable(fs.variableName(), variableType,
                nextLocalSlot);
        variable.markAssigned();
        nextLocalSlot += variable.isTwoSlot() ? 2 : 1;
        maxLocals = Math.max(maxLocals, nextLocalSlot);
        loopScope.declare(variable);
        // index variable for lowering
        Scope.LocalVariable index = new Scope.LocalVariable("$index" + System.identityHashCode(fs),
                TypeDescriptor.INT, nextLocalSlot);
        index.markAssigned();
        nextLocalSlot += 1;
        maxLocals = Math.max(maxLocals, nextLocalSlot);
        loopScope.declare(index);
        attribution.put("foreachIndex:" + System.identityHashCode(fs),
                new TypeDescriptor(String.valueOf(index.slot())));
        attribution.put("foreachArray:" + System.identityHashCode(fs),
                new TypeDescriptor(String.valueOf(variable.slot())));
        return analyzeStatement(fs.body(), loopScope, attribution);
    }

    /** Resolves a simple exception name to its java.lang internal form. */
    private String resolveExceptionName(String name) {
        if (name == null) {
            return "java/lang/Throwable";
        }
        if (name.contains(".")) {
            return name.replace('.', '/');
        }
        if (classpathLookup("java/lang/" + name) != null) {
            return "java/lang/" + name;
        }
        return name;
    }

    /** True when the type is java.lang.Throwable or a subtype. */
    private boolean isThrowable(TypeDescriptor type) {
        if (type == null || !type.isReference()) {
            return false;
        }
        String name = type.internalClassName();
        if (name == null) {
            return false;
        }
        String ancestor = name;
        int depth = 0;
        while (ancestor != null && depth < 64) {
            if (ancestor.equals("java/lang/Throwable")) {
                return true;
            }
            ClassMetadata metadata = classpathLookup(ancestor);
            if (metadata == null) {
                return false;
            }
            ancestor = metadata.superName();
            depth++;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Unary and binary numeric typing

    private boolean analyzeUnary(UnaryExpression unary, Scope scope, Attribution attribution) {
        boolean ok = analyzeExpression(unary.operand(), scope, attribution);
        TypeDescriptor operand = attribution.get(unary.operand());
        if (!ok || operand == null) {
            return false;
        }
        switch (unary.operator()) {
            case NOT -> {
                if (!isBoolean(operand)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '!' requires boolean, found " + operand,
                            unary.position());
                    return false;
                }
                attribution.put(unary, TypeDescriptor.BOOLEAN);
            }
            case MINUS, PLUS -> {
                if (!isNumeric(operand)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "unary " + unary.operator() + " requires numeric operand, found "
                                    + operand, unary.position());
                    return false;
                }
                attribution.put(unary, unaryNumericPromotion(operand));
            }
            case BIT_NOT -> {
                if (!isIntegral(operand)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '~' requires integral operand, found " + operand,
                            unary.position());
                    return false;
                }
                attribution.put(unary, unaryNumericPromotion(operand));
            }
            case PREFIX_INCREMENT, PREFIX_DECREMENT,
                    POSTFIX_INCREMENT, POSTFIX_DECREMENT -> {
                if (!isIntegral(operand)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '++'/'--' requires an integral variable, found " + operand,
                            unary.position());
                    return false;
                }
                attribution.put(unary, unaryNumericPromotion(operand));
            }
        }
        return true;
    }

    private boolean analyzeBinary(BinaryExpression bin, Scope scope, Attribution attribution) {
        boolean leftOk = analyzeExpression(bin.left(), scope, attribution);
        boolean rightOk = analyzeExpression(bin.right(), scope, attribution);
        TypeDescriptor left = attribution.get(bin.left());
        TypeDescriptor right = attribution.get(bin.right());
        if (!leftOk || !rightOk || left == null || right == null) {
            return false;
        }
        // numeric operators unbox wrapper operands (Integer + int works);
        // the operand keeps its wrapper type (the backend inserts
        // intValue()) but the arithmetic promotes the unboxed primitives
        String leftUnboxed = unboxedPrimitive(left.descriptor());
        if (leftUnboxed != null) {
            left = TypeDescriptor.ofPrimitiveDescriptor(leftUnboxed);
            attribution.put("unbox:" + System.identityHashCode(bin.left()), left);
        }
        String rightUnboxed = unboxedPrimitive(right.descriptor());
        if (rightUnboxed != null) {
            right = TypeDescriptor.ofPrimitiveDescriptor(rightUnboxed);
            attribution.put("unbox:" + System.identityHashCode(bin.right()), right);
        }
        switch (bin.operator()) {
            case PLUS -> {
                if (isStringType(left) || isStringType(right)) {
                    attribution.put(bin, TypeDescriptor.STRING);
                    return true;
                }
                if (!isNumeric(left) || !isNumeric(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '+' requires two numbers or a String, found "
                                    + left + " and " + right, bin.position());
                    return false;
                }
                attribution.put(bin, binaryNumericPromotion(left, right));
                return true;
            }
            case MINUS, STAR, SLASH, PERCENT -> {
                if (!isNumeric(left) || !isNumeric(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '" + bin.operator() + "' requires numeric operands, found "
                                    + left + " and " + right, bin.position());
                    return false;
                }
                attribution.put(bin, binaryNumericPromotion(left, right));
                return true;
            }
            case LT, GT, LE, GE -> {
                if (!isNumeric(left) || !isNumeric(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "comparison requires numeric operands, found " + left + " and " + right,
                            bin.position());
                    return false;
                }
                attribution.put(bin, TypeDescriptor.BOOLEAN);
                return true;
            }
            case EQ, NE -> {
                if ((isNumeric(left) && isNumeric(right))
                        || (isBoolean(left) && isBoolean(right))
                        || (left.isReference() && right.isReference())) {
                    attribution.put(bin, TypeDescriptor.BOOLEAN);
                    return true;
                }
                error(DiagnosticCode.SEM_TYPE_MISMATCH,
                        "cannot compare " + left + " with " + right, bin.position());
                return false;
            }
            case AND, OR, XOR -> {
                if (!isIntegral(left) || !isIntegral(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "bitwise operator requires integral operands, found "
                                    + left + " and " + right, bin.position());
                    return false;
                }
                attribution.put(bin, binaryNumericPromotion(left, right));
                return true;
            }
            case SHL, SHR, USHR -> {
                if (!isIntegral(left) || !isIntegral(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "shift operator requires integral operands, found "
                                    + left + " and " + right, bin.position());
                    return false;
                }
                // result type: promoted left operand
                attribution.put(bin, unaryNumericPromotion(left));
                return true;
            }
            case LOGICAL_AND, LOGICAL_OR -> {
                if (!isBoolean(left) || !isBoolean(right)) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "operator '&&'/'||' requires boolean operands, found "
                                    + left + " and " + right, bin.position());
                    return false;
                }
                attribution.put(bin, TypeDescriptor.BOOLEAN);
                return true;
            }
            case INSTANCEOF -> {
                error(DiagnosticCode.INTERNAL_ERROR,
                        "instanceof is parsed as a postfix expression; binary path reached",
                        bin.position());
                return false;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Numeric promotion rules

    /** Unary numeric promotion (JLS 5.6.1). */
    private TypeDescriptor unaryNumericPromotion(TypeDescriptor type) {
        return switch (type.descriptor()) {
            case "B", "S", "C", "I" -> TypeDescriptor.INT;
            case "J" -> TypeDescriptor.LONG;
            case "F" -> TypeDescriptor.FLOAT;
            case "D" -> TypeDescriptor.DOUBLE;
            default -> type;
        };
    }

    /** Binary numeric promotion (JLS 5.6.2). */
    private TypeDescriptor binaryNumericPromotion(TypeDescriptor left, TypeDescriptor right) {
        String l = left.descriptor();
        String r = right.descriptor();
        if ("D".equals(l) || "D".equals(r)) {
            return TypeDescriptor.DOUBLE;
        }
        if ("F".equals(l) || "F".equals(r)) {
            return TypeDescriptor.FLOAT;
        }
        if ("J".equals(l) || "J".equals(r)) {
            return TypeDescriptor.LONG;
        }
        return TypeDescriptor.INT;
    }

    // ------------------------------------------------------------------
    // Type predicates and assignability

    private boolean isNumeric(TypeDescriptor t) {
        if (t == null) {
            return false;
        }
        return switch (t.descriptor()) {
            case "B", "S", "I", "J", "F", "D", "C" -> true;
            default -> false;
        };
    }

    private boolean isIntegral(TypeDescriptor t) {
        if (t == null) {
            return false;
        }
        return switch (t.descriptor()) {
            case "B", "S", "I", "J", "C" -> true;
            default -> false;
        };
    }

    private boolean isBoolean(TypeDescriptor t) {
        return t != null && "Z".equals(t.descriptor());
    }

    private boolean isStringType(TypeDescriptor t) {
        return t != null && "Ljava/lang/String;".equals(t.descriptor());
    }

    /**
     * Widening primitive conversion and reference assignability (identical
     * descriptors for M2; subtyping arrives with the inheritance milestone).
     */
    /** Wrapper class of a primitive descriptor, null when not a wrapper. */
    private String wrapperOfPrimitive(String primitive) {
        return switch (primitive) {
            case "B" -> "java/lang/Byte";
            case "S" -> "java/lang/Short";
            case "I" -> "java/lang/Integer";
            case "J" -> "java/lang/Long";
            case "F" -> "java/lang/Float";
            case "D" -> "java/lang/Double";
            case "C" -> "java/lang/Character";
            case "Z" -> "java/lang/Boolean";
            default -> null;
        };
    }

    /** Primitive descriptor a wrapper unboxes to, null when not a wrapper. */
    private String unboxedPrimitive(String wrapperDescriptor) {
        if (wrapperDescriptor == null || !wrapperDescriptor.startsWith("L")) {
            return null;
        }
        String internal = wrapperDescriptor.substring(1, wrapperDescriptor.length() - 1);
        return switch (internal) {
            case "java/lang/Byte" -> "B";
            case "java/lang/Short" -> "S";
            case "java/lang/Integer" -> "I";
            case "java/lang/Long" -> "J";
            case "java/lang/Float" -> "F";
            case "java/lang/Double" -> "D";
            case "java/lang/Character" -> "C";
            case "java/lang/Boolean" -> "Z";
            default -> null;
        };
    }

    private boolean isAssignable(TypeDescriptor target, TypeDescriptor value) {
        if (target == null || value == null) {
            return false;
        }
        if (target.equals(value)) {
            return true;
        }
        String t = target.descriptor();
        String v = value.descriptor();
        boolean tPrimitive = t.length() == 1 && t.charAt(0) != 'L' && t.charAt(0) != '[';
        boolean vPrimitive = v.length() == 1 && v.charAt(0) != 'L' && v.charAt(0) != '[';
        if (tPrimitive && vPrimitive) {
            return rankOf(t) >= rankOf(v);
        }
        // boxing: primitive value assigned to its wrapper (Integer n = 41)
        if (!vPrimitive && tPrimitive) {
            // unboxing: wrapper value assigned to a compatible primitive
            // (int m = num): the wrapper must unbox to a widening-compatible
            String unboxed = unboxedPrimitive(v);
            return unboxed != null && rankOf(t) >= rankOf(unboxed);
        }
        if (vPrimitive && !tPrimitive) {
            String wrapper = wrapperOfPrimitive(v);
            if (wrapper == null) {
                return false;
            }
            if (("L" + wrapper + ";").equals(t)) {
                return true; // exact wrapper
            }
            // int constant in short/byte range to their wrapper
            // (Short sh = 7, Byte by = 3): narrowing constant conversion
            if (v.equals("I") && "Ljava/lang/Short;".equals(t)) {
                return true;
            }
            if (v.equals("I") && "Ljava/lang/Byte;".equals(t)) {
                return true;
            }
            // boxing to a SUPERTYPE of the wrapper (Object, Number...):
            // walk the wrapper's hierarchy for the target class
            String targetInternal = t.startsWith("L")
                    ? t.substring(1, t.length() - 1) : null;
            if (targetInternal != null) {
                ClassMetadata current = lookup(wrapper);
                int depth = 0;
                while (current != null && depth < 64) {
                    if (current.internalName().equals(targetInternal)) {
                        return true;
                    }
                    for (String iface : current.interfaces()) {
                        if (iface.equals(targetInternal)) {
                            return true;
                        }
                    }
                    String superName = current.superName();
                    if (superName == null) {
                        return false;
                    }
                    current = lookup(superName);
                    depth++;
                }
            }
            return false;
        }
        // erased generic returns: Object assigns to any reference type
        // (unchecked conversion, javac allows with a warning)
        if ("Ljava/lang/Object;".equals(v) && (t.startsWith("L") || t.startsWith("["))) {
            return true;
        }
        // any reference assigns to Object (upcast)
        if ("Ljava/lang/Object;".equals(t) && (v.startsWith("L") || v.startsWith("["))) {
            return true;
        }
        // a class implementing an interface assigns to the interface
        if (t.startsWith("L") && v.startsWith("L") && !t.equals(v)) {
            String targetInternal = t.substring(1, t.length() - 1);
            String valueInternal = v.substring(1, v.length() - 1);
            if (implementsInterface(valueInternal, targetInternal)) {
                return true;
            }
        }
        // reference assignability: identical, or value's class is a subtype
        // of target's class — walks the classpath hierarchy including
        // implemented and inherited interfaces
        if (t.startsWith("L") && v.startsWith("L")) {
            if (t.equals(v)) {
                return true;
            }
            String targetClass = t.substring(1, t.length() - 1);
            String valueClass = v.substring(1, v.length() - 1);
            java.util.Set<String> visited = new java.util.HashSet<>();
            java.util.ArrayDeque<String> queue = new java.util.ArrayDeque<>();
            queue.add(valueClass);
            visited.add(valueClass);
            while (!queue.isEmpty()) {
                String current = queue.poll();
                if (current == null) {
                    continue;
                }
                if (current.equals(targetClass)) {
                    return true;
                }
                ClassMetadata metadata = classpathLookup(current);
                if (metadata == null) {
                    continue;
                }
                String superOf = metadata.superName();
                if (superOf != null && visited.add(superOf)) {
                    queue.add(superOf);
                }
                for (String interfaceName : metadata.interfaces()) {
                    if (interfaceName != null && visited.add(interfaceName)) {
                        queue.add(interfaceName);
                    }
                }
            }
            return false;
        }
        return target.descriptor().equals(value.descriptor());
    }

    private int rankOf(String descriptor) {
        return switch (descriptor) {
            case "B" -> 1;
            case "S", "C" -> 2;
            case "I" -> 3;
            case "J" -> 4;
            case "F" -> 5;
            case "D" -> 6;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------
    // Field access / method calls

    private boolean analyzeFieldAccess(io.jocompiler.frontend.ast.expr.FieldAccessExpression fa,
                                       Scope scope, Attribution attribution) {
        boolean ok = analyzeExpression(fa.receiver(), scope, attribution);
        if (!ok) {
            return false;
        }
        TypeDescriptor receiverType = attribution.get(fa.receiver());
        // array .length is an array-length access, not a field
        if (receiverType != null && receiverType.descriptor().startsWith("[")) {
            if ("length".equals(fa.name())) {
                attribution.put(fa, TypeDescriptor.INT);
                return true;
            }
            error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                    "arrays have no member '" + fa.name() + "'", fa.position());
            return false;
        }
        if (receiverType == null || receiverType.internalClassName() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "cannot access field '" + fa.name() + "' on non-class receiver", fa.position());
            return false;
        }
        String owner = receiverType.internalClassName();
        // the class under compilation resolves through the symbol table
        if (owner.equals(symbols.internalName())) {
            ClassSymbolTable.Member field = symbols.resolveField(fa.name());
            if (field == null) {
                error(DiagnosticCode.SEM_UNDEFINED_SYMBOL,
                        "no field '" + fa.name() + "' in " + owner, fa.position());
                return false;
            }
            attribution.put(fa, new TypeDescriptor(field.descriptor()));
            return true;
        }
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
        if (!field.isPublic() && !owner.equals(classInternalName) && !samePackage(owner)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "field '" + fa.name() + "' in " + owner + " is not visible", fa.position());
            return false;
        }
        attribution.put(fa, new TypeDescriptor(field.descriptor()));
        return true;
    }

    private boolean analyzeMethodCall(MethodInvocationExpression call, Scope scope,
                                      Attribution attribution) {
        if (call.receiver() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "unqualified method calls require 'this' (not supported before M3)",
                    call.position());
            return false;
        }
        boolean ok = analyzeExpression(call.receiver(), scope, attribution);
        if (!ok) {
            return false;
        }
        TypeDescriptor receiverType = attribution.get(call.receiver());
        if (receiverType == null || receiverType.internalClassName() == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "cannot invoke '" + call.name() + "' on non-class receiver", call.position());
            return false;
        }
        String owner = receiverType.internalClassName();
        if (owner.equals(symbols.internalName())) {
            // method on an instance of the class under compilation
            StringBuilder params = new StringBuilder("(");
            for (Expression arg : call.arguments()) {
                boolean argOk = analyzeExpression(arg, scope, attribution);
                if (!argOk) {
                    return false;
                }
                TypeDescriptor argType = attribution.get(arg);
                if (argType == null) {
                    error(DiagnosticCode.SEM_TYPE_MISMATCH,
                            "argument type could not be determined", arg.position());
                    return false;
                }
                params.append(argType.descriptor());
            }
            params.append(")");
            ClassSymbolTable.Member method = symbols.resolveMethod(call.name(), params.toString());
            if (method == null) {
                error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                        "no method '" + call.name() + "' with parameters " + params
                                + " in " + owner, call.position());
                return false;
            }
            String returnDescriptor = method.descriptor()
                    .substring(method.descriptor().indexOf(')') + 1);
            attribution.put(call, new TypeDescriptor(returnDescriptor));
            attribution.put("callDescriptor:" + System.identityHashCode(call),
                    new TypeDescriptor(method.descriptor()));
            return true;
        }
        ClassMetadata ownerClass = lookup(owner);
        if (ownerClass == null) {
            error(DiagnosticCode.CP_CLASS_NOT_FOUND,
                    "class " + owner + " is not on the classpath", call.position());
            return false;
        }
        StringBuilder methodDescriptor = new StringBuilder("(");
        for (Expression arg : call.arguments()) {
            boolean argOk = analyzeExpression(arg, scope, attribution);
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

        ClassMetadata.Member method = resolveMethod(ownerClass, call.name(),
                methodDescriptor.toString(), call, attribution);
        if (method == null) {
            error(DiagnosticCode.SEM_INVALID_METHOD_CALL,
                    "no method '" + call.name() + "' applicable for (" + methodDescriptor
                            + ") in " + owner, call.position());
            return false;
        }
        if (!method.isPublic() && !owner.equals(classInternalName) && !samePackage(owner)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "method '" + call.name() + "' in " + owner + " is not visible", call.position());
            return false;
        }
        String returnDescriptor = methodReturnDescriptor(method.descriptor());
        // generics: when the receiver is a parameterized type and the method
        // returns the erased Object, substitute the receiver's first type
        // argument (erasure semantics: the compiler inserts the cast)
        String typeArgument = parameterizedReceiverArgument(call, attribution);
        // per-position substitution: when the method's return type is the
        // class's Nth type parameter, use the receiver's Nth declared arg
        int returnPosition = genericReturnPosition(call, attribution);
        // classpath collections: well-known generic returns by receiver
        // kind (Map.get -> V=arg1, List.get -> E=arg0)
        if (returnPosition < 0 && returnDescriptor.equals("Ljava/lang/Object;")) {
            returnPosition = classpathGenericReturnPosition(call, attribution);
        }
        if (returnPosition >= 0 && returnDescriptor.equals("Ljava/lang/Object;")) {
            java.util.List<String> allArgs = declaredParameterizedArgs.get(
                    call.receiver() instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression rid
                            ? rid.name() : null);
            if (allArgs != null && returnPosition < allArgs.size()) {
                String positionArg = allArgs.get(returnPosition);
                attribution.put(call, new TypeDescriptor(positionArg));
                attribution.put("castAfterCall:" + System.identityHashCode(call),
                        TypeDescriptor.BOOLEAN);
                callDescriptors.put(call, new TypeDescriptor(method.descriptor()));
                attribution.put("callDescriptor:" + System.identityHashCode(call),
                        new TypeDescriptor(method.descriptor()));
            }
        }
        if (attribution.get(call) == null) {
            if (typeArgument != null && returnDescriptor.equals("Ljava/lang/Object;")) {
                attribution.put(call, new TypeDescriptor(typeArgument));
                attribution.put("castAfterCall:" + System.identityHashCode(call),
                        TypeDescriptor.BOOLEAN);
            } else {
                attribution.put(call, new TypeDescriptor(returnDescriptor));
            }
        }
        callDescriptors.put(call, new TypeDescriptor(method.descriptor()));
        attribution.put("callDescriptor:" + System.identityHashCode(call),
                new TypeDescriptor(method.descriptor()));
        // static members resolved through a class qualifier lower to
        // invokestatic (no receiver on the stack)
        if (method.isStatic()) {
            attribution.put("staticMethod:" + System.identityHashCode(call),
                    TypeDescriptor.BOOLEAN);
        }
        // interface-typed receiver: the call lowers to invokeinterface
        ClassMetadata receiverClass = lookup(receiverType.internalClassName());
        if (receiverClass != null && receiverClass.isInterface()) {
            attribution.put("interfaceMethod:" + System.identityHashCode(call),
                    TypeDescriptor.BOOLEAN);
        }
        return true;
    }

    /**
     * Returns the first type-argument descriptor of the receiver's declared
     * parameterized type, or null when not parameterized (M5 subset).
     */
    /** Position of the method's return type in the declaring class's
     *  type parameters, -1 when not a type parameter. Uses the batch's AST. */
    private int genericReturnPosition(MethodInvocationExpression call, Attribution attribution) {
        if (currentUnit == null) {
            return -1;
        }
        // the declaring class is the RECEIVER's static type (p of type
        // Pair -> look up Pair's declaration), not the receiver's name
        TypeDescriptor receiverType = attribution.get(call.receiver());
        if (Boolean.getBoolean("jo.debug.genpos")) {
            System.err.println("genpos recv=" + receiverType + " name=" + call.name());
        }
        if (receiverType == null || receiverType.internalClassName() == null) {
            return -1;
        }
        String internal = receiverType.internalClassName();
        String className = internal.contains("/")
                ? internal.substring(internal.lastIndexOf('/') + 1) : internal;
        java.util.List<io.jocompiler.frontend.ast.ClassDeclaration> scan;
        scan = BATCH_TYPES.isEmpty() ? java.util.List.copyOf(currentUnit.types()) : BATCH_TYPES;
        for (io.jocompiler.frontend.ast.ClassDeclaration type : scan) {
            if (!type.name().equals(className)
                    || type.typeParameters() == null || type.typeParameters().isEmpty()) {
                continue;
            }
            java.util.List<String> params = type.typeParameters();
            for (io.jocompiler.frontend.ast.MethodDeclaration method : type.methods()) {
                if (!method.name().equals(call.name())) {
                    continue;
                }
                String returnTypeName = method.returnType().name();
                int position = params.indexOf(returnTypeName);
                if (position >= 0) {
                    if (Boolean.getBoolean("jo.debug.genpos")) {
                        System.err.println("genpos " + method.name()
                                + " -> " + position + " params=" + params);
                    }
                    return position;
                }
            }
        }
        return -1;
    }

    /** Position of a known JDK collection method's generic return in the
     *  receiver's type argument list, -1 otherwise. */
    private int classpathGenericReturnPosition(MethodInvocationExpression call,
                                                Attribution attribution) {
        TypeDescriptor receiverType = attribution.get(call.receiver());
        if (receiverType == null || receiverType.internalClassName() == null) {
            return -1;
        }
        String owner = receiverType.internalClassName();
        boolean isMap = owner.equals("java/util/HashMap") || owner.equals("java/util/Map")
                || owner.equals("java/util/TreeMap") || owner.equals("java/util/LinkedHashMap");
        boolean isList = owner.equals("java/util/ArrayList") || owner.equals("java/util/List")
                || owner.equals("java/util/LinkedList");
        if (!isMap && !isList) {
            return -1;
        }
        switch (call.name()) {
            case "get", "remove", "put", "getOrDefault", "putIfAbsent" -> {
                return isMap ? 1 : 0;
            }
            default -> {
                return -1;
            }
        }
    }

    private String parameterizedReceiverArgument(MethodInvocationExpression call,
                                                 Attribution attribution) {
        if (!(call.receiver() instanceof IdentifierExpression id)) {
            return null;
        }
        String declared = declaredParameterizedTypes.get(id.name());
        return declared;
    }

    /**
     * True when the switch expression covers every constant of the enum
     * selector type (exhaustive: no default needed).
     */
    private boolean isExhaustiveEnumSwitch(io.jocompiler.frontend.ast.expr.SwitchExpression se,
                                           TypeDescriptor selectorType) {
        if (!isEnumType(selectorType)) {
            return false;
        }
        ClassMetadata enumClass = lookup(selectorType.internalClassName());
        if (enumClass == null) {
            return false;
        }
        java.util.Set<String> constants = new java.util.HashSet<>();
        for (ClassMetadata.Member f : enumClass.fields()) {
            // ACC_STATIC and ACC_ENUM(0x4000): real constants only ($VALUES
            // and other static fields excluded)
            if ((f.flags() & 0x0008) != 0 && (f.flags() & 0x4000) != 0) {
                constants.add(f.name());
            }
        }
        for (var c : se.cases) {
            if (c.constant instanceof io.jocompiler.frontend.ast.expr.IdentifierExpression idc) {
                constants.remove(idc.name());
            } else if (c.constant
                    instanceof io.jocompiler.frontend.ast.expr.FieldAccessExpression fac) {
                constants.remove(fac.name());
            }
        }
        return constants.isEmpty();
    }

    /** Map of local name -> first type-argument descriptor (M5 generics). */
    private final Map<String, String> declaredParameterizedTypes = new HashMap<>();
    /** All declared type arguments per local, for per-position substitution. */
    private final Map<String, java.util.List<String>> declaredParameterizedArgs = new HashMap<>();

    /**
     * Method resolution: exact descriptor, then the java.lang.Object fallback
     * for one reference argument, then per-argument numeric widening
     * (M2 subset of JLS strict invocation).
     */
    private ClassMetadata.Member resolveMethod(ClassMetadata owner, String name,
                                               String argsDescriptor,
                                               MethodInvocationExpression call,
                                               Attribution attribution) {
        // walk the superclass chain: the method may be inherited (e.g.
        // ordinal() from java/lang/Enum on a compiled enum)
        ClassMetadata current = owner;
        int depth = 0;
        while (current != null && depth < 64) {
            ClassMetadata.Member method = current.findMethod(name, argsDescriptor + "V");
            if (method == null) {
                method = findFlexibleMatch(current, name, argsDescriptor, call, attribution);
            }
            if (method == null) {
                method = findWideningMatch(current, name, argsDescriptor, call, attribution);
            }
            if (method != null) {
                return method;
            }
            String superName = current.superName();
            if (superName == null) {
                break;
            }
            current = lookup(superName);
            depth++;
        }
        // default methods: walk the interfaces of the receiver's class
        // (and its supers) — a concrete method of the interface resolves
        java.util.Set<String> visited = new java.util.HashSet<>();
        java.util.ArrayDeque<ClassMetadata> queue = new java.util.ArrayDeque<>();
        queue.add(owner);
        while (!queue.isEmpty()) {
            ClassMetadata cls = queue.poll();
            if (cls == null || !visited.add(cls.internalName())) {
                continue;
            }
            for (String ifaceName : cls.interfaces()) {
                ClassMetadata iface = lookup(ifaceName);
                if (iface == null) {
                    continue;
                }
                // match by name + parameter list: any return type
                ClassMetadata.Member method = iface.findMethodByParams(name, argsDescriptor);
                if (method != null) {
                    return method;
                }
                queue.add(iface);
            }
            if (cls.superName() != null) {
                ClassMetadata sup = lookup(cls.superName());
                if (sup != null) {
                    queue.add(sup);
                }
            }
        }
        return null;
    }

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

    private ClassMetadata.Member findWideningMatch(ClassMetadata owner, String name,
                                                   String argsDescriptor,
                                                   MethodInvocationExpression call,
                                                   Attribution attribution) {
        List<ClassMetadata.Member> candidates = new ArrayList<>();
        List<String> argTokens = descriptorTokens(argsDescriptor);
        for (ClassMetadata.Member m : owner.methods()) {
            if (!m.name().equals(name)) {
                continue;
            }
            String params = methodParametersDescriptor(m.descriptor());
            List<String> paramTokens = descriptorTokens(params);
            if (paramTokens.size() != argTokens.size()) {
                continue;
            }
            boolean matches = true;
            for (int i = 0; i < paramTokens.size() && matches; i++) {
                String want = paramTokens.get(i);
                String have = argTokens.get(i);
                if (want.equals(have)) {
                    continue;
                }
                boolean wantRef = want.startsWith("L") || want.startsWith("[");
                boolean haveRef = have.startsWith("L") || have.startsWith("[");
                if (wantRef && !haveRef && have.length() == 1) {
                    // boxing: primitive arg to a reference param the wrapper
                    // extends/implements (f(5) with f(Number))
                    String wrapper = wrapperOfPrimitive(have);
                    if (wrapper == null
                            || !referenceArgAssignable(owner, want, "L" + wrapper + ";")) {
                        matches = false;
                    }
                    continue;
                }
                if (wantRef != haveRef) {
                    matches = false;
                    continue;
                }
                if (wantRef) {
                    // reference param: the arg must be assignable to it
                    if (!referenceArgAssignable(owner, want, have)) {
                        matches = false;
                    }
                    continue;
                }
                // primitives: widening only (int -> long)
                if (rankOf(want) < rankOf(have)) {
                    matches = false;
                }
            }
            if (matches) {
                candidates.add(m);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        // several overloads (inherited re-declarations): prefer the first —
        // the reader lists the class's own methods before the supers', and
        // the class's own overload is the most specific resolution
        return candidates.get(0);
    }

    /** Splits a parameter descriptor into per-argument descriptor tokens. */
    private List<String> descriptorTokens(String paramsDescriptor) {
        List<String> tokens = new ArrayList<>();
        int i = 1; // skip '('
        while (i < paramsDescriptor.length() && paramsDescriptor.charAt(i) != ')') {
            int start = i;
            while (paramsDescriptor.charAt(i) == '[') {
                i++;
            }
            if (paramsDescriptor.charAt(i) == 'L') {
                i = paramsDescriptor.indexOf(';', i) + 1;
            } else {
                i++;
            }
            tokens.add(paramsDescriptor.substring(start, i));
        }
        return tokens;
    }

    /** True when arg descriptor is assignable to a reference param. */
    private boolean referenceArgAssignable(ClassMetadata owner, String paramDescriptor,
                                            String argDescriptor) {
        if (!paramDescriptor.startsWith("L") || !argDescriptor.startsWith("L")) {
            return false;
        }
        if (paramDescriptor.equals(argDescriptor)) {
            return true;
        }
        String paramClass = paramDescriptor.substring(1, paramDescriptor.length() - 1);
        String argClass = argDescriptor.substring(1, argDescriptor.length() - 1);
        // simple source names resolve through java.lang / classpath
        if (lookup(paramClass) == null && lookup("java/lang/" + paramClass) != null) {
            paramClass = "java/lang/" + paramClass;
        }
        // walk the arg's supertypes: interfaces included
        ClassMetadata current = lookup(argClass);
        int depth = 0;
        while (current != null && depth < 64) {
            if (current.internalName().equals(paramClass)) {
                return true;
            }
            for (String iface : current.interfaces()) {
                if (iface.equals(paramClass)) {
                    return true;
                }
                ClassMetadata ifaceMeta = lookup(iface);
                int d2 = 0;
                while (ifaceMeta != null && d2 < 64) {
                    if (paramClass.equals(ifaceMeta.internalName())) {
                        return true;
                    }
                    String sup = ifaceMeta.superName();
                    if (sup == null) {
                        break;
                    }
                    ifaceMeta = lookup(sup);
                    d2++;
                }
            }
            String superName = current.superName();
            if (superName == null) {
                return false;
            }
            current = lookup(superName);
            depth++;
        }
        return false;
    }

    private boolean isReferenceArg(Expression arg, Attribution attribution) {
        TypeDescriptor t = attribution.get(arg);
        return t != null && t.isReference();
    }

    private String methodParametersDescriptor(String descriptor) {
        int end = descriptor.indexOf(')');
        return descriptor.substring(0, end + 1);
    }

    private String methodReturnDescriptor(String descriptor) {
        int end = descriptor.indexOf(')');
        return descriptor.substring(end + 1);
    }

    // ------------------------------------------------------------------
    // Helpers

    private TypeDescriptor sourceTypeToDescriptor(String name, int dims) {
        // generic type parameter: erased to Object (M5 subset: uppercase
        // single-letter names like T, E, K, V, R)
        if (name != null && name.length() == 1 && Character.isUpperCase(name.charAt(0))) {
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
            default -> {
                // resolve the class through the unit imports and the
                // classpath before falling back to the raw name
                String resolved = resolveClassName(name);
                yield resolved != null
                        ? TypeDescriptor.ofClass(resolved)
                        : TypeDescriptor.ofClass(name.replace('.', '/'));
            }
        };
        TypeDescriptor result = base;
        for (int i = 0; i < dims; i++) {
            result = TypeDescriptor.arrayOf(result);
        }
        return result;
    }

    private ClassMetadata lookup(String internalName) {
        try {
            return classpath.lookup(internalName);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean checkMainMethod(io.jocompiler.frontend.ast.MethodDeclaration method) {
        boolean ok = true;
        var returnType = method.returnType();
        if (!"void".equals(returnType.name()) || returnType.arrayDimensions() != 0) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH, "main must return void",
                    returnType.position());
            ok = false;
        }
        var parameter = method.parameters().get(0);
        if (!"String".equals(parameter.type().name())
                || parameter.type().arrayDimensions() != 1) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH,
                    "main must take String[] (found " + parameter.type().name() + ")",
                    parameter.position());
            ok = false;
        }
        if (!method.hasModifier(Modifier.STATIC) || !method.hasModifier(Modifier.PUBLIC)) {
            error(DiagnosticCode.SEM_TYPE_MISMATCH, "main must be public static",
                    method.position());
            ok = false;
        }
        return ok;
    }

    private void error(DiagnosticCode code, String message, SourcePosition position) {
        diagnostics.report(Diagnostic.of(DiagnosticSeverity.ERROR, DiagnosticCategory.SEMANTIC,
                code, message, position));
    }
}
