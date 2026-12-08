package io.jocompiler.classpath;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Reads one class file (raw bytes) into {@link ClassMetadata}.
 *
 * <p>Implements the JVM class-file format directly: magic, versions,
 * constant pool, access flags, this/super, interfaces, fields, methods and
 * attributes. Only the information the compiler needs is retained:
 * member names, descriptors, access flags and the super class name.</p>
 */
public final class ClassFileReader {

    private static final int CONSTANT_Utf8 = 1;
    private static final int CONSTANT_Integer = 3;
    private static final int CONSTANT_Float = 4;
    private static final int CONSTANT_Long = 5;
    private static final int CONSTANT_Double = 6;
    private static final int CONSTANT_Class = 7;
    private static final int CONSTANT_String = 8;
    private static final int CONSTANT_Fieldref = 9;
    private static final int CONSTANT_Methodref = 10;
    private static final int CONSTANT_InterfaceMethodref = 11;
    private static final int CONSTANT_NameAndType = 12;
    private static final int CONSTANT_MethodHandle = 15;
    private static final int CONSTANT_MethodType = 16;
    private static final int CONSTANT_Dynamic = 17;
    private static final int CONSTANT_InvokeDynamic = 18;
    private static final int CONSTANT_Module = 19;
    private static final int CONSTANT_Package = 20;

    /** Reads the class metadata from raw class-file bytes. */
    public ClassMetadata read(byte[] bytes) throws IOException {
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        int magic = buf.getInt();
        if (magic != 0xCAFEBABE) {
            throw new IOException("not a class file (magic " + Integer.toHexString(magic) + ")");
        }
        buf.getShort(); // minor version
        buf.getShort(); // major version

        int constantCount = buf.getShort() & 0xFFFF;
        // constant pool entries are 1-indexed; long/double take two slots.
        String[] utf8 = new String[constantCount];
        int[] classIndexes = new int[constantCount];
        for (int i = 1; i < constantCount; i++) {
            int tag = buf.get() & 0xFF;
            switch (tag) {
                case CONSTANT_Utf8 -> {
                    int length = buf.getShort() & 0xFFFF;
                    byte[] data = new byte[length];
                    buf.get(data);
                    // JVM uses modified UTF-8; plain UTF-8 decoding is sufficient
                    // for the metadata names we need.
                    utf8[i] = new String(data, java.nio.charset.StandardCharsets.UTF_8);
                }
                case CONSTANT_Integer, CONSTANT_Float -> buf.getInt();
                case CONSTANT_Long, CONSTANT_Double -> {
                    buf.getLong();
                    i++; // 8-byte constants occupy two slots
                }
                case CONSTANT_Class -> classIndexes[i] = buf.getShort() & 0xFFFF;
                case CONSTANT_String -> buf.getShort(); // index into utf8 (unused in M1)
                case CONSTANT_Fieldref, CONSTANT_Methodref, CONSTANT_InterfaceMethodref,
                        CONSTANT_NameAndType -> buf.getInt();
                case CONSTANT_MethodHandle -> {
                    buf.get();
                    buf.getShort();
                }
                case CONSTANT_MethodType -> buf.getShort();
                case CONSTANT_Dynamic, CONSTANT_InvokeDynamic -> buf.getInt();
                case CONSTANT_Module, CONSTANT_Package -> buf.getShort();
                default -> throw new IOException("unknown constant pool tag " + tag);
            }
        }

        int accessFlags = buf.getShort() & 0xFFFF;
        int thisClassIndex = buf.getShort() & 0xFFFF;
        int superClassIndex = buf.getShort() & 0xFFFF;

        String thisName = classNameOf(classIndexes, utf8, thisClassIndex);
        String superName = superClassIndex == 0 ? null : classNameOf(classIndexes, utf8, superClassIndex);

        int interfaceCount = buf.getShort() & 0xFFFF;
        String[] interfaces = new String[interfaceCount];
        for (int i = 0; i < interfaceCount; i++) {
            int index = buf.getShort() & 0xFFFF;
            interfaces[i] = classNameOf(classIndexes, utf8, index);
        }

        int fieldCount = buf.getShort() & 0xFFFF;
        java.util.List<ClassMetadata.Member> fields = new java.util.ArrayList<>(fieldCount);
        for (int i = 0; i < fieldCount; i++) {
            ClassMetadata.Member member = readMember(buf, utf8);
            if (member != null) {
                fields.add(member);
            }
        }

        int methodCount = buf.getShort() & 0xFFFF;
        java.util.List<ClassMetadata.Member> methods = new java.util.ArrayList<>(methodCount);
        for (int i = 0; i < methodCount; i++) {
            ClassMetadata.Member member = readMember(buf, utf8);
            if (member != null) {
                methods.add(member);
            }
        }

        return new ClassMetadata(thisName, superName, interfaces, accessFlags, fields, methods);
    }

    /** Reads one field_info or method_info. */
    private ClassMetadata.Member readMember(ByteBuffer buf, String[] utf8) throws IOException {
        int flags = buf.getShort() & 0xFFFF;
        int nameIndex = buf.getShort() & 0xFFFF;
        int descriptorIndex = buf.getShort() & 0xFFFF;
        String name = utf8[nameIndex];
        String descriptor = utf8[descriptorIndex];
        int attributeCount = buf.getShort() & 0xFFFF;
        for (int i = 0; i < attributeCount; i++) {
            // skip attribute: name (2) + length (4) + payload
            buf.getShort();
            int length = buf.getInt();
            buf.position(buf.position() + length);
        }
        if (name == null || descriptor == null) {
            throw new IOException("corrupted member entry");
        }
        return new ClassMetadata.Member(name, descriptor, flags);
    }

    private String classNameOf(int[] classIndexes, String[] utf8, int index) {
        int utf8Index = classIndexes[index];
        return utf8[utf8Index];
    }
}
