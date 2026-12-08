# JoCompiler — Architecture

Implementation language: Java 17. Output targets: JVM class files (version 52,
55 or 61, i.e. Java 8/11/17); Android (android.jar classpath + D8) arrives with
milestone M7 and reuses this same core.

## Design rules

1. **Independence.** No javac, ECJ, JavaParser, ASM, Byte Buddy or ANTLR in the
   compilation pipeline. The JDK is used as a *runtime* (standard library APIs:
   NIO, ZIP, collections, concurrency) and as a *development-time reference*
   (tests compare behaviour against javac output where useful); never as a
   production compilation dependency.
2. **One frontend, several targets.** The frontend and semantic engine are
   shared; only the backend varies per platform.
3. **Explicit failure.** Constructs outside the current milestone scope produce
   a diagnostic (`jo.unsupported.1`) naming the feature and the future
   milestone — never silent acceptance, never silently wrong bytecode.
4. **Vertical slices.** Each milestone delivers source → class file →
   execution on a JVM.
5. **Controlled mutability.** AST, requests, options and results are built
   immutable; only attribution is a mutable side-table keyed by AST identity.

## Pipeline

```
SourceManager ─→ Lexer ─→ Parser ─→ AST
                                        │
              ClasspathManager (jrt:/, dirs, jars) ─→ SemanticAnalyzer ─→ Attribution
                                                                   │
                                                        JvmBytecodeGenerator
                                                                   │
                                              ConstantPoolBuilder + BytecodeEmitter
                                                                   │
                                                          ClassFileWriter ─→ .class
```

### compiler-api
- `SourceManager`, `SourceFile`, `SourceSnapshot`, `LineMap`,
  `SourcePosition`, `SourceRange`, `SourceVersion`: UTF-8 loading, UTF-16 code
  unit offsets, line/column mapping, virtual (in-memory) sources.
- Diagnostics: `Diagnostic`, `DiagnosticReporter` (thread-safe, listeners),
  `DiagnosticFormatter`, stable codes (`jo.<area>.<n>`).
- Public API: `JavaCompiler`, `CompilationRequest/Result`, `CompilerOptions`,
  `CompilerConfiguration`, `CompilationSession`, `CompilationProgress`,
  `TargetPlatform`. Builders throughout; requests and results are immutable.

### compiler-frontend
- **Lexer**: hand-written single-pass scanner. All Java keywords, contextual
  keywords (`var`, `yield`, `record`, `sealed`, `permits`), identifiers
  (Unicode-aware), literals (int/long/float/double incl. hex, binary, octal,
  underscores; char, string, text blocks), escape sequences including
  `\uXXXX`, comments, longest-match operators (`>>>=` … `>>`, `>=`, `>`),
  invalid-token diagnostics without aborting.
- **Parser**: recursive descent for declarations and statements, precedence
  climbing for expressions. Error recovery synchronises to statement and class
  boundaries; a single syntax error does not stop analysis of the rest of the
  file. Unsupported constructs (interfaces, enums, records, try/catch, switch,
  ternary, compound assignment, `this`, arrays, lambdas...) get explicit
  diagnostics with the planned milestone.
- **AST**: strongly typed nodes, every node carries its source position.
  `AstVisitor` with double dispatch.

### compiler-classpath
- `ClasspathManager` over `ClasspathEntry` implementations: `JdkClasspathEntry`
  (the JDK runtime image through the `jrt:/` file system — the replacement of
  rt.jar since Java 9), `DirectoryClasspathEntry` (output dirs, layout by
  package), JAR entries arrive with later milestones.
- `ClassFileReader`: our own class-file parser (magic, versions, constant pool
  with all standard tags including long/double two-slot entries, access flags,
  this/super, interfaces, fields, methods). Metadata is lazy and cached with a
  bounded LRU (512 classes). Classes are never executed or loaded by the JVM's
  own class loaders; malformed archives are skipped robustly.

### compiler-semantic
- `SemanticAnalyzer` + `Attribution` (map from AST node to `TypeDescriptor`).
- M1 checks: `main` signature (public static void, `String[]`), member
  resolution against classpath metadata (fields by name, methods by exact
  descriptor with a java.lang.Object fallback for reference arguments),
  visibility (non-public members rejected outside the own class), string
  concatenation typing, class-name resolution through the java.lang default
  import (that is how `System` resolves).
- `TypeDescriptor`: JVM descriptor strings (`I`, `Ljava/lang/String;`, `[I`)
  — the shared type vocabulary between semantic engine and backend.

### compiler-backend
- No separate IR in v1 (per specification): the attributed AST is lowered
  directly to instructions.
- `ConstantPoolBuilder`: deduplicated, 1-indexed, 8-byte constants reserve
  two slots, serialises in one pass.
- `BytecodeEmitter`: instructions against the shared pool; labels with
  two-pass offset resolution; max_stack tracked from the generator's
  structural knowledge of the expression tree; LineNumberTable entries.
- `ClassFileWriter`: magic/version/pool/flags/this/super/methods/Code/
  LineNumberTable/SourceFile. Class-file versions 52/55/61. Body built before
  the pool is serialised so every constant is interned first (index
  consistency).
- `JvmBytecodeGenerator`: M1 lowering — default `<init>` (`aload_0`,
  `invokespecial java/lang/Object.<init>`), method bodies, static access
  (`getstatic`), calls (`invokevirtual`), string constants (`ldc`), string
  concatenation (`new StringBuilder; dup; invokespecial <init>; append...
  toString`).

### compiler-cli
- `JoCompiler.create()` / `JoCompilerEngine`: assembles the pipeline, one
  classpath per compilation, cancellation flag, per-compilation reporter.
  `Main`: `-d`, `--release 8|11|17`, source directory walking.

### compiler-tests
- End-to-end: compile → `java -Xverify:all` → output comparison; packages map
  to directories; error cases (syntax, semantic, unsupported) assert
  diagnostics with positions.

## Versioning strategy

The compiler implementation version (0.1.0-M1), the source language version
(currently only 17 accepted, guarded in `CompilerOptions`) and the bytecode
target (8/11/17, mapped to class-file versions 52/55/61) are configured
independently.

## Future milestones

M2 locals, primitives, arithmetic, string concat, if, loops, classic switch,
StackMapTable — M3 multiple classes, fields, constructors, methods, static
init, inheritance, interfaces — M4 exceptions, try-with-resources, arrays,
enhanced for, assert, synchronized, overloading, nested classes — M5 generics,
inference, boxing, erasure, bridge methods — M6 lambdas, method references,
enums, records, annotations, switch expressions, instanceof patterns, sealed
classes — M7 Android (android.jar, minSdk checks via api-versions.xml, D8/DEX)
— M8 CLI polish, JoIDE integration, conformance review, documentation.

Out of scope for v1 (architecture must not prevent them): annotation
processing, incremental compilation, parallel compilation, JPMS modules, LSP.

## StackMapTable note

Class files targeting version 50+ normally require StackMapTable for branches.
M1 emits no branches (straight-line code: load, getstatic, ldc, invokevirtual,
return), so the attribute is not needed yet; the emitter already has label
machinery for M2, where frames will be computed and written.

## Performance posture

Per the specification: correctness first. M1 already avoids re-reading
sources, interns constants, keeps the classpath cache bounded (LRU 512) and
loads class metadata lazily. Benchmarks arrive with M8, after correctness
milestones.
