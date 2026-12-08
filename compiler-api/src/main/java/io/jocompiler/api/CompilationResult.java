package io.jocompiler.api;

import io.jocompiler.api.diagnostics.Diagnostic;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Result of one compilation.
 *
 * <p>Success means: zero error-severity diagnostics and every generated
 * class file has been written to the output directory.</p>
 */
public final class CompilationResult {
    private final boolean success;
    private final List<Diagnostic> diagnostics;
    private final List<Path> generatedClassFiles;
    private final Map<String, byte[]> generatedClasses;
    private final long durationMillis;

    public CompilationResult(boolean success, List<Diagnostic> diagnostics,
                             List<Path> generatedClassFiles, Map<String, byte[]> generatedClasses,
                             long durationMillis) {
        this.success = success;
        this.diagnostics = List.copyOf(diagnostics);
        this.generatedClassFiles = List.copyOf(generatedClassFiles);
        this.generatedClasses = Map.copyOf(generatedClasses);
        this.durationMillis = durationMillis;
    }

    public boolean success() {
        return success;
    }

    public List<Diagnostic> diagnostics() {
        return diagnostics;
    }

    /** Class files written to disk, in emission order. */
    public List<Path> generatedClassFiles() {
        return generatedClassFiles;
    }

    /** Raw class-file bytes keyed by internal class name (e.g. {@code pkg/HelloWorld}). */
    public Map<String, byte[]> generatedClasses() {
        return generatedClasses;
    }

    public long durationMillis() {
        return durationMillis;
    }
}
