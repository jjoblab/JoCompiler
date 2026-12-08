package io.jocompiler.api;

/**
 * Immutable compiler options.
 *
 * <p>The implementation version of JoCompiler, the accepted source language
 * version and the emitted bytecode target are configured independently, as
 * required by the language and compatibility strategy (specification
 * section 4).</p>
 */
public final class CompilerOptions {
    private final int sourceVersion;
    private final int targetVersion;
    private final TargetPlatform targetPlatform;
    private final boolean debugInfo;

    private CompilerOptions(Builder builder) {
        this.sourceVersion = builder.sourceVersion;
        this.targetVersion = builder.targetVersion;
        this.targetPlatform = builder.targetPlatform;
        this.debugInfo = builder.debugInfo;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Java source language version accepted (currently only 17). */
    public int sourceVersion() {
        return sourceVersion;
    }

    /** Bytecode class-file version target (52=8, 55=11, 61=17). */
    public int targetVersion() {
        return targetVersion;
    }

    public TargetPlatform targetPlatform() {
        return targetPlatform;
    }

    public boolean debugInfo() {
        return debugInfo;
    }

    /** Builder of {@link CompilerOptions}. */
    public static final class Builder {
        private int sourceVersion = 17;
        private int targetVersion = 17;
        private TargetPlatform targetPlatform = TargetPlatform.JVM;
        private boolean debugInfo = true;

        private Builder() {
        }

        public Builder sourceVersion(int version) {
            if (version != 17) {
                throw new IllegalArgumentException(
                        "source version " + version + " is not supported yet; only 17 is accepted in this milestone");
            }
            this.sourceVersion = version;
            return this;
        }

        public Builder targetVersion(int version) {
            if (version != 8 && version != 11 && version != 17) {
                throw new IllegalArgumentException(
                        "target version " + version + " is not supported; accepted targets: 8, 11, 17");
            }
            this.targetVersion = version;
            return this;
        }

        public Builder targetPlatform(TargetPlatform platform) {
            this.targetPlatform = java.util.Objects.requireNonNull(platform, "platform");
            return this;
        }

        public Builder debugInfo(boolean debugInfo) {
            this.debugInfo = debugInfo;
            return this;
        }

        public CompilerOptions build() {
            return new CompilerOptions(this);
        }
    }
}
