package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;

/** A labeled statement: {@code label: statement} (loop labels). */
public final class LabeledStatement extends Statement {
    private final String label;
    private final Statement body;

    public LabeledStatement(io.jocompiler.api.source.SourcePosition position,
                            String label, Statement body) {
        super(position);
        this.label = label;
        this.body = body;
    }

    public String label() {
        return label;
    }

    public Statement body() {
        return body;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitLabeledStatement(this, param);
    }
}
