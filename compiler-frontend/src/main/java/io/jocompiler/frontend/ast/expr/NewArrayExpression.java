package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.TypeReference;

import java.util.List;

/** Array creation: {@code new T[size]}. */
public final class NewArrayExpression extends Expression {
    private final TypeReference elementType;
    private final List<Expression> dimensions;

    public NewArrayExpression(io.jocompiler.api.source.SourcePosition position,
                              TypeReference elementType, List<Expression> dimensions) {
        super(position);
        this.elementType = elementType;
        // trailing empty dims are stored as nulls (new T[n][])
        this.dimensions = new java.util.ArrayList<>(dimensions);
    }

    /** Element type as written (primitives or class names). */
    public TypeReference elementType() {
        return elementType;
    }

    public List<Expression> dimensions() {
        return dimensions;
    }

    /** Initializer elements when {@code new T[] {…}}; null otherwise. */
    public io.jocompiler.frontend.ast.expr.ArrayInitializerExpression initializer() {
        return null;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitNewArrayExpression(this, param);
    }
}
