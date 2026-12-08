package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

/**
 * Root of the tree: one compilation unit (one source file).
 */
public final class CompilationUnit extends AstNode {
    private final String packageName;
    private final String className;
    private final ClassDeclaration type;

    public CompilationUnit(SourcePosition position, String packageName, ClassDeclaration type) {
        super(position);
        this.packageName = packageName;
        this.className = type == null ? null : type.name();
        this.type = type;
    }

    /** Package name, empty string for the default package. */
    public String packageName() {
        return packageName == null ? "" : packageName;
    }

    /** The single top-level class declared in this unit (M1 scope). */
    public ClassDeclaration type() {
        return type;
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
