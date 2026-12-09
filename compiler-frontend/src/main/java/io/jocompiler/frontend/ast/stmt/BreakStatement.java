package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;

/** break statement (unlabeled in M2). */
public final class BreakStatement extends Statement {
    public BreakStatement(io.jocompiler.api.source.SourcePosition position) {
        this(position, null);
    }

    /** Labeled form: the loop label this break/continue targets. */
    public BreakStatement(io.jocompiler.api.source.SourcePosition position, String label) {
        super(position);
        this.label = label;
    }

    private final String label;

    public String label() {
        return label;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitBreakStatement(this, param);
    }
}
