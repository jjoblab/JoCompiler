package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Double literal expression. */
public final class DoubleLiteral extends Expression {
    private final double value;

    public DoubleLiteral(io.jocompiler.api.source.SourcePosition position, double value) {
        super(position);
        this.value = value;
    }

    public double value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitDoubleLiteral(this, param);
    }
}
