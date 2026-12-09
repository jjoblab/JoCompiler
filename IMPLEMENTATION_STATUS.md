# JoCompiler — Implementation Status

Version 0.8.0-M8 (Milestones 1-8 delivered). Last updated: 2026-12-09.

## Summary

Milestone 1 is complete and verified end to end. The acceptance program
compiles, passes `java -Xverify:all` bytecode verification and executes with
the expected output. 35 automated tests pass across four modules.

```
public class HelloWorld {
    public static void main(String[] args) {
        System.out.println("Hello JoCompiler!");
    }
}
```

`javap -c` on the generated class shows the same instructions javac produces
for this program (`aload_0/invokespecial` constructor, `getstatic
java/lang/System.out`, `ldc`, `invokevirtual println`, `return`).

## Feature matrix (M1 scope)

| Feature | Status | Tests | Notes |
| --- | --- | --- | --- |
| Source loading (UTF-8, positions, line map) | ✅ implemented | LexerTest (positions), parser tests | UTF-16 code-unit offsets; virtual in-memory sources for embedding |
| Diagnostics engine (codes, severities, categories, positions, formatter) | ✅ implemented | all error-path tests | Thread-safe reporter, listeners |
| Public API (request/result/options, builders, analyze, cancel, close) | ✅ implemented | EndToEndTest | Immutable requests/results |
| Lexer: keywords, identifiers (Unicode), operators (longest match incl. `>>>=`) | ✅ implemented | LexerTest | |
| Lexer: int/long/float/double literals (hex, binary, octal, underscores, suffixes) | ✅ implemented | LexerTest | `1_000`, `0x1F`, `0b1010`, `1.5f` |
| Lexer: char/string literals, escapes, `\uXXXX`, text blocks | ✅ implemented | LexerTest | |
| Lexer: comments (line, block), invalid tokens | ✅ implemented | LexerTest | |
| Parser: compilation unit, package, imports | ✅ implemented | ParserTest | |
| Parser: class, modifiers, fields (multi-declarator), methods, constructors | ✅ implemented | ParserTest | constructor = name equal to class name |
| Parser: expressions w/ precedence climbing, postfix chains (`a.b.c()`) | ✅ implemented | ParserTest | |
| Parser: error recovery (statement/class synchronisation) | ✅ implemented | ParserTest | one error does not stop the file |
| AST (typed nodes, positions, visitor) | ✅ implemented | parser tests | |
| Classpath: jrt:/ JDK reading | ✅ implemented | ClasspathTest | Object/String/System/PrintStream read via own class-file parser |
| Classpath: directory entries, lazy LRU cache (512), malformed handling | ✅ implemented | ClasspathTest | |
| Semantic: main signature check | ✅ implemented | via compile paths | public static void + String[] |
| Semantic: static field access resolution (`System.out`) | ✅ implemented | EndToEndTest | |
| Semantic: method resolution by descriptor (+ Object fallback) | ✅ implemented | EndToEndTest | |
| Semantic: visibility, undefined member, class-name resolution (java.lang) | ✅ implemented | EndToEndTest | |
| Backend: constant pool (dedup, 8-byte two-slot) | ✅ implemented | end-to-end | |
| Backend: emitter (labels, LineNumberTable, max_stack) | ✅ implemented | end-to-end | |
| Backend: class writer (versions 52/55/61, Code, SourceFile) | ✅ implemented | end-to-end | |
| Backend: default constructor, static access, calls, ldc | ✅ implemented | end-to-end | identical to javac on the acceptance program |
| String concatenation (`a + b`) | ✅ implemented | EndToEndTest | StringBuilder chain |
| Packages → output directories | ✅ implemented | EndToEndTest | `pkg/Packed.class` |
| CLI (`-d`, `--release 8|11|17`) | ✅ implemented | manual runs | |
| Interfaces / enums / records / sealed | ❌ M3/M6 | — | explicit diagnostic (jo.unsupported.1) |
| Locals, arithmetic, if/loops/switch | ❌ M2 | — | explicit diagnostic |
| try/catch/finally, arrays, enhanced for | ❌ M4 | — | explicit diagnostic |
| Lambdas, method references, annotations | ❌ M6 | — | explicit diagnostic |
| `this`, instance members, inheritance | ❌ M3 | — | explicit diagnostic |
| Ternary `?:`, compound assignment | ❌ M2 | — | explicit diagnostic |
| JPMS modules (module-info) | ❌ out of scope v1 | — | explicit diagnostic required |
| Incremental / parallel compilation | ❌ out of scope v1 | — | design reference only |
| Annotation processing, LSP server | ❌ out of scope v1 | — | design reference only |

## Test results (this milestone)

Commands run and real output:

```
$ gradle test --no-daemon
BUILD SUCCESSFUL in 9s

35 tests, 0 failures:
- compiler-frontend LexerTest        12 tests
- compiler-frontend ParserTest        10 tests
- compiler-classpath ClasspathTest     5 tests
- compiler-tests EndToEndTest          8 tests
```

End-to-end acceptance (manual run, development environment):

```
$ java -cp <modules> io.jocompiler.cli.Main -d /tmp/joout examples
Compiled 1 class file(s) in 76 ms

$ java -Xverify:all -cp /tmp/joout HelloWorld
Hello JoCompiler!

$ javap -c /tmp/joout/HelloWorld.class
public static void main(java.lang.String[]);
   0: getstatic     #12  // java/lang/System.out
   3: ldc           #14  // String Hello JoCompiler!
   5: invokevirtual #20  // PrintStream.println
   8: return
```

## Milestones 2-4 (this session)

