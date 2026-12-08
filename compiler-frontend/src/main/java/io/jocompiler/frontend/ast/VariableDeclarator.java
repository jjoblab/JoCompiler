package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

/**
 * One variable in a declaration: name and optional initializer.
 */
public final class VariableDeclarator extends AstNode {
    private final String name;
    private final Expression initializer;

    public VariableDeclarator(SourcePosition position, String name, Expression initializer) {
        super(position);
        this.name = name;
        this.initializer = initializer;
    }

    public String name() {
        return name;
    }

    public Expression initializer() {
        return initializer;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitVariableDeclarator(this, param);
    }
}
