package io.jocompiler.backend.classfile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes one complete class file.
 *
 * <p>Produces: magic, version, constant pool, access flags, this/super
 * class, interfaces, fields, methods, SourceFile attribute. Methods carry
 * a Code attribute with LineNumberTable. Only what the M1 generator needs
 * is supported; the writer rejects anything else explicitly.</p>
 */
public final class ClassFileWriter {

    /** Class-file versions: 8=52, 11=55, 17=61. */
    private final int majorVersion;
    private final ConstantPoolBuilder pool;

    private final String thisClassInternal;
    private final String superClassInternal;
    private final int accessFlags;
    private final List<MethodInfo> methods = new ArrayList<>();
    private final String sourceFileName;

    /** One generated method. */
    public static final class MethodInfo {
        final int accessFlags;
        final String name;
        final String descriptor;
        final byte[] code;
        final int maxStack;
        final int maxLocals;
        final int[] lineNumberPairs; // [pc, line, pc, line, ...]
        final byte[] stackMapTable; // attribute body (without name+length) or null
        final byte[] exceptionTable; // attribute body or null

        MethodInfo(int accessFlags, String name, String descriptor,
                   byte[] code, int maxStack, int maxLocals, int[] lineNumberPairs,
                   byte[] stackMapTable) {
            this(accessFlags, name, descriptor, code, maxStack, maxLocals, lineNumberPairs,
                    stackMapTable, null);
        }

        MethodInfo(int accessFlags, String name, String descriptor,
                   byte[] code, int maxStack, int maxLocals, int[] lineNumberPairs,
                   byte[] stackMapTable, byte[] exceptionTable) {
            this.accessFlags = accessFlags;
            this.name = name;
            this.descriptor = descriptor;
            this.code = code;
            this.maxStack = maxStack;
            this.maxLocals = maxLocals;
            this.lineNumberPairs = lineNumberPairs;
            this.stackMapTable = stackMapTable;
            this.exceptionTable = exceptionTable;
        }
    }

    public ClassFileWriter(int targetVersion, String thisClassInternal,
                           String superClassInternal, int accessFlags, String sourceFileName) {
        this(targetVersion, thisClassInternal, superClassInternal, accessFlags,
                sourceFileName, new ConstantPoolBuilder());
    }

    /** Variant sharing a constant pool with the emitters. */
    public ClassFileWriter(int targetVersion, String thisClassInternal,
                           String superClassInternal, int accessFlags, String sourceFileName,
                           ConstantPoolBuilder sharedPool) {
        this.majorVersion = switch (targetVersion) {
            case 8 -> 52;
            case 11 -> 55;
            case 17 -> 61;
            default -> throw new IllegalArgumentException(
                    "unsupported target version " + targetVersion + " (accepted: 8, 11, 17)");
        };
        this.thisClassInternal = thisClassInternal;
        this.superClassInternal = superClassInternal;
        this.accessFlags = accessFlags;
        this.sourceFileName = sourceFileName;
        this.pool = sharedPool;
    }

    /** One generated field. */
    public record FieldInfo(int accessFlags, String name, String descriptor) {
    }

    /** Internal names of the implemented interfaces. */
    private final List<String> interfacesList = new ArrayList<>();

    /** Declares the interfaces implemented by this class. */
    public void setInterfaces(List<String> interfaceInternalNames) {
        interfacesList.clear();
        interfacesList.addAll(interfaceInternalNames);
    }

    private final List<FieldInfo> fieldsList = new ArrayList<>();

    /** Adds a field to the class. */
    public void addField(int accessFlags, String name, String descriptor) {
        fieldsList.add(new FieldInfo(accessFlags, name, descriptor));
    }

    /** Adds an abstract method (no code attribute): interface members. */
    public void addAbstractMethod(int accessFlags, String name, String descriptor) {
        methods.add(new MethodInfo(accessFlags | 0x0400, name, descriptor, null,
                0, 0, new int[0], null, null));
    }

    /** Adds a method to the class. */
    public void addMethod(int accessFlags, String name, String descriptor,
                          byte[] code, int maxStack, int maxLocals, int[] lineNumberPairs) {
        methods.add(new MethodInfo(accessFlags, name, descriptor, code,
                maxStack, maxLocals, lineNumberPairs, null));
    }

    /** Adds a method with a pre-serialised StackMapTable attribute body. */
    public void addMethod(int accessFlags, String name, String descriptor,
                          byte[] code, int maxStack, int maxLocals, int[] lineNumberPairs,
                          byte[] stackMapTable) {
        methods.add(new MethodInfo(accessFlags, name, descriptor, code,
                maxStack, maxLocals, lineNumberPairs, stackMapTable));
    }

