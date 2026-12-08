package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * A field declaration (possibly several variables in one declaration).
 */
public final class FieldDeclaration extends AstNode {
    private final List<Modifier> modifiers;
    private final TypeReference type;
    private final List<VariableDeclarator> variables;

    public FieldDeclaration(SourcePosition position, List<Modifier> modifiers,
                            TypeReference type, List<VariableDeclarator> variables) {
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

    public boolean hasModifier(Modifier modifier) {
        return modifiers.contains(modifier);
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitFieldDeclaration(this, param);
    }
}
