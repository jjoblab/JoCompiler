package io.jocompiler.api;

import io.jocompiler.api.source.SourceSnapshot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One compilation request: sources, classpath, output location, options.
 *
 * <p>Immutable once built. Sources are given either as directories (which
 * are walked for {@code .java} files) or as explicit snapshots (in-memory
 * sources for embedding tools).</p>
 */
public final class CompilationRequest {
    private final List<Path> sourceDirectories;
    private final List<SourceSnapshot> explicitSources;
    private final List<Path> classpathEntries;
    private final Path outputDirectory;
    private final CompilerOptions options;

    private CompilationRequest(Builder builder) {
        this.sourceDirectories = List.copyOf(builder.sourceDirectories);
        this.explicitSources = List.copyOf(builder.explicitSources);
        this.classpathEntries = List.copyOf(builder.classpathEntries);
        this.outputDirectory = builder.outputDirectory;
        this.options = builder.options;
    }

    public static Builder builder() {
        return new Builder();
    }

    public List<Path> sourceDirectories() {
        return sourceDirectories;
    }

    /** Explicit (possibly in-memory) sources, compiled in addition to directories. */
    public List<SourceSnapshot> explicitSources() {
        return explicitSources;
    }

    public List<Path> classpathEntries() {
        return classpathEntries;
    }

    public Path outputDirectory() {
        return outputDirectory;
    }

    public CompilerOptions options() {
        return options;
    }

    /** Builder of {@link CompilationRequest}. */
    public static final class Builder {
        private final List<Path> sourceDirectories = new ArrayList<>();
        private final List<SourceSnapshot> explicitSources = new ArrayList<>();
        private final List<Path> classpathEntries = new ArrayList<>();
        private Path outputDirectory;
        private CompilerOptions options = CompilerOptions.builder().build();

        private Builder() {
        }

        public Builder sourceDirectory(Path directory) {
            this.sourceDirectories.add(Objects.requireNonNull(directory, "directory"));
            return this;
        }

        public Builder addSource(SourceSnapshot snapshot) {
            this.explicitSources.add(Objects.requireNonNull(snapshot, "snapshot"));
            return this;
        }

        public Builder addClasspath(Path entry) {
            this.classpathEntries.add(Objects.requireNonNull(entry, "entry"));
            return this;
        }

        public Builder outputDirectory(Path directory) {
            this.outputDirectory = Objects.requireNonNull(directory, "outputDirectory");
            return this;
        }

        public Builder options(CompilerOptions options) {
            this.options = Objects.requireNonNull(options, "options");
            return this;
        }

        public CompilationRequest build() {
            if (outputDirectory == null) {
                throw new IllegalStateException("outputDirectory is required");
            }
            if (sourceDirectories.isEmpty() && explicitSources.isEmpty()) {
                throw new IllegalStateException("at least one source (directory or snapshot) is required");
            }
            return new CompilationRequest(this);
        }
    }
}
