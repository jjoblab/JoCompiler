package io.jocompiler.semantic;

import io.jocompiler.classpath.ClassMetadata;
import io.jocompiler.classpath.ClasspathManager;
import io.jocompiler.frontend.ast.ClassDeclaration;
import io.jocompiler.frontend.ast.FieldDeclaration;
import io.jocompiler.frontend.ast.MethodDeclaration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Symbol table of one class being compiled: its fields and methods with
 * descriptors and flags, plus the classpath chain for inherited members.
 *
 * <p>Members are collected from the AST before analysis; the semantic
 * analyzer consults this table to resolve {@code this.x}, method calls on
 * {@code this} and constructor invocations.</p>
 */
public final class ClassSymbolTable {

    /** One member of the class under compilation. */
    public record Member(String name, String descriptor, boolean isStatic, boolean isPublic,
                         boolean isPrivate, boolean isMethod) {
    }

    private final String internalName;
    private final String superInternalName;
    private final Map<String, Member> fields = new LinkedHashMap<>();
    private final Map<String, java.util.List<Member>> methods = new LinkedHashMap<>();
    private final ClasspathManager classpath;

    public ClassSymbolTable(ClassDeclaration declaration, String internalName,
                           ClasspathManager classpath) {
        this.internalName = internalName;
        this.classpath = classpath;
        String superName = declaration.superName();
        this.superInternalName = superName == null ? "java/lang/Object"
                : resolveSuper(superName);

        for (FieldDeclaration field : declaration.fields()) {
            String descriptor = descriptorOf(field.type().name(), field.type().arrayDimensions());
            for (var v : field.variables()) {
                fields.put(v.name(), new Member(v.name(), descriptor,
                        field.hasModifier(io.jocompiler.frontend.ast.Modifier.STATIC),
                        field.hasModifier(io.jocompiler.frontend.ast.Modifier.PUBLIC),
                        field.hasModifier(io.jocompiler.frontend.ast.Modifier.PRIVATE),
                        false));
            }
        }
        // record components behave as private final fields of the record
        if (declaration.recordComponents() != null) {
            for (var component : declaration.recordComponents()) {
                String descriptor = descriptorOf(component.type().name(),
                        component.type().arrayDimensions());
                fields.put(component.name(), new Member(component.name(), descriptor,
                        false, true, false, false));
            }
        }
        for (MethodDeclaration method : declaration.methods()) {
            StringBuilder sb = new StringBuilder("(");
            for (var p : method.parameters()) {
                sb.append(descriptorOf(p.type().name(), p.type().arrayDimensions()));
            }
            sb.append(")");
            sb.append(descriptorOf(method.returnType().name(), method.returnType().arrayDimensions()));
            methods.computeIfAbsent(method.name(), k -> new java.util.ArrayList<>())
                    .add(new Member(method.name(), sb.toString(),
                            method.hasModifier(io.jocompiler.frontend.ast.Modifier.STATIC),
                            method.hasModifier(io.jocompiler.frontend.ast.Modifier.PUBLIC),
                            method.hasModifier(io.jocompiler.frontend.ast.Modifier.PRIVATE),
                            true));
        }
    }

    private String resolveSuper(String superName) {
        // same package, then java.lang
        String pkg = internalName.contains("/")
                ? internalName.substring(0, internalName.lastIndexOf('/')) + "/" : "";
        if (classpathHas(pkg + superName)) {
            return pkg + superName;
        }
        if (classpathHas("java/lang/" + superName)) {
            return "java/lang/" + superName;
        }
        return superName; // unresolved: analysis will report it
    }

