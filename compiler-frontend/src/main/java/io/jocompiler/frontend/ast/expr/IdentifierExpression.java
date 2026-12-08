package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Simple name reference (identifier). */
public final class IdentifierExpression extends Expression {
    private final String name;

    public IdentifierExpression(io.jocompiler.api.source.SourcePosition position, String name) {
        super(position);
        this.name = name;
    }

    public String name() {
        return name;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitIdentifierExpression(this, param);
    }
}
