package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Boolean literal (true / false). */
public final class BooleanLiteral extends Expression {
    private final boolean value;

    public BooleanLiteral(io.jocompiler.api.source.SourcePosition position, boolean value) {
        super(position);
        this.value = value;
    }

    public boolean value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitBooleanLiteral(this, param);
    }
}
