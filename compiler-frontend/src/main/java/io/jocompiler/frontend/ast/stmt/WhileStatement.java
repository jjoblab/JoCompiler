package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Statement;

/** while and do-while loops. */
public final class WhileStatement extends Statement {
    private final Expression condition;
    private final Statement body;
    private final boolean doWhile;

    public WhileStatement(io.jocompiler.api.source.SourcePosition position,
                          Expression condition, Statement body, boolean doWhile) {
        super(position);
        this.condition = condition;
        this.body = body;
        this.doWhile = doWhile;
    }

    public Expression condition() {
        return condition;
    }

    public Statement body() {
        return body;
    }

    public boolean isDoWhile() {
        return doWhile;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitWhileStatement(this, param);
    }
}
