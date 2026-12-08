package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.TypeReference;

/** throw statement. */
public final class ThrowStatement extends Statement {
    private final io.jocompiler.frontend.ast.Expression expression;

    public ThrowStatement(io.jocompiler.api.source.SourcePosition position,
                          io.jocompiler.frontend.ast.Expression expression) {
        super(position);
        this.expression = expression;
    }

    public io.jocompiler.frontend.ast.Expression expression() {
        return expression;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitThrowStatement(this, param);
    }
}
