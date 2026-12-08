package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/**
 * A unary operation: {@code -x}, {@code !x}, {@code +x}, {@code ~x},
 * prefix {@code ++x}/{@code --x} and postfix {@code x++}/{@code x--}.
 */
public final class UnaryExpression extends Expression {
    public enum Operator {
        PLUS, MINUS, NOT, BIT_NOT,
        PREFIX_INCREMENT, PREFIX_DECREMENT,
        POSTFIX_INCREMENT, POSTFIX_DECREMENT
    }

    private final Operator operator;
    private final Expression operand;
    private final boolean postfix;

    public UnaryExpression(io.jocompiler.api.source.SourcePosition position,
                           Operator operator, Expression operand, boolean postfix) {
        super(position);
        this.operator = operator;
        this.operand = operand;
        this.postfix = postfix;
    }

    public Operator operator() {
        return operator;
    }

    public Expression operand() {
        return operand;
    }

    public boolean isPostfix() {
        return postfix;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitUnaryExpression(this, param);
    }
}
