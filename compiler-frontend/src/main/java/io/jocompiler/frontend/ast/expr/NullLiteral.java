package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Null literal. */
public final class NullLiteral extends Expression {
    public NullLiteral(io.jocompiler.api.source.SourcePosition position) {
        super(position);
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitNullLiteral(this, param);
    }
}
