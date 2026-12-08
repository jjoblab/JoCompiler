package io.jocompiler.semantic;

import java.util.HashMap;
import java.util.Map;

/**
 * Lexical scope of local variables inside one method.
 *
 * <p>Scopes nest; lookup walks outward. Assignment tracking ("definite
 * assignment" analysis) is per-variable: a local must be assigned before
 * its value is used.</p>
 */
public final class Scope {
    private final Scope parent;
    private final Map<String, LocalVariable> variables = new HashMap<>();

    public Scope(Scope parent) {
        this.parent = parent;
    }

    /** Declares a variable in this scope; false when the name is taken here. */
    public boolean declare(LocalVariable variable) {
        if (variables.containsKey(variable.name())) {
            return false;
        }
        variables.put(variable.name(), variable);
        return true;
    }

    /** Resolves a name, walking outward; null when unknown. */
    public LocalVariable lookup(String name) {
        Scope scope = this;
        while (scope != null) {
            LocalVariable variable = scope.variables.get(name);
            if (variable != null) {
                return variable;
            }
            scope = scope.parent;
        }
        return null;
    }

    public Scope parent() {
        return parent;
    }

    /**
     * One local variable slot: its JVM type, its local index and whether it
     * has been definitely assigned on the path analysed so far.
     */
    public static final class LocalVariable {
        private final String name;
        private final TypeDescriptor type;
        private final int slot;
        private boolean assigned;

        public LocalVariable(String name, TypeDescriptor type, int slot) {
            this.name = name;
            this.type = type;
            this.slot = slot;
        }

        public String name() {
            return name;
        }

        public TypeDescriptor type() {
            return type;
        }

        /** JVM local variable slot index. */
        public int slot() {
            return slot;
        }

        public boolean isAssigned() {
            return assigned;
        }

        public void markAssigned() {
            assigned = true;
        }

        /** Two-slot locals (long/double) occupy slot and slot+1. */
        public boolean isTwoSlot() {
            return type.descriptor().equals("J") || type.descriptor().equals("D");
        }
    }
}
