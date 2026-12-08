package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Float literal expression. */
public final class FloatLiteral extends Expression {
    private final float value;

    public FloatLiteral(io.jocompiler.api.source.SourcePosition position, float value) {
        super(position);
        this.value = value;
    }

    public float value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitFloatLiteral(this, param);
    }
}
