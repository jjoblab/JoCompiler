package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Character literal expression. */
public final class CharLiteral extends Expression {
    private final char value;

    public CharLiteral(io.jocompiler.api.source.SourcePosition position, char value) {
        super(position);
        this.value = value;
    }

    public char value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitCharLiteral(this, param);
    }
}
