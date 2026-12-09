package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** The {@code super} reference: receiver of {@code super.member}. */
public final class SuperExpression extends Expression {
    public SuperExpression(io.jocompiler.api.source.SourcePosition position) {
        super(position);
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitSuperExpression(this, param);
    }
}
