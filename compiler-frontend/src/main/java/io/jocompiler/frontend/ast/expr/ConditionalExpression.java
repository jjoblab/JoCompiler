package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Conditional expression: {@code condition ? thenValue : elseValue}. */
public final class ConditionalExpression extends Expression {
    private final Expression condition;
    private final Expression thenValue;
    private final Expression elseValue;

    public ConditionalExpression(io.jocompiler.api.source.SourcePosition position,
                                 Expression condition, Expression thenValue, Expression elseValue) {
        super(position);
        this.condition = condition;
        this.thenValue = thenValue;
        this.elseValue = elseValue;
    }

    public Expression condition() {
        return condition;
    }

    public Expression thenValue() {
        return thenValue;
    }

    public Expression elseValue() {
        return elseValue;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitConditionalExpression(this, param);
    }
}
