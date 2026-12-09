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
    /** The declaration itself (interface method resolution). */
    private final ClassDeclaration declaration;
    private final String superInternalName;
    private final Map<String, Member> fields = new LinkedHashMap<>();
    private final Map<String, java.util.List<Member>> methods = new LinkedHashMap<>();
    private final ClasspathManager classpath;

    public ClassSymbolTable(ClassDeclaration declaration, String internalName,
                           ClasspathManager classpath) {
        this.internalName = internalName;
        this.classpath = classpath;
        this.declaration = declaration;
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
    /** Resolves a simple source name to an internal class name. */
    private String resolveToInternal(String simpleName) {
        if (simpleName.contains("/")) {
            return simpleName; // already internal
        }
        ClassMetadata direct = lookup(simpleName);
        if (direct != null) {
            return simpleName;
        }
        ClassMetadata lang = lookup("java/lang/" + simpleName);
        if (lang != null) {
            return "java/lang/" + simpleName;
        }
        // the default package: prefix with our own package
        if (internalName.contains("/")) {
            String pkg = internalName.substring(0, internalName.lastIndexOf('/') + 1);
            ClassMetadata own = lookup(pkg + simpleName);
            if (own != null) {
                return pkg + simpleName;
            }
        }
        return simpleName;
    }

    /** Distance (supertype hops) from {@code from} to {@code to}, -1 absent. */
    private int referenceDistance(String from, String to, int hops) {
        if (hops > 16) {
            return -1;
        }
        if (from.equals(to)) {
            return hops;
        }
        ClassMetadata meta = lookup(from);
        if (meta == null) {
            return -1;
        }
        String superName = meta.superName();
        if (superName != null) {
            int viaSuper = referenceDistance(superName, to, hops + 1);
            if (viaSuper >= 0) {
                return viaSuper;
            }
        }
        for (String iface : meta.interfaces()) {
            int viaIface = referenceDistance(iface, to, hops + 1);
            if (viaIface >= 0) {
                return viaIface;
            }
        }
        return -1;
    }

    /** Wrapper reference descriptor of a single primitive parameter list. */
    private String boxedDescriptorOf(String parametersDescriptor) {
        String inner = parametersDescriptor.substring(1, parametersDescriptor.length() - 1);
        String boxed = switch (inner) {
            case "B" -> "Ljava/lang/Byte;";
            case "S" -> "Ljava/lang/Short;";
            case "I" -> "Ljava/lang/Integer;";
            case "J" -> "Ljava/lang/Long;";
            case "F" -> "Ljava/lang/Float;";
            case "D" -> "Ljava/lang/Double;";
            case "C" -> "Ljava/lang/Character;";
            case "Z" -> "Ljava/lang/Boolean;";
            default -> null;
        };
        return boxed == null ? null : "(" + boxed + ")";
    }

    public Member resolveMethod(String name, String parametersDescriptor) {
        for (Member m : methods(name)) {
            if (m.descriptor().startsWith(parametersDescriptor)) {
                return m;
            }
        }
        // boxing: a primitive argument may target any reference parameter
        // whose type the wrapper extends/implements (classify(Number) with
        // an int, classify(Object) with an int)
        String boxedArg = boxedDescriptorOf(parametersDescriptor);
        if (boxedArg != null) {
            String boxedInternal = boxedArg.substring(2, boxedArg.length() - 2);
            Member best = null;
            int bestDepth = Integer.MAX_VALUE;
            for (Member m : methods(name)) {
                String params = m.descriptor().substring(0, m.descriptor().indexOf(')') + 1);
                // single reference parameter of a reference (not array) type
                if (!params.startsWith("(L") || !params.endsWith(";)")) {
                    continue;
                }
                String paramInternal = params.substring(2, params.length() - 2);
                // the symbol table stores SIMPLE source names: resolve the
                // param to an internal name through the classpath (or self)
                String resolvedParam = resolveToInternal(paramInternal);
                int depth = referenceDistance(boxedInternal, resolvedParam, 0);
                if (depth >= 0 && depth < bestDepth) {
                    best = m;
                    bestDepth = depth;
                }
            }
            if (best != null) {
                return best;
            }
        }

        // widening between the boxed form and reference params via the
        // superclass chain is handled below (owner walk)
        // generics erasure: erased Object parameters accept any reference
        // or primitive argument in those positions (pick(T,T,boolean) has
        // the erased (Object,Object,Z) and accepts (String,String,Z))
        for (Member m : methods(name)) {
            String params = m.descriptor().substring(0, m.descriptor().indexOf(')') + 1);
            if (erasureMatches(params, parametersDescriptor)) {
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
        // default methods: interfaces of the batch carry concrete
        // methods; their erased signatures resolve here (batch AST)
        if (declaration != null && declaration.interfaceNames() != null) {
            for (String ifaceName : declaration.interfaceNames()) {
                for (var type : io.jocompiler.semantic.SemanticAnalyzer.BATCH_TYPES) {
                    if (!type.name().equals(ifaceName) || !type.isInterface()) {
                        continue;
                    }
                    for (var m : type.methods()) {
                        if (!m.name().equals(name)) {
                            continue;
                        }
                        StringBuilder sb = new StringBuilder("(");
                        for (var p : m.parameters()) {
                            sb.append(descriptorOf(p.type().name(),
                                    p.type().arrayDimensions()));
                        }
                        sb.append(")");
                        sb.append(descriptorOf(m.returnType().name(),
                                m.returnType().arrayDimensions()));
                        if (sb.toString().startsWith(parametersDescriptor)) {
                            return new Member(m.name(), sb.toString(), false, true,
                                    false, true);
                        }
                    }
                }
            }
        }
        return null;
    }

    /** Erasure match: same arity, Object slots accept anything, others equal. */
    private boolean erasureMatches(String methodParams, String callParams) {
        if (methodParams.equals(callParams)) {
            return false; // exact match handled earlier
        }
        java.util.List<String> declared = descriptorTokenList(methodParams);
        java.util.List<String> actual = descriptorTokenList(callParams);
        if (declared.size() != actual.size()) {
            return false;
        }
        for (int i = 0; i < declared.size(); i++) {
            String d = declared.get(i);
            String a = actual.get(i);
            if (d.equals("Ljava/lang/Object;")) {
                continue; // erased slot: accepts anything
            }
            if (!d.equals(a)) {
                return false;
            }
        }
        return true;
    }

    /** Splits a parameter list into descriptor tokens. */
    private java.util.List<String> descriptorTokenList(String descriptor) {
        java.util.List<String> tokens = new java.util.ArrayList<>();
        int i = 1;
        while (i < descriptor.length() && descriptor.charAt(i) != ')') {
            int start = i;
            while (i < descriptor.length() && descriptor.charAt(i) == '[') {
                i++;
            }
            if (i < descriptor.length() && descriptor.charAt(i) == 'L') {
                i = descriptor.indexOf(';', i) + 1;
            } else {
                i++;
            }
            tokens.add(descriptor.substring(start, i));
        }
        return tokens;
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
            case "Integer" -> "Ljava/lang/Integer;";
            case "Long" -> "Ljava/lang/Long;";
            case "Double" -> "Ljava/lang/Double;";
            case "Float" -> "Ljava/lang/Float;";
            case "Boolean" -> "Ljava/lang/Boolean;";
            case "Character" -> "Ljava/lang/Character;";
            case "Byte" -> "Ljava/lang/Byte;";
            case "Short" -> "Ljava/lang/Short;";
            case "Number" -> "Ljava/lang/Number;";
            default -> "L" + typeName.replace('.', '/') + ";";
        };
        return "[".repeat(dims) + base;
    }
}
