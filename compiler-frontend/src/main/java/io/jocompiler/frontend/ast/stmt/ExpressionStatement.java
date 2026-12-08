package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Statement;

/** Expression statement: {@code expr;}. */
public final class ExpressionStatement extends Statement {
    private final Expression expression;

    public ExpressionStatement(io.jocompiler.api.source.SourcePosition position, Expression expression) {
        super(position);
        this.expression = expression;
    }

    public Expression expression() {
        return expression;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitExpressionStatement(this, param);
    }
}
