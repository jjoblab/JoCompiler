package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.Statement;

import java.util.List;

/**
 * Classic for loop (M1 scope). Enhanced-for is parsed from M2 and uses the
 * same node with an initializer expression instead of a declaration.
 */
public final class ForStatement extends Statement {
    private final Statement initializer;   // LocalVariableStatement or ExpressionStatement or null
    private final Expression condition;   // may be null (infinite)
    private final Expression update;      // may be null
    private final Statement body;

    public ForStatement(io.jocompiler.api.source.SourcePosition position,
                        Statement initializer, Expression condition,
                        Expression update, Statement body) {
        super(position);
        this.initializer = initializer;
        this.condition = condition;
        this.update = update;
        this.body = body;
    }

    public Statement initializer() {
        return initializer;
    }

    public Expression condition() {
        return condition;
    }

    public Expression update() {
        return update;
    }

    public Statement body() {
        return body;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitForStatement(this, param);
    }
}
