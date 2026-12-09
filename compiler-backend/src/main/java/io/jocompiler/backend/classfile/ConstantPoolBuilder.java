package io.jocompiler.backend.classfile;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builder of a class-file constant pool.
 *
 * <p>Entries are deduplicated by logical content. The pool is written
 * 1-indexed as required by the JVM specification; long and double
 * constants reserve two slots.</p>
 */
public final class ConstantPoolBuilder {

    /** Logical entry: tag plus its resolved payload. */
    private record Entry(int tag, Object payload) {
    }

    private final List<Entry> entries = new ArrayList<>();
    private final Map<Entry, Integer> index = new HashMap<>();

    /** Constant pool tags used by the writer. */
    public static final int UTF8 = 1;
    public static final int INTEGER = 3;
    public static final int FLOAT = 4;
    public static final int LONG = 5;
    public static final int DOUBLE = 6;
    public static final int CLASS = 7;
    public static final int STRING = 8;
    public static final int FIELDREF = 9;
    public static final int METHODREF = 10;
    public static final int INTERFACEMETHODREF = 11;
    public static final int NAME_AND_TYPE = 12;

    public int utf8(String value) {
        return intern(new Entry(UTF8, value));
    }

    public int classInfo(String internalName) {
        int nameIndex = utf8(internalName);
        return intern(new Entry(CLASS, nameIndex));
    }

    public int stringInfo(String value) {
        int utf8Index = utf8(value);
        return intern(new Entry(STRING, utf8Index));
    }

    public int integerInfo(int value) {
        return intern(new Entry(INTEGER, value));
    }

    public int longInfo(long value) {
        return intern(new Entry(LONG, value));
    }

    public int floatInfo(float value) {
        return intern(new Entry(FLOAT, value));
    }

    public int doubleInfo(double value) {
        return intern(new Entry(DOUBLE, value));
    }

    public int nameAndType(String name, String descriptor) {
        int nameIndex = utf8(name);
        int descriptorIndex = utf8(descriptor);
        return intern(new Entry(NAME_AND_TYPE, new int[]{nameIndex, descriptorIndex}));
    }

    public int fieldRef(String owner, String name, String descriptor) {
        int classIndex = classInfo(owner);
        int natIndex = nameAndType(name, descriptor);
        return intern(new Entry(FIELDREF, new int[]{classIndex, natIndex}));
    }

    public int methodRef(String owner, String name, String descriptor) {
        int classIndex = classInfo(owner);
        int natIndex = nameAndType(name, descriptor);
        return intern(new Entry(METHODREF, new int[]{classIndex, natIndex}));
    }

    /** CONSTANT_InterfaceMethodref: required by invokeinterface. */
    public int interfaceMethodRef(String owner, String name, String descriptor) {
        int classIndex = classInfo(owner);
        int natIndex = nameAndType(name, descriptor);
        return intern(new Entry(INTERFACEMETHODREF, new int[]{classIndex, natIndex}));
    }

    private int intern(Entry entry) {
        Integer existing = index.get(entry);
        if (existing != null) {
            return existing;
        }
        entries.add(entry);
        int slot = entries.size(); // 1-indexed
        index.put(entry, slot);
        if (entry.tag() == LONG || entry.tag() == DOUBLE) {
            // 8-byte constants occupy two pool slots; the second is unusable.
            entries.add(null);
        }
        return slot;
    }

    /** True when the pool is empty apart from the reserved slot 0. */
    public boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Serialises the pool (without the leading count) into the buffer. */
    public void writeTo(java.io.ByteArrayOutputStream out) {
        // constant_pool_count: entries + reserved slot 0
        int count = entries.size() + 1;
        writeU2(out, count);
        for (Entry entry : entries) {
            if (entry == null) {
                continue; // second half of an 8-byte constant
            }
            writeU1(out, entry.tag());
            switch (entry.tag()) {
                case UTF8 -> {
                    String s = (String) entry.payload();
                    byte[] bytes = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    writeU2(out, bytes.length);
                    out.write(bytes, 0, bytes.length);
                }
                case INTEGER -> writeU4(out, (Integer) entry.payload());
                case FLOAT -> writeU4(out, Float.floatToRawIntBits((Float) entry.payload()));
                case LONG -> writeU8(out, (Long) entry.payload());
                case DOUBLE -> writeU8(out, Double.doubleToRawLongBits((Double) entry.payload()));
                case CLASS, STRING -> writeU2(out, (Integer) entry.payload());
                case FIELDREF, METHODREF, INTERFACEMETHODREF -> {
                    int[] parts = (int[]) entry.payload();
                    writeU2(out, parts[0]);
                    writeU2(out, parts[1]);
                }
                case NAME_AND_TYPE -> {
                    int[] parts = (int[]) entry.payload();
                    writeU2(out, parts[0]);
                    writeU2(out, parts[1]);
                }
                default -> throw new IllegalStateException("unexpected tag " + entry.tag());
            }
        }
    }

    private static void writeU1(java.io.ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
    }

    private static void writeU2(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeU4(java.io.ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeU8(java.io.ByteArrayOutputStream out, long v) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) ((v >> shift) & 0xFF));
        }
    }
}
