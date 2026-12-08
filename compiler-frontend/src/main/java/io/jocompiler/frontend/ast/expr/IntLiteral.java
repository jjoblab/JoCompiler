package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Integer literal expression (int; fits as parsed). */
public final class IntLiteral extends Expression {
    private final int value;

    public IntLiteral(io.jocompiler.api.source.SourcePosition position, int value) {
        super(position);
        this.value = value;
    }

    public int value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitIntLiteral(this, param);
    }
}
