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
    /** Enum constant names; null for normal classes. */
    private final List<String> enumConstants;
    /** Implemented interface simple names; empty for plain classes. */
    private final List<String> interfaceNames;
    /** True for an interface declaration itself. */
    private final boolean isInterfaceDecl;
    /** Record components; null for non-records. */
    private final List<RecordComponent> recordComponents;
    /** Generic type parameter names (K, V...) in declaration order. */
    private final java.util.List<String> typeParameters;

    /** Enum constructor parameters (null when the enum has none). */
    private java.util.List<ParameterDeclaration> enumConstructorParameters;
    /** Constructor arguments per enum constant (null when none). */
    private java.util.List<java.util.List<Expression>> enumConstantArguments;

    public void setEnumConstructorParameters(java.util.List<ParameterDeclaration> parameters) {
        this.enumConstructorParameters = parameters;
    }

    public java.util.List<ParameterDeclaration> enumConstructorParameters() {
        return enumConstructorParameters;
    }

    public void setEnumConstantArguments(
            java.util.List<java.util.List<Expression>> args) {
        this.enumConstantArguments = args;
    }

    public java.util.List<java.util.List<Expression>>
            enumConstantArguments() {
        return enumConstantArguments;
    }

    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods) {
        this(position, name, modifiers, null, fields, constructors, methods);
    }

    /** Enum form: super is java/lang/Enum and constants are declared. */
    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers, String superName,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods,
                            List<String> enumConstants) {
        this(position, name, modifiers, superName, fields, constructors, methods,
                enumConstants, List.of(), false);
    }

    /** Full form: enums, interfaces and implementing classes. */
    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers, String superName,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods,
                            List<String> enumConstants,
                            List<String> interfaceNames,
                            boolean isInterfaceDecl) {
        this(position, name, modifiers, superName, fields, constructors, methods,
                enumConstants, interfaceNames, isInterfaceDecl, null);
    }

    /** Record form: components are stored as field-declaration declarators. */
    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers, String superName,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods,
                            List<String> enumConstants,
                            List<String> interfaceNames,
                            boolean isInterfaceDecl,
                            List<RecordComponent> recordComponents) {
        this(position, name, modifiers, superName, fields, constructors, methods,
                enumConstants, interfaceNames, isInterfaceDecl, recordComponents,
                java.util.List.of());
    }

    /** Widest form: generic type parameters included. */
    public ClassDeclaration(SourcePosition position, String name,
                            List<Modifier> modifiers, String superName,
                            List<FieldDeclaration> fields,
                            List<ConstructorDeclaration> constructors,
                            List<MethodDeclaration> methods,
                            List<String> enumConstants,
                            List<String> interfaceNames,
                            boolean isInterfaceDecl,
                            List<RecordComponent> recordComponents,
                            java.util.List<String> typeParameters) {
        super(position);
        this.name = name;
        this.superName = superName;
        this.modifiers = List.copyOf(modifiers);
        this.methods = List.copyOf(methods);
        this.fields = List.copyOf(fields);
        this.constructors = List.copyOf(constructors);
        this.enumConstants = enumConstants == null ? null : List.copyOf(enumConstants);
        this.interfaceNames = List.copyOf(interfaceNames);
        this.isInterfaceDecl = isInterfaceDecl;
        this.recordComponents = recordComponents == null ? null
                : List.copyOf(recordComponents);
        this.typeParameters = typeParameters == null
                ? java.util.List.of() : List.copyOf(typeParameters);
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
        this.enumConstants = null;
        this.interfaceNames = List.of();
        this.isInterfaceDecl = false;
        this.recordComponents = null;
        this.typeParameters = java.util.List.of();
    }

    public String name() {
        return name;
    }

    /** Super class simple name as written, or null for Object. */
    public String superName() {
        return superName;
    }

    /** Enum constant names in declaration order; null for normal classes. */
    public List<String> enumConstants() {
        return enumConstants;
    }

    /** Simple names of implemented interfaces; empty for plain classes. */
    public List<String> interfaceNames() {
        return interfaceNames;
    }

    /** True when this declaration is an interface itself. */
    public boolean isInterface() {
        return isInterfaceDecl;
    }

    /** Record components: name/type pairs; null for non-records. */
    public java.util.List<String> typeParameters() {
        return typeParameters;
    }

    public List<RecordComponent> recordComponents() {
        return recordComponents;
    }

    /** One record component: a name and its declared type. */
    public record RecordComponent(String name, TypeReference type) {
    }

    /** True when this declaration is a record. */
    public boolean isRecord() {
        return recordComponents != null;
    }

    /** True when this declaration is an enum (superName is java/lang/Enum). */
    public boolean isEnum() {
        return enumConstants != null;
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
