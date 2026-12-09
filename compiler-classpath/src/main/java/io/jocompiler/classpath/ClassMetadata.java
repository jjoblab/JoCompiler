package io.jocompiler.classpath;

import java.util.List;

/**
 * Metadata of one class read from a class file.
 *
 * <p>Internal names use the {@code java/lang/String} form; descriptors use
 * the JVM field/method descriptor syntax.</p>
 */
public final class ClassMetadata {

    /** One field or method: name, descriptor, access flags. */
    public record Member(String name, String descriptor, int flags) {
        public boolean isStatic() {
            return (flags & 0x0008) != 0;
        }

        public boolean isPublic() {
            return (flags & 0x0001) != 0;
        }

        public boolean isPrivate() {
            return (flags & 0x0002) != 0;
        }

        public boolean isProtected() {
            return (flags & 0x0004) != 0;
        }
    }

    private final String internalName;
    private final String superName;
    private final String[] interfaces;
    private final int accessFlags;
    private final List<Member> fields;
    private final List<Member> methods;

    public ClassMetadata(String internalName, String superName, String[] interfaces,
                        int accessFlags, List<Member> fields, List<Member> methods) {
        this.internalName = internalName;
        this.superName = superName;
        this.interfaces = interfaces.clone();
        this.accessFlags = accessFlags;
        this.fields = List.copyOf(fields);
        this.methods = List.copyOf(methods);
    }

    /** Internal name, e.g. {@code java/lang/String}. */
    public String internalName() {
        return internalName;
    }

    /** Package prefix (with trailing '/') of this class, empty for default. */
    public String packagePrefix() {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? "" : internalName.substring(0, slash + 1);
    }

    /** Super class internal name; null for java/lang/Object itself. */
    public String superName() {
        return superName;
    }

    public String[] interfaces() {
        return interfaces.clone();
    }

    /** True when the class file carries the ACC_INTERFACE flag. */
    public boolean isInterface() {
        return (accessFlags & 0x0200) != 0;
    }

    public int accessFlags() {
        return accessFlags;
    }

    public List<Member> fields() {
        return fields;
    }

    public List<Member> methods() {
        return methods;
    }

    /** Finds a method by name and exact descriptor. */
    public Member findMethod(String name, String descriptor) {
        for (Member m : methods) {
            if (m.name().equals(name) && m.descriptor().equals(descriptor)) {
                return m;
            }
        }
        return null;
    }

    /** Finds a method by name and parameter list (any return type). */
    public Member findMethodByParams(String name, String paramsPrefix) {
        for (Member m : methods) {
            if (m.name().equals(name) && m.descriptor().startsWith(paramsPrefix)) {
                return m;
            }
        }
        return null;
    }

    /** Finds a field by name. */
    public Member findField(String name) {
        for (Member f : fields) {
            if (f.name().equals(name)) {
                return f;
            }
        }
        return null;
    }
}