    /** Adds a method with StackMapTable and exception table bodies. */
    public void addMethod(int accessFlags, String name, String descriptor,
                          byte[] code, int maxStack, int maxLocals, int[] lineNumberPairs,
                          byte[] stackMapTable, byte[] exceptionTable) {
        methods.add(new MethodInfo(accessFlags, name, descriptor, code,
                maxStack, maxLocals, lineNumberPairs, stackMapTable, exceptionTable));
    }

    /** Serialises the class file bytes. */
    public byte[] toByteArray() {
        // Build the body first: it interns the remaining constants into the
        // pool (this/super classes, method names, SourceFile...). Only then
        // is the pool complete and can be written in front of the body.
        byte[] bodyBytes = body();
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        writeU4(out, 0xCAFEBABE);
        writeU2(out, 0);
        writeU2(out, majorVersion);
        pool.writeTo(out);
        out.write(bodyBytes, 0, bodyBytes.length);
        return out.toByteArray();
    }

    /**
     * Builds the class body following the pool: flags, this/super, zero
     * interfaces and fields, methods, then SourceFile.
     */
    private byte[] body() {
        int thisClassIndex = pool.classInfo(thisClassInternal);
        int superClassIndex = superClassInternal == null ? 0 : pool.classInfo(superClassInternal);
        int sourceFileUtf8 = pool.utf8(sourceFileName);
        for (MethodInfo m : methods) {
            pool.utf8(m.name);
            pool.utf8(m.descriptor);
        }

        ByteArrayOutputStream body = new ByteArrayOutputStream(256);
        writeU2(body, accessFlags);
        writeU2(body, thisClassIndex);
        writeU2(body, superClassIndex);
        writeU2(body, interfacesList.size()); // interface count
        for (String interfaceName : interfacesList) {
            writeU2(body, pool.classInfo(interfaceName));
        }
        writeU2(body, fieldsList.size());
        for (FieldInfo f : fieldsList) {
            writeU2(body, f.accessFlags());
            writeU2(body, pool.utf8(f.name()));
            writeU2(body, pool.utf8(f.descriptor()));
            writeU2(body, 0); // no field attributes
        }
        writeU2(body, methods.size());
        for (MethodInfo m : methods) {
            writeMethodFull(body, m);
        }
        writeU2(body, 1); // one class attribute
        writeU2(body, pool.utf8("SourceFile"));
        writeU4(body, 2);
        writeU2(body, sourceFileUtf8);
        return body.toByteArray();
    }

    private void writeMethodFull(ByteArrayOutputStream out, MethodInfo m) {
        writeU2(out, m.accessFlags);
        writeU2(out, pool.utf8(m.name));
        writeU2(out, pool.utf8(m.descriptor));
        if (m.code == null) {
            writeU2(out, 0);
            return;
        }
        writeU2(out, 1); // Code attribute
        int codeAttrName = pool.utf8("Code");
        // Build the Code attribute body first to know its length.
        ByteArrayOutputStream codeAttr = new ByteArrayOutputStream(64);
        writeU2(codeAttr, m.maxStack);
        writeU2(codeAttr, m.maxLocals);
        writeU4(codeAttr, m.code.length);
        codeAttr.write(m.code, 0, m.code.length);
        if (m.exceptionTable != null) {
            codeAttr.write(m.exceptionTable, 0, m.exceptionTable.length);
        } else {
            writeU2(codeAttr, 0); // exception table length
        }

        int lineCount = m.lineNumberPairs.length / 2;
        boolean hasStackMap = m.stackMapTable != null;
        int attributeCount = (lineCount > 0 ? 1 : 0) + (hasStackMap ? 1 : 0);
        writeU2(codeAttr, attributeCount);
        if (lineCount > 0) {
            ByteArrayOutputStream lineAttr = new ByteArrayOutputStream(16);
            writeU2(lineAttr, lineCount);
            for (int i = 0; i < m.lineNumberPairs.length; i += 2) {
                writeU2(lineAttr, m.lineNumberPairs[i]);
                writeU2(lineAttr, m.lineNumberPairs[i + 1]);
            }
            writeU2(codeAttr, pool.utf8("LineNumberTable"));
            writeU4(codeAttr, 2 + 4 * lineCount);
            codeAttr.write(lineAttr.toByteArray(), 0, lineAttr.size());
        }
        if (hasStackMap) {
            writeU2(codeAttr, pool.utf8("StackMapTable"));
            writeU4(codeAttr, m.stackMapTable.length);
            codeAttr.write(m.stackMapTable, 0, m.stackMapTable.length);
        }

        writeU2(out, codeAttrName);
        writeU4(out, codeAttr.size());
        out.write(codeAttr.toByteArray(), 0, codeAttr.size());
    }

    /** Writes the class file to disk, creating parent directories. */
    public void writeTo(Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Files.write(target, toByteArray());
    }

    private static void writeU2(ByteArrayOutputStream out, int v) {
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }

    private static void writeU4(ByteArrayOutputStream out, int v) {
        out.write((v >> 24) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write(v & 0xFF);
    }
}
