package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * A formal parameter.
 */
public final class ParameterDeclaration extends AstNode {
    private final List<Modifier> modifiers;
    private final TypeReference type;
    private final String name;

    public ParameterDeclaration(SourcePosition position, List<Modifier> modifiers,
                                TypeReference type, String name) {
        super(position);
        this.modifiers = List.copyOf(modifiers);
        this.type = type;
        this.name = name;
    }

    public List<Modifier> modifiers() {
        return modifiers;
    }

    public TypeReference type() {
        return type;
    }

    public String name() {
        return name;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitParameterDeclaration(this, param);
    }
}
