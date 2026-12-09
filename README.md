# JoCompiler

JoCompiler is a fully independent Java compiler engine, written from scratch in
Java 17. It compiles Java source files into valid JVM class files without using
javac, ECJ, JavaParser, ASM, Byte Buddy or ANTLR anywhere in the compilation
pipeline.

The compiler is the native compilation engine planned for the JoIDE editor
(Product: JoIDE). It currently targets the JVM; the Android target (android.jar
classpath + D8/DEX workflow) reuses the same core and arrives in milestone M7.

## Status

Milestone 1 (M1) is complete and verified end to end:

- HelloWorld-style programs compile, pass `java -Xverify:all` (bytecode
  verification) and execute correctly.
- 35 automated tests pass (lexer, parser, classpath engine, end-to-end
  execution).

See [IMPLEMENTATION_STATUS.md](IMPLEMENTATION_STATUS.md) for the feature
matrix, known limitations and the development log.

## Building

Requirements: JDK 17 and Gradle 8+.

```
gradle test          # runs the full test suite across all modules
gradle build         # compiles and packages every module
```

## Using the command line

```
java -cp <modules> io.jocompiler.cli.Main -d OUT_DIR SRC_DIR
java -cp OUT_DIR HelloWorld
```

Options: `-d DIR` (output directory), `--release 8|11|17` (bytecode target),
`-h` (help).

## Using the API

```java
JavaCompiler compiler = JoCompiler.create();

CompilerOptions options = CompilerOptions.builder()
        .sourceVersion(17)
        .targetVersion(17)
        .targetPlatform(TargetPlatform.JVM)
        .debugInfo(true)
        .build();

CompilationRequest request = CompilationRequest.builder()
        .sourceDirectory(sourceDirectory)
        .outputDirectory(outputDirectory)
        .options(options)
        .addClasspath(dependencyDirectory)
        .build();

CompilationResult result = compiler.compile(request);
```

The public API also offers `analyze()` (front-end + semantic checks without
code emission), diagnostic listeners, progress callbacks, cancellation and
builder-based immutable configuration. See `compiler-api`, the module that
embedders compile against.

## Modules

| Module | Responsibility |
| --- | --- |
| `compiler-api` | public API, source management, diagnostics |
| `compiler-frontend` | lexer, parser, AST |
| `compiler-classpath` | directories, JARs, JDK (`jrt:/`) libraries |
| `compiler-semantic` | symbols, types, attribution |
| `compiler-backend` | lowering, class-file writer, JVM target |
| `compiler-cli` | command-line entry point, engine assembly |
| `compiler-tests` | end-to-end pipeline tests |

Dependencies flow one way: frontend and classpath depend on api; semantic
depends on frontend and classpath; backend depends on semantic; cli assembles
everything; tests depend on all modules.

## What is implemented vs. not

JoCompiler does not silently accept unsupported constructs: every construct
outside the current milestone scope produces an explicit diagnostic naming the
feature and the milestone that will bring it (for example `try/finally`
reports "not supported in Milestone 1 (planned: M4)").

M1 language scope: one class per file, `main(String[])` entry point, static
field access (`System.out`), `String` arguments to methods of statically known
receivers (`println`, ...), string concatenation, packages. Locals, arithmetic
and control flow arrive in M2; see the milestone plan in
[ARCHITECTURE.md](ARCHITECTURE.md).

## Licence

Proprietary project (JoIDE). All rights reserved.


## Quick start

```
joc -d out src/                              # JVM target
joc -d out --target android --min-api 24 src/  # Android target + d8
joc -d out -cp libs/other.jar A.java src/    # multiple roots + classpath
```
