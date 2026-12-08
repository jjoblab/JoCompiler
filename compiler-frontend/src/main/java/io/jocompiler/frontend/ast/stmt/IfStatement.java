package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Statement;

/** if / else statement. */
public final class IfStatement extends Statement {
    private final Expression condition;
    private final Statement thenBranch;
    private final Statement elseBranch;

    public IfStatement(io.jocompiler.api.source.SourcePosition position,
                       Expression condition, Statement thenBranch, Statement elseBranch) {
        super(position);
        this.condition = condition;
        this.thenBranch = thenBranch;
        this.elseBranch = elseBranch;
    }

    public Expression condition() {
        return condition;
    }

    public Statement thenBranch() {
        return thenBranch;
    }

    public Statement elseBranch() {
        return elseBranch;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitIfStatement(this, param);
    }
}
