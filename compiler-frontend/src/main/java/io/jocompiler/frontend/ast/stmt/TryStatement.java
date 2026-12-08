package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.TypeReference;

import java.util.List;

/**
 * try/catch/finally statement.
 *
 * <p>Catches are ordered; each catch has an exception variable (a local of
 * the caught type). The finally block runs on every exit path (M4 lowering:
 * duplicated on normal and exceptional exits).</p>
 */
public final class TryStatement extends Statement {
    /** One catch clause: exception type, variable name, body. */
    public static final class CatchClause {
        private final TypeReference exceptionType;
        private final String variableName;
        private final Statement body;

        public CatchClause(TypeReference exceptionType, String variableName, Statement body) {
            this.exceptionType = exceptionType;
            this.variableName = variableName;
            this.body = body;
        }

        public TypeReference exceptionType() {
            return exceptionType;
        }

        public String variableName() {
            return variableName;
        }

        public Statement body() {
            return body;
        }
    }

    private final Statement tryBody;
    private final List<CatchClause> catches;
    private final Statement finallyBody;

    public TryStatement(io.jocompiler.api.source.SourcePosition position,
                        Statement tryBody, List<CatchClause> catches, Statement finallyBody) {
        super(position);
        this.tryBody = tryBody;
        this.catches = List.copyOf(catches);
        this.finallyBody = finallyBody;
    }

    public Statement tryBody() {
        return tryBody;
    }

    public List<CatchClause> catches() {
        return catches;
    }

    public Statement finallyBody() {
        return finallyBody;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitTryStatement(this, param);
    }
}
