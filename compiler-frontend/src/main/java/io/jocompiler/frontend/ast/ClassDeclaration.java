package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

import java.util.List;

/**
 * A top-level class declaration.
 *
 * <p>M1 scope: one class per file, fields, constructors, methods; the
 * parser records modifiers as booleans and rejects others with a
 * diagnostic.</p>
 */
public final class ClassDeclaration extends AstNode {
    private final String name;
    private final String superName;
    private final List<Modifier> modifiers;
    private final List<MethodDeclaration> methods;
    private final List<FieldDeclaration> fields;
    private final List<ConstructorDeclaration> constructors;

    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods) {
        this(position, name, modifiers, null, fields, constructors, methods);
    }

    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers, String superName,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods) {
        super(position);
        this.name = name;
        this.superName = superName;
        this.modifiers = List.copyOf(modifiers);
        this.methods = List.copyOf(methods);
        this.fields = List.copyOf(fields);
        this.constructors = List.copyOf(constructors);
    }

    public String name() {
        return name;
    }

    /** Super class simple name as written, or null for Object. */
    public String superName() {
        return superName;
    }

    public List<Modifier> modifiers() {
        return modifiers;
    }

    public List<MethodDeclaration> methods() {
        return methods;
    }

    public List<FieldDeclaration> fields() {
        return fields;
    }

    public List<ConstructorDeclaration> constructors() {
        return constructors;
    }

    public boolean hasModifier(Modifier modifier) {
        return modifiers.contains(modifier);
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitClassDeclaration(this, param);
    }
}
