package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;

/** continue statement (unlabeled in M2). */
public final class ContinueStatement extends Statement {
    public ContinueStatement(io.jocompiler.api.source.SourcePosition position) {
        this(position, null);
    }

    /** Labeled form: the loop label this break/continue targets. */
    public ContinueStatement(io.jocompiler.api.source.SourcePosition position, String label) {
        super(position);
        this.label = label;
    }

    private final String label;

    public String label() {
        return label;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitContinueStatement(this, param);
    }
}
