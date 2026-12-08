package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;

import java.util.List;

/** A block: a sequence of statements in braces. */
public final class BlockStatement extends Statement {
    private final List<Statement> statements;

    public BlockStatement(io.jocompiler.api.source.SourcePosition position, List<Statement> statements) {
        super(position);
        this.statements = List.copyOf(statements);
    }

    public List<Statement> statements() {
        return statements;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitBlockStatement(this, param);
    }
}
