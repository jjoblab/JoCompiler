package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Long literal expression. */
public final class LongLiteral extends Expression {
    private final long value;

    public LongLiteral(io.jocompiler.api.source.SourcePosition position, long value) {
        super(position);
        this.value = value;
    }

    public long value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitLongLiteral(this, param);
    }
}
