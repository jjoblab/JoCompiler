package io.jocompiler.frontend.ast.expr;

import io.jocompiler.api.source.SourcePosition;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.TypeReference;

/** A cast expression: {@code (int) 'A'}, {@code (char) 66}, {@code (String) o}. */
public final class CastExpression extends Expression {
    /** Target type of the cast. */
    public final TypeReference type;
    /** Casted expression. */
    public final Expression operand;

    public CastExpression(SourcePosition position, TypeReference type, Expression operand) {
        super(position);
        this.type = type;
        this.operand = operand;
    }

    public <R, P> R accept(io.jocompiler.frontend.ast.AstVisitor<R, P> visitor, P param) {
        return visitor.visitCastExpression(this, param);
    }
}
