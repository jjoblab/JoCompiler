package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.TypeReference;

/** Enhanced for: {@code for (T x : iterable) body}. */
public final class ForEachStatement extends Statement {
    private final TypeReference variableType;
    private final String variableName;
    private final io.jocompiler.frontend.ast.Expression iterable;
    private final Statement body;

    public ForEachStatement(io.jocompiler.api.source.SourcePosition position,
                            TypeReference variableType, String variableName,
                            io.jocompiler.frontend.ast.Expression iterable,
                            Statement body) {
        super(position);
        this.variableType = variableType;
        this.variableName = variableName;
        this.iterable = iterable;
        this.body = body;
    }

    public TypeReference variableType() {
        return variableType;
    }

    public String variableName() {
        return variableName;
    }

    public io.jocompiler.frontend.ast.Expression iterable() {
        return iterable;
    }

    public Statement body() {
        return body;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitForEachStatement(this, param);
    }
}
