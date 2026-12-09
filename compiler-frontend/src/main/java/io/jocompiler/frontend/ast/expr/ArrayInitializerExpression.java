package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

import java.util.List;

/** Array initializer: {@code {1, 2, 3}} or nested {@code {{1}, {2, 3}}}. */
public final class ArrayInitializerExpression extends Expression {
    private final List<Expression> elements;

    public ArrayInitializerExpression(io.jocompiler.api.source.SourcePosition position,
                                      List<Expression> elements) {
        super(position);
        this.elements = List.copyOf(elements);
    }

    /** Element expressions (each itself an initializer for nested arrays). */
    public List<Expression> elements() {
        return elements;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitArrayInitializerExpression(this, param);
    }
}
