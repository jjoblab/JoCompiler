package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Statement;

/** return statement, with or without value. */
public final class ReturnStatement extends Statement {
    private final Expression value;

    public ReturnStatement(io.jocompiler.api.source.SourcePosition position, Expression value) {
        super(position);
        this.value = value;
    }

    public Expression value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitReturnStatement(this, param);
    }
}
