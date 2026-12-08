package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/**
 * Compound assignment: {@code target op= value}.
 */
public final class CompoundAssignmentExpression extends Expression {
    public enum Operator {
        PLUS, MINUS, STAR, SLASH, PERCENT,
        AND, OR, XOR, SHL, SHR, USHR
    }

    private final Operator operator;
    private final Expression target;
    private final Expression value;

    public CompoundAssignmentExpression(io.jocompiler.api.source.SourcePosition position,
                                         Operator operator, Expression target, Expression value) {
        super(position);
        this.operator = operator;
        this.target = target;
        this.value = value;
    }

    public Operator operator() {
        return operator;
    }

    public Expression target() {
        return target;
    }

    public Expression value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitCompoundAssignmentExpression(this, param);
    }
}
