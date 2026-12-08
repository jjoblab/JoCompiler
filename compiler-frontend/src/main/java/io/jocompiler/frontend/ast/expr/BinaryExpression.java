package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/**
 * A binary operation. Operators are a closed set in the semantic engine;
 * the parser stores the token type as an int for decoupling.
 */
public final class BinaryExpression extends Expression {
    public enum Operator {
        PLUS, MINUS, STAR, SLASH, PERCENT,
        EQ, NE, LT, GT, LE, GE, INSTANCEOF,
        AND, OR, XOR, SHL, SHR, USHR,
        LOGICAL_AND, LOGICAL_OR
    }

    private final Operator operator;
    private final Expression left;
    private final Expression right;

    public BinaryExpression(io.jocompiler.api.source.SourcePosition position,
                            Operator operator, Expression left, Expression right) {
        super(position);
        this.operator = operator;
        this.left = left;
        this.right = right;
    }

    public Operator operator() {
        return operator;
    }

    public Expression left() {
        return left;
    }

    public Expression right() {
        return right;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitBinaryExpression(this, param);
    }
}
