package io.jocompiler.frontend.ast.stmt;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Modifier;
import io.jocompiler.frontend.ast.TypeReference;
import io.jocompiler.frontend.ast.VariableDeclarator;
import io.jocompiler.frontend.ast.Statement;

import java.util.List;

/** Local variable declaration statement. */
public final class LocalVariableStatement extends Statement {
    private final List<Modifier> modifiers;
    private final TypeReference type;
    private final List<VariableDeclarator> variables;

    public LocalVariableStatement(io.jocompiler.api.source.SourcePosition position,
                                  List<Modifier> modifiers, TypeReference type,
                                  List<VariableDeclarator> variables) {
        super(position);
        this.modifiers = List.copyOf(modifiers);
        this.type = type;
        this.variables = List.copyOf(variables);
    }

    public List<Modifier> modifiers() {
        return modifiers;
    }

    public TypeReference type() {
        return type;
    }

    public List<VariableDeclarator> variables() {
        return variables;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitLocalVariableStatement(this, param);
    }
}
