package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** String literal expression. The value is the decoded string. */
public final class StringLiteral extends Expression {
    private final String value;

    public StringLiteral(io.jocompiler.api.source.SourcePosition position, String value) {
        super(position);
        this.value = value;
    }

    public String value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitStringLiteral(this, param);
    }
}
