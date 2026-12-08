package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/**
 * Field access or qualified name: {@code receiver.name}.
 */
public final class FieldAccessExpression extends Expression {
    private final Expression receiver;
    private final String name;

    public FieldAccessExpression(io.jocompiler.api.source.SourcePosition position,
                                 Expression receiver, String name) {
        super(position);
        this.receiver = receiver;
        this.name = name;
    }

    public Expression receiver() {
        return receiver;
    }

    public String name() {
        return name;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitFieldAccessExpression(this, param);
    }
}
