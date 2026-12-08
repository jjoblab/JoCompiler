package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** The {@code this} reference. */
public final class ThisExpression extends Expression {
    public ThisExpression(io.jocompiler.api.source.SourcePosition position) {
        super(position);
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitThisExpression(this, param);
    }
}
