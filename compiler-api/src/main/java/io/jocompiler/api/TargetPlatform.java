package io.jocompiler.api;

/** Compilation output platform. */
public enum TargetPlatform {
    /** Standard JVM class files. */
    JVM,
    /** Android: class files destined for D8/DEX conversion. */
    ANDROID
}