    private boolean classpathHas(String internalName) {
        try {
            return classpath.lookup(internalName) != null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String internalName() {
        return internalName;
    }

    public String superInternalName() {
        return superInternalName;
    }

    /** Field declared in this class, or null. */
    public Member field(String name) {
        return fields.get(name);
    }

    /** Methods declared in this class by name. */
    public java.util.List<Member> methods(String name) {
        return methods.getOrDefault(name, java.util.List.of());
    }

    /**
     * Resolves a field walking the superclass chain: own fields first,
     * then the classpath hierarchy.
     */
    public Member resolveField(String name) {
        Member own = fields.get(name);
        if (own != null) {
            return own;
        }
        String owner = superInternalName;
        int depth = 0;
        while (owner != null && depth < 64) {
            ClassMetadata metadata = lookup(owner);
            if (metadata == null) {
                return null;
            }
            ClassMetadata.Member found = metadata.findField(name);
            if (found != null) {
                return new Member(name, found.descriptor(), found.isStatic(), found.isPublic(),
                        found.isPrivate(), false);
            }
            owner = metadata.superName();
            depth++;
        }
        return null;
    }

    /**
     * Resolves a method walking the superclass chain: own methods first,
     * then the classpath hierarchy.
     */
    public Member resolveMethod(String name, String parametersDescriptor) {
        for (Member m : methods(name)) {
            if (m.descriptor().startsWith(parametersDescriptor)) {
                return m;
            }
        }
        // generics erasure: an erased Object parameter accepts any single
        // reference argument (Box.set(Object) for set(String))
        for (Member m : methods(name)) {
            String params = m.descriptor().substring(0, m.descriptor().indexOf(')') + 1);
            if (params.equals("(Ljava/lang/Object;")
                    && !parametersDescriptor.equals("(Ljava/lang/Object;)")
                    && (isReferenceParameterList(parametersDescriptor)
                        || isPrimitiveParameterList(parametersDescriptor))) {
                return m;
            }
        }
        String owner = superInternalName;
        int depth = 0;
        while (owner != null && depth < 64) {
            ClassMetadata metadata = lookup(owner);
            if (metadata == null) {
                return null;
            }
            for (ClassMetadata.Member candidate : metadata.methods()) {
                if (!candidate.name().equals(name)) {
                    continue;
                }
                String params = candidate.descriptor()
                        .substring(0, candidate.descriptor().indexOf(')') + 1);
                if (params.equals(parametersDescriptor)) {
                    return new Member(name, candidate.descriptor(), candidate.isStatic(),
                            candidate.isPublic(), candidate.isPrivate(), true);
                }
            }
            owner = metadata.superName();
            depth++;
        }
        return null;
    }

    /** True when the descriptor is a parenthesised reference parameter. */
    private boolean isReferenceParameterList(String descriptor) {
        return descriptor.startsWith("(L") && descriptor.indexOf(';') > 2
                && descriptor.endsWith(";)");
    }

    /** True when the descriptor is one boxed primitive parameter. */
    private boolean isPrimitiveParameterList(String descriptor) {
        return switch (descriptor) {
            case "(I)", "(J)", "(Z)", "(C)", "(B)", "(S)", "(F)", "(D)" -> true;
            default -> false;
        };
    }

    /** Constructors of a class on the classpath. */
    public java.util.List<ClassMetadata.Member> constructorsOf(String classInternalName) {
        ClassMetadata metadata = lookup(classInternalName);
        if (metadata == null) {
            return java.util.List.of();
        }
        java.util.List<ClassMetadata.Member> constructors = new java.util.ArrayList<>();
        for (ClassMetadata.Member m : metadata.methods()) {
            if (m.name().equals("<init>")) {
                constructors.add(m);
            }
        }
        return constructors;
    }

    private ClassMetadata lookup(String internalName) {
        try {
            return classpath.lookup(internalName);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private String descriptorOf(String typeName, int dims) {
        if (typeName == null) {
            return "Ljava/lang/Object;"; // recovery: malformed member
        }
        // generic type parameters erase to Object
        if (typeName.length() == 1 && Character.isUpperCase(typeName.charAt(0))) {
            return "[".repeat(dims) + "Ljava/lang/Object;";
        }
        String base = switch (typeName) {
            case "void" -> "V";
            case "int" -> "I";
            case "long" -> "J";
            case "float" -> "F";
            case "double" -> "D";
            case "boolean" -> "Z";
            case "byte" -> "B";
            case "short" -> "S";
            case "char" -> "C";
            case "String" -> "Ljava/lang/String;";
            case "Object" -> "Ljava/lang/Object;";
            default -> "L" + typeName.replace('.', '/') + ";";
        };
        return "[".repeat(dims) + base;
    }
}
