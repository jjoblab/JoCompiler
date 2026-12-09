package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * Reference to a type as written in source: a name with optional array
 * dimensions. M1 resolves: primitives, java.lang.String, java.lang.Object
 * and the enclosing class itself (for return types like the class name).
 */
public final class TypeReference extends AstNode {
    /** Primitive or simple/qualified name as written. */
    private final String name;
    private final int arrayDimensions;
    /** Type arguments as written ({@code <String, T>}), empty when absent. */
    private final List<TypeReference> typeArguments;

    public TypeReference(SourcePosition position, String name, int arrayDimensions) {
        this(position, name, arrayDimensions, List.of());
    }

    public TypeReference(SourcePosition position, String name, int arrayDimensions,
                         List<TypeReference> typeArguments) {
        super(position);
        this.name = name;
        this.arrayDimensions = arrayDimensions;
        this.typeArguments = List.copyOf(typeArguments);
    }

    public String name() {
        return name;
    }

    public int arrayDimensions() {
        return arrayDimensions;
    }

    /** Type arguments of a parameterized type; empty for raw types. */
    public List<TypeReference> typeArguments() {
        return typeArguments;
    }

    /** True when written with explicit type arguments. */
    public boolean isParameterized() {
        return !typeArguments.isEmpty();
    }

    /** True for the eight primitive types and void. */
    public boolean isPrimitive() {
        return switch (name) {
            case "boolean", "byte", "short", "int", "long", "char", "float", "double", "void" -> true;
            default -> false;
        };
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitTypeReference(this, param);
    }
}
