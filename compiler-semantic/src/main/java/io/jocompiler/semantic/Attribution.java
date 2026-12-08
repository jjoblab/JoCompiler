package io.jocompiler.semantic;

/**
 * Attribution: the result of semantic analysis for one method body or
 * expression, kept as a JVM type descriptor per AST node identity.
 */
public final class Attribution {
    private final java.util.Map<Object, TypeDescriptor> types = new java.util.HashMap<>();

    /** Records the type of an AST node. */
    public void put(Object node, TypeDescriptor type) {
        types.put(node, type);
    }

    /** Type of an AST node; null when not attributed. */
    public TypeDescriptor get(Object node) {
        return types.get(node);
    }

    public int size() {
        return types.size();
    }
}
