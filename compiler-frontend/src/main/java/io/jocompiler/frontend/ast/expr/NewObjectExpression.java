package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/** Object creation: {@code new T(...)}. M1 supports non-array creation. */
public final class NewObjectExpression extends Expression {
    private final String typeName;
    private final java.util.List<Expression> arguments;

    public NewObjectExpression(io.jocompiler.api.source.SourcePosition position,
                               String typeName, java.util.List<Expression> arguments) {
        super(position);
        this.typeName = typeName;
        this.arguments = java.util.List.copyOf(arguments);
    }

    public String typeName() {
        return typeName;
    }

    public java.util.List<Expression> arguments() {
        return arguments;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitNewObjectExpression(this, param);
    }
}
