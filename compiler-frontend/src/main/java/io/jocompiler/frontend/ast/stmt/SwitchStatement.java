package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;

import java.util.List;

/**
 * Classic switch statement (Java 17 grammar, case constants only).
 *
 * <p>Each case label is either a constant expression or {@code default}.
 * Fall-through is preserved; each body may contain {@code break}. Arrow
 * labels and switch expressions arrive in M6.</p>
 */
public final class SwitchStatement extends Statement {
    /** One {@code case CONST:} or {@code default:} label with its body. */
    public static final class SwitchCase {
        private final io.jocompiler.frontend.ast.Expression constant; // null = default
        private final List<Statement> statements;

        public SwitchCase(io.jocompiler.frontend.ast.Expression constant, List<Statement> statements) {
            this.constant = constant;
            this.statements = List.copyOf(statements);
        }

        /** Case constant, null for the default label. */
        public io.jocompiler.frontend.ast.Expression constant() {
            return constant;
        }

        public boolean isDefault() {
            return constant == null;
        }

        public List<Statement> statements() {
            return statements;
        }
    }

    private final io.jocompiler.frontend.ast.Expression selector;
    private final List<SwitchCase> cases;

    public SwitchStatement(io.jocompiler.api.source.SourcePosition position,
                           io.jocompiler.frontend.ast.Expression selector, List<SwitchCase> cases) {
        super(position);
        this.selector = selector;
        this.cases = List.copyOf(cases);
    }

    public io.jocompiler.frontend.ast.Expression selector() {
        return selector;
    }

    public List<SwitchCase> cases() {
        return cases;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitSwitchStatement(this, param);
    }
}
