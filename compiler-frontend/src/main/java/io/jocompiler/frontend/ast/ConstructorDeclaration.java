package io.jocompiler.frontend.ast;
import io.jocompiler.frontend.ast.stmt.BlockStatement;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * A constructor declaration.
 */
public final class ConstructorDeclaration extends AstNode {
    private final List<Modifier> modifiers;
    private final List<ParameterDeclaration> parameters;
    private final BlockStatement body;

    public ConstructorDeclaration(SourcePosition position, List<Modifier> modifiers,
                                  List<ParameterDeclaration> parameters, BlockStatement body) {
        super(position);
        this.modifiers = List.copyOf(modifiers);
        this.parameters = List.copyOf(parameters);
        this.body = body;
    }

    public List<Modifier> modifiers() {
        return modifiers;
    }

    public boolean hasModifier(Modifier modifier) {
        return modifiers.contains(modifier);
    }

    public List<ParameterDeclaration> parameters() {
        return parameters;
    }

    public BlockStatement body() {
        return body;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitConstructorDeclaration(this, param);
    }
}
