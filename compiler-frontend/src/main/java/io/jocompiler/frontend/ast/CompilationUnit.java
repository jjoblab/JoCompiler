package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

/**
 * Root of the tree: one compilation unit (one source file).
 */
public final class CompilationUnit extends AstNode {
    private final String packageName;
    private final String className;
    private final ClassDeclaration type;
    /** Every top-level type of this unit (M6: multi-class files). */
    private final java.util.List<ClassDeclaration> types;
    /** Single-type imports (dotted names); on-demand imports end with ".*". */
    private final java.util.List<String> imports;

    public CompilationUnit(SourcePosition position, String packageName, ClassDeclaration type) {
        this(position, packageName, type,
                type == null ? java.util.List.of() : java.util.List.of(type));
    }

    /** Multi-type form: the first type is the primary one. */
    public CompilationUnit(SourcePosition position, String packageName,
                            ClassDeclaration type, java.util.List<ClassDeclaration> types) {
        this(position, packageName, type, types, java.util.List.of());
    }

    /** Full form with the unit's import list. */
    public CompilationUnit(SourcePosition position, String packageName,
                            ClassDeclaration type, java.util.List<ClassDeclaration> types,
                            java.util.List<String> imports) {
        super(position);
        this.packageName = packageName;
        this.type = type;
        this.types = java.util.List.copyOf(types);
        this.imports = java.util.List.copyOf(imports);
        this.className = type == null ? null : type.name();
    }

    /** Package name, empty string for the default package. */
    public String packageName() {
        return packageName == null ? "" : packageName;
    }

    /** The primary top-level class declared in this unit. */
    public ClassDeclaration type() {
        return type;
    }

    /** Single-type and on-demand ("x.y.*") imports of this unit. */
    public java.util.List<String> imports() {
        return imports;
    }

    /** All top-level types declared in this unit. */
    public java.util.List<ClassDeclaration> types() {
        return types;
    }

    /** Fully qualified binary name, e.g. {@code demo.HelloWorld}. */
    public String qualifiedName() {
        String name = type == null ? "<error>" : type.name();
        return packageName == null || packageName.isEmpty() ? name : packageName + "." + name;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitCompilationUnit(this, param);
    }
}