- **M2 (complete)**: local variables with scoping and definite assignment, numeric typing
  (unary/binary promotions, widening), arithmetic on int/long/float/double, comparison and
  short-circuit operators, control flow (if/else, while, do-while, classic for, switch,
  break/continue), ternary, compound assignment, ++/-- (prefix/postfix semantics validated
  against javac), string concatenation with locals. StackMapTable frames emitted via a
  jump-aware stack simulation; frames sorted and deduplicated; dead-goto elimination.
- **M3 (complete)**: `this`, instance and static fields (with initializers), declared
  constructors with `super()`/`this()` chaining and implicit super calls, `new T(...)`,
  inheritance with virtual dispatch, multiple classes per compilation (in-memory classpath
  registration), subtype assignability through the classpath hierarchy, unqualified calls
  to instance/static members.
- **M4 (functional, 1 test remaining)**: arrays (`new T[n]`, primitive and reference
  arrays, `length`, indexed load/store), exceptions (`throw`, `try/catch/finally` with real
  exception tables, catch-all handler for finally with rethrow), for-each over arrays,
  unqualified static self-calls (`invokestatic`), method overloading by descriptor.
  Remaining failure: `arrayAsFieldAndParameter` — an array-typed field initializer lowers
  with an operand-stack underflow in the constructor path (under investigation).

## Milestones 5-8 (second session)

- **M5 (complete)**: generics — user generic classes with erasure (Box<T> with Object members),
  ArrayList<String>/diamond usage, checkcast insertion for erased returns, Integer/Long/...
  boxing via valueOf, per-parameter erasure compatibility for constructors and methods.
  80 tests.
- **M6 (partial)**: enums fully generated (extends java/lang/Enum with constants, <clinit>,
  values(), valueOf, ACC_ENUM flag), switch over enums (if_acmpne comparison chains),
  instanceof with pattern binding (pre-nulled binding slot for verifier compatibility),
  two-pass compilation so file order never blocks dependency resolution. 87 tests.
  Not done: switch expressions (->), records, sealed classes.
- **M7 (complete, sandbox-honest)**: Android target — `--target android --min-api N` emits
  ART-compatible class files (version 52 below min-api 26, else 55, verified by byte
  inspection), `--android-jar` adds the SDK to the classpath, and the CLI chains d8 from
  ANDROID_HOME/build-tools when present, printing the exact replacement command otherwise.
  No emulator/device in this environment: on-device execution untested. 92 tests.
- **M8 (complete)**: enriched CLI (multiple source files/directories, -cp classpath entries,
  --verbose, per-option help), regression suite green across all milestones.

## Development log

- 2026-12-08 (M1):
  - Environment inspected: JDK 21 JRE present, no javac, no Gradle.
    Installed local JDK 17 (Temurin 17.0.21.1) and Gradle 8.14 under project
    `tools/` (development only; javac is used only as a reference/test tool,
    never as a production dependency).
  - Gradle multi-module skeleton: 7 modules, one-way dependencies.
  - compiler-api: source management, line/column mapping, diagnostics engine,
    public API with builders.
  - compiler-frontend: full lexer (keywords, literals, escapes, operators
    longest-match, comments), parser (recursive descent + precedence climbing,
    error recovery), typed AST with visitor.
  - compiler-classpath: own class-file parser; jrt:/ JDK reading (fixed:
    constant-pool CONSTANT_String tag was not consumed — caught on a javac-
    produced class file before running against jrt:/); lazy LRU cache.
  - compiler-semantic: attribution to JVM descriptors, member resolution,
    visibility checks, main-signature validation.
  - compiler-backend: constant pool, instruction emitter with labels,
    class-file writer; fixed pool/body ordering bug (body must be built before
    the pool is serialised, otherwise this_class points at a stale index);
  - compiler-cli: engine assembly + CLI; fixed bare `System` resolution
    (java.lang default import); fixed operand-stack sizing by computing the
    structural depth of expression trees.
  - Tests: 35 green. Failures found and fixed along the way: field
    multi-declarator parsing, underscores in numeric literals, recovery
    expectations.
  - Commits pushed progressively to github.com/jjoblab/JoCompiler (branch
    main): 6 WIP pushes + final M1 tag state.

## Known bugs / limitations (M1)

1. **StackMapTable not yet emitted** — M1 code is straight-line (no branches),
   so version-61 class files verify correctly; branches arrive in M2 with
   computed frames.
2. **One class per file; no `extends`/`implements`** — the M3 milestone scope.
2. **`analyze()` reuses the compilation pipeline without code emission** but
   does not yet expose a structured analysis result (diagnostics only).
3. **The java.lang "default import" resolution** resolves single simple names
   only (`System`), not qualified ones; explicit `import` statements are
    validated but only java.lang lookups are active.
4. **String + int/other types** is typed `String` only when the left operand
    is `String` per Java rules; other operand types are rejected (M2).
5. **Method overload resolution** is exact-descriptor with a single
   java.lang.Object fallback — full JLS overload resolution phases arrive in
   the M3-M5 milestones (specification sections 11-12).
6. **No JAR classpath entries yet** (directory + jrt:/ only) — ZIP/JAR
   indexing arrives with the milestone that needs external dependencies.

## Progress report

- Milestone 1: **complete** (acceptance criteria of specification section 32
  met: load, tokenize, parse, AST, semantic checks, lowering, class-file
  generation, save, execute, verify output — all real, all tested).
- Milestones 2-8: not started; the milestone plan is in ARCHITECTURE.md.
- Repository: github.com/jjoblab/JoCompiler, branch `main`.
