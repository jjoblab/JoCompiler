package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Array element access: {@code array[index]}. */
public final class ArrayAccessExpression extends Expression {
    private final Expression array;
    private final Expression index;

    public ArrayAccessExpression(io.jocompiler.api.source.SourcePosition position,
                                 Expression array, Expression index) {
        super(position);
        this.array = array;
        this.index = index;
    }

    public Expression array() {
        return array;
    }

    public Expression index() {
        return index;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitArrayAccessExpression(this, param);
    }
}
