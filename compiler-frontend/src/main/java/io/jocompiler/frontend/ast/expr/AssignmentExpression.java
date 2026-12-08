package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

/**
 * Assignment expression: {@code target = value}. Compound assignments
 * are lowered by the frontend to binary ops on assignment in later
 * milestones; M1 parses only plain assignment.
 */
public final class AssignmentExpression extends Expression {
    private final Expression target;
    private final Expression value;

    public AssignmentExpression(io.jocompiler.api.source.SourcePosition position,
                                Expression target, Expression value) {
        super(position);
        this.target = target;
        this.value = value;
    }

    public Expression target() {
        return target;
    }

    public Expression value() {
        return value;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitAssignmentExpression(this, param);
    }
}
