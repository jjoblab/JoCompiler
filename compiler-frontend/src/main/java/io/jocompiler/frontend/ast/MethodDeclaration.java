package io.jocompiler.frontend.ast;
import io.jocompiler.frontend.ast.stmt.BlockStatement;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * A method declaration (body included).
 */
public final class MethodDeclaration extends AstNode {
    private final String name;
    private final List<Modifier> modifiers;
    private final TypeReference returnType;
    private final List<ParameterDeclaration> parameters;
    private final BlockStatement body;

    public MethodDeclaration(SourcePosition position, String name,
                             List<Modifier> modifiers, TypeReference returnType,
                             List<ParameterDeclaration> parameters, BlockStatement body) {
        super(position);
        this.name = name;
        this.modifiers = List.copyOf(modifiers);
        this.returnType = returnType;
        this.parameters = List.copyOf(parameters);
        this.body = body;
    }

    public String name() {
        return name;
    }

    public List<Modifier> modifiers() {
        return modifiers;
    }

    public boolean hasModifier(Modifier modifier) {
        return modifiers.contains(modifier);
    }

    public TypeReference returnType() {
        return returnType;
    }

    public List<ParameterDeclaration> parameters() {
        return parameters;
    }

    public BlockStatement body() {
        return body;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitMethodDeclaration(this, param);
    }
}
