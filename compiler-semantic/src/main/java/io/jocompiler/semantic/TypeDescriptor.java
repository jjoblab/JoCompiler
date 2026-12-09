package io.jocompiler.semantic;

/**
 * A JVM type descriptor: the string form used in class files
 * ({@code I}, {@code java/lang/String;}, {@code [I} ...).
 */
public record TypeDescriptor(String descriptor) {

    public static final TypeDescriptor INT = new TypeDescriptor("I");
    public static final TypeDescriptor LONG = new TypeDescriptor("J");
    public static final TypeDescriptor FLOAT = new TypeDescriptor("F");
    public static final TypeDescriptor DOUBLE = new TypeDescriptor("D");
    public static final TypeDescriptor BOOLEAN = new TypeDescriptor("Z");
    public static final TypeDescriptor BYTE = new TypeDescriptor("B");
    public static final TypeDescriptor SHORT = new TypeDescriptor("S");
    public static final TypeDescriptor CHAR = new TypeDescriptor("C");
    public static final TypeDescriptor VOID = new TypeDescriptor("V");
    public static final TypeDescriptor STRING = new TypeDescriptor("Ljava/lang/String;");
    public static final TypeDescriptor OBJECT = new TypeDescriptor("Ljava/lang/Object;");

    /** From a raw descriptor string: primitives ("I") or class ("Ljava/lang/String;"). */
    public static TypeDescriptor ofPrimitiveOrClass(String descriptor) {
        return new TypeDescriptor(descriptor);
    }

    /** Descriptor of a class type by internal name. */
    /** Descriptor of a single-primitive descriptor string (I, J, D, ...). */
    public static TypeDescriptor ofPrimitiveDescriptor(String primitive) {
        return new TypeDescriptor(primitive);
    }

    public static TypeDescriptor ofClass(String internalName) {
        return new TypeDescriptor("L" + internalName + ";");
    }

    /** Descriptor of an array of the given element descriptor. */
    public static TypeDescriptor arrayOf(TypeDescriptor element) {
        return new TypeDescriptor("[" + element.descriptor());
    }

    /** True for {@code V}. */
    public boolean isVoid() {
        return "V".equals(descriptor);
    }

    /** True for reference types (L...; or arrays). */
    public boolean isReference() {
        return descriptor.startsWith("L") || descriptor.startsWith("[");
    }

    /** Internal class name for L-types; null otherwise. */
    public String internalClassName() {
        if (descriptor.startsWith("L") && descriptor.endsWith(";")) {
            return descriptor.substring(1, descriptor.length() - 1);
        }
        return null;
    }

    @Override
    public String toString() {
        return descriptor;
    }
}
