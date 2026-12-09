# JoCompiler — Language Conformance Review (v0.8.0-M8)

Honest coverage of the Java 17 subset implemented by JoCompiler, with the
milestone that delivered each feature and verification status. Every listed
feature is covered by an executed test (`-Xverify:all` + run) unless noted.

## Supported

| Feature | Milestone | Verified |
| --- | --- | --- |
| Classes, fields, methods, static members | M1/M3 | yes |
| Primitives (int/long/float/double/boolean/byte/short/char) | M2 | yes |
| Local variables, scoping, definite assignment | M2 | yes |
| Arithmetic with unary/binary promotions | M2 | yes |
| if/else, while, do-while, classic for | M2 | yes |
| switch (int/String/enum), break/continue | M2/M6 | yes |
| Ternary, compound assignment, ++/-- | M2 | yes |
| String concatenation (StringBuilder) | M2 | yes |
| Constructors (declared, super()/this() chaining, initializers) | M3 | yes |
| new objects, virtual dispatch, inheritance | M3 | yes |
| Arrays (new T[n], length, index access) | M4 | yes |
| Exceptions: throw, try/catch/finally (real exception tables) | M4 | yes |
| Enhanced for over arrays | M4 | yes |
| Overloading | M4 | yes |
| Generics: user classes + erasure, JDK generics use | M5 | yes |
| Boxing/unboxing (valueOf) | M5 | yes |
| checkcast insertion for erased returns | M5 | yes |
| enums (values/valueOf/ordinal, ACC_ENUM) | M6 | yes |
| instanceof + pattern variable binding | M6 | yes |
| Android target (ART bytecode versions, d8 chaining) | M7 | byte-level |

## Not supported (explicit diagnostics on use)

- interfaces, lambdas, method references (M6 leftovers)
- records, sealed classes, switch expressions (->)
- annotation processing, modules, nested classes
- var inference on locals (var parses as a type name)

## Known limitations

- Definite-assignment analysis is statement-order, not full flow analysis.
- Only single-argument generic substitution casts (List<String>, Box<T>);
  two-argument generics compile but return the erased Object.
- Pattern bindings bind a pre-nulled slot: the binding is visible after the
  if in the else-branch too (stronger than JLS scoping).
- Multi-dimensional arrays beyond one dimension are rejected.
- No incremental compilation, no parallel units, no persistent cache.
