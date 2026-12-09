package io.jocompiler.frontend.parser;

import io.jocompiler.api.diagnostics.Diagnostic;
import io.jocompiler.api.diagnostics.DiagnosticCategory;
import io.jocompiler.api.diagnostics.DiagnosticCode;
import io.jocompiler.api.diagnostics.DiagnosticReporter;
import io.jocompiler.api.diagnostics.DiagnosticSeverity;
import io.jocompiler.api.source.LineMap;
import io.jocompiler.api.source.SourcePosition;
import io.jocompiler.frontend.ast.ClassDeclaration;
import io.jocompiler.frontend.ast.CompilationUnit;
import io.jocompiler.frontend.ast.ConstructorDeclaration;
import io.jocompiler.frontend.ast.FieldDeclaration;
import io.jocompiler.frontend.ast.MethodDeclaration;
import io.jocompiler.frontend.ast.Modifier;
import io.jocompiler.frontend.ast.ParameterDeclaration;
import io.jocompiler.frontend.ast.TypeReference;
import io.jocompiler.frontend.ast.VariableDeclarator;
import io.jocompiler.frontend.ast.expr.AssignmentExpression;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.expr.BooleanLiteral;
import io.jocompiler.frontend.ast.expr.CharLiteral;
import io.jocompiler.frontend.ast.expr.DoubleLiteral;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.expr.FieldAccessExpression;
import io.jocompiler.frontend.ast.expr.FloatLiteral;
import io.jocompiler.frontend.ast.expr.IdentifierExpression;
import io.jocompiler.frontend.ast.expr.IntLiteral;
import io.jocompiler.frontend.ast.expr.LongLiteral;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.NullLiteral;
import io.jocompiler.frontend.ast.expr.StringLiteral;
import io.jocompiler.frontend.ast.expr.UnaryExpression;
import io.jocompiler.frontend.ast.stmt.BlockStatement;
import io.jocompiler.frontend.ast.stmt.ExpressionStatement;
import io.jocompiler.frontend.ast.stmt.ForStatement;
import io.jocompiler.frontend.ast.stmt.IfStatement;
import io.jocompiler.frontend.ast.stmt.LocalVariableStatement;
import io.jocompiler.frontend.ast.stmt.ReturnStatement;
import io.jocompiler.frontend.ast.Statement;
import io.jocompiler.frontend.ast.stmt.WhileStatement;
import io.jocompiler.frontend.lexer.Token;
import io.jocompiler.frontend.lexer.TokenType;

import java.util.ArrayList;
import java.util.List;

/**
 * Recursive-descent parser for the Java 17 grammar subset of Milestone 1.
 *
 * <p>Declarations and statements use recursive descent; expressions use
 * precedence climbing. Errors do not abort the parse: the parser
 * synchronises to statement/class boundaries after a syntax error so the
 * rest of the file still gets analysed.</p>
 */
public final class Parser {

    private final List<Token> tokens;
    private final LineMap lineMap;
    /** Imports collected while parsing the unit header. */
    private java.util.List<String> unitImports = java.util.List.of();
    private final DiagnosticReporter diagnostics;
    private int pos;

    public Parser(List<Token> tokens, LineMap lineMap, DiagnosticReporter diagnostics) {
        this.tokens = tokens == null ? List.of() : tokens;
        this.lineMap = lineMap;
        this.diagnostics = diagnostics;
        this.pos = 0;
    }

    // ==================================================================
    // Compilation unit

    /**
     * Parses a compilation unit. Modules (module-info) and other constructs
     * outside M1 scope produce explicit unsupported diagnostics.
     */
    public CompilationUnit parseCompilationUnit() {
        String packageName = "";
        // package declaration?
        if (peek() == TokenType.PACKAGE) {
            take();
            packageName = parseQualifiedName();
            expect(TokenType.SEMICOLON);
        }
        // imports: collected for name resolution (single-type and on-demand)
        java.util.List<String> importNames = new java.util.ArrayList<>();
        while (peek() == TokenType.IMPORT) {
            take();
            if (peek() == TokenType.STATIC) {
                take();
            }
            String importName = parseQualifiedName();
            if (peek() == TokenType.DOT && peek(1) == TokenType.STAR) {
                take();
                take();
                importName = importName + ".*";
            }
            expect(TokenType.SEMICOLON);
            importNames.add(importName);
        }
        this.unitImports = importNames;
        if (peek() == TokenType.EOF) {
            error(DiagnosticCode.PARSE_UNEXPECTED_TOKEN, "expected a type declaration", current());
            return new CompilationUnit(lineMap.positionOf(0), packageName, null);
        }
        if (peek() == TokenType.AT) {
            // Annotations before the class: not yet semantically handled (M6);
            // emit an explicit diagnostic instead of silently ignoring.
            error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                    "annotations are not supported in Milestone 1 (planned: M6)", current());
            while (peek() != TokenType.CLASS && peek() != TokenType.EOF) {
                take();
            }
        }
        // multiple top-level types per file (M6)
        java.util.List<ClassDeclaration> types = new ArrayList<>();
        while (peek() != TokenType.EOF) {
            ClassDeclaration type = parseClassDeclaration();
            if (type != null) {
                types.add(type);
            }
            // recovery: a failed declaration may have stopped mid-file
            if (peek() != TokenType.CLASS && peek() != TokenType.INTERFACE
                    && peek() != TokenType.ENUM && peek() != TokenType.RECORD
                    && peek() != TokenType.AT && peek() != TokenType.EOF) {
                // skip to the next type keyword
                while (peek() != TokenType.CLASS && peek() != TokenType.INTERFACE
                        && peek() != TokenType.ENUM && peek() != TokenType.RECORD
                        && peek() != TokenType.EOF) {
                    take();
                }
            }
        }
        ClassDeclaration primary = types.isEmpty() ? null : types.get(0);
        return new CompilationUnit(primary == null ? lineMap.positionOf(0) : primary.position(),
                packageName, primary, types, unitImports);
    }

    // ==================================================================
    // Class declaration

    private ClassDeclaration parseClassDeclaration() {
        SourcePosition start = current().position();
        List<Modifier> modifiers = parseModifiers();
        if (peek() == TokenType.CLASS) {
            take();
        } else if (peek() == TokenType.ENUM) {
            return parseEnumDeclaration(start, modifiers);
        } else if (peek() == TokenType.INTERFACE) {
            return parseInterfaceDeclaration(start, modifiers);
        } else if (peek() == TokenType.RECORD) {
            return parseRecordDeclaration(start, modifiers);
        } else if (peek() == TokenType.AT) {
            error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                    "annotations are not supported", current());
            // Recover: skip to EOF to avoid cascading errors.
            while (peek() != TokenType.EOF) {
                take();
            }
            return null;
        } else {
            error(DiagnosticCode.PARSE_EXPECTED, "expected 'class'", current());
            synchronizeToClassEnd();
            return null;
        }
        String name = expectIdentifier("class name");
        // type parameters of a generic class: names captured for
        // per-position return substitution; types erase to Object
        java.util.List<String> typeParams = new ArrayList<>();
        if (peek() == TokenType.LT) {
            int depth = 0;
            boolean expectName = true;
            while (peek() != TokenType.EOF) {
                Token tok = take();
                TokenType t = tok.type();
                if (t == TokenType.LT && depth == 0) {
                    depth++;
                    expectName = true;
                    continue;
                }
                if (depth == 1 && expectName && t == TokenType.IDENTIFIER) {
                    typeParams.add(tok.text() != null ? tok.text() : "?");
                    expectName = false;
                    continue;
                }
                if (t == TokenType.COMMA && depth == 1) {
                    expectName = true;
                    continue;
                }
                if (t == TokenType.LT) {
                    depth++;
                } else if (t == TokenType.GT) {
                    depth--;
                } else if (t == TokenType.SHR) {
                    depth -= 2;
                } else if (t == TokenType.USHR) {
                    depth -= 3;
                }
                if (depth == 0) {
                    break;
                }
            }
        }
        String superName = null;
        if (peek() == TokenType.EXTENDS) {
            take();
            superName = parseTypeReference().name();
        }
        List<String> implementsList = new ArrayList<>();
        if (peek() == TokenType.IMPLEMENTS) {
            take();
            implementsList.add(IdentifierOrKeywordAsName());
            while (peek() == TokenType.COMMA) {
                take();
                implementsList.add(IdentifierOrKeywordAsName());
            }
        }
        expect(TokenType.LBRACE);

        List<FieldDeclaration> fields = new ArrayList<>();
        List<ConstructorDeclaration> constructors = new ArrayList<>();
        List<MethodDeclaration> methods = new ArrayList<>();

        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            parseClassMember(name, fields, constructors, methods);
        }
        expect(TokenType.RBRACE);
        if (name == null) {
            return null;
        }
        return new ClassDeclaration(start, name, modifiers, superName, fields,
                constructors, methods, null, implementsList, false, null, typeParams);
    }

    /**
     * interface Name { void m(); } — M6 subset: abstract methods (no
     * bodies), no default methods, no constants.
     */
    private ClassDeclaration parseInterfaceDeclaration(SourcePosition start,
                                                       List<Modifier> modifiers) {
        expect(TokenType.INTERFACE);
        String name = expectIdentifier("interface name");
        // type parameters: skipped (erasure)
        if (peek() == TokenType.LT) {
            int depth = 0;
            while (peek() != TokenType.EOF) {
                TokenType t = take().type();
                if (t == TokenType.LT) {
                    depth++;
                } else if (t == TokenType.GT) {
                    depth--;
                } else if (t == TokenType.SHR) {
                    depth -= 2;
                } else if (t == TokenType.USHR) {
                    depth -= 3;
                }
                if (depth == 0) {
                    break;
                }
            }
        }
        expect(TokenType.LBRACE);
        List<MethodDeclaration> methods = new ArrayList<>();
        List<FieldDeclaration> noFields = new ArrayList<>();
        List<ConstructorDeclaration> noCtors = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            if (peek() == TokenType.DEFAULT) {
                // default method: parsed as a method with a body
                take();
                SourcePosition mstart = current().position();
                List<Modifier> mmods = new ArrayList<>(modifiers);
                mmods.add(Modifier.PUBLIC);
                TypeReference returnType = parseTypeReference();
                String mname = expectIdentifier("default method name");
                List<ParameterDeclaration> mparams = parseParameterList();
                BlockStatement mbody = (BlockStatement) parseMethodBody(false);
                methods.add(new MethodDeclaration(mstart, mname, mmods, returnType,
                        mparams, mbody));
                continue;
            }
            parseClassMember(name, noFields, new ArrayList<>(), methods);
        }
        expect(TokenType.RBRACE);
        return new ClassDeclaration(start, name, modifiers, null,
                noFields, noCtors, methods, null, List.of(), true);
    }

    /**
     * record Point(int x, int y) { } — components plus an optional body of
     * methods. The generator synthesises the canonical constructor,
     * accessors, equals, hashCode and toString.
     */
    private ClassDeclaration parseRecordDeclaration(SourcePosition start,
                                                     List<Modifier> modifiers) {
        expect(TokenType.RECORD);
        String name = expectIdentifier("record name");
        // type parameters: skipped (erasure)
        if (peek() == TokenType.LT) {
            int depth = 0;
            while (peek() != TokenType.EOF) {
                TokenType t = take().type();
                if (t == TokenType.LT) {
                    depth++;
                } else if (t == TokenType.GT) {
                    depth--;
                } else if (t == TokenType.SHR) {
                    depth -= 2;
                } else if (t == TokenType.USHR) {
                    depth -= 3;
                }
                if (depth == 0) {
                    break;
                }
            }
        }
        expect(TokenType.LPAREN);
        List<io.jocompiler.frontend.ast.ClassDeclaration.RecordComponent> components =
                new ArrayList<>();
        while (peek() != TokenType.RPAREN && peek() != TokenType.EOF) {
            TypeReference type = parseTypeReference();
            String componentName = expectIdentifier("record component name");
            components.add(new io.jocompiler.frontend.ast.ClassDeclaration.RecordComponent(
                    componentName, type));
            if (peek() == TokenType.COMMA) {
                take();
            }
        }
        expect(TokenType.RPAREN);
        // implements clause
        List<String> implementsList = new ArrayList<>();
        if (peek() == TokenType.IMPLEMENTS) {
            take();
            implementsList.add(IdentifierOrKeywordAsName());
            while (peek() == TokenType.COMMA) {
                take();
                implementsList.add(IdentifierOrKeywordAsName());
            }
        }
        expect(TokenType.LBRACE);
        List<MethodDeclaration> methods = new ArrayList<>();
        List<FieldDeclaration> noFields = new ArrayList<>();
        List<ConstructorDeclaration> noCtors = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            parseClassMember(name, noFields, new ArrayList<>(), methods);
        }
        expect(TokenType.RBRACE);
        return new ClassDeclaration(start, name, modifiers, "java/lang/Record",
                noFields, noCtors, methods, null, implementsList, false, components);
    }

    /**
     * enum Name { A, B, C } — M6 subset: plain constants (no constructor
     * arguments, no constant bodies); methods in the body are allowed.
     */
    private ClassDeclaration parseEnumDeclaration(SourcePosition start, List<Modifier> modifiers) {
        expect(TokenType.ENUM);
        String name = expectIdentifier("enum name");
        // optional constructor argument declarations: enum Planet(name, mass)
        // bare names (the types live in the constructor declaration)
        List<ParameterDeclaration> ctorParams = new ArrayList<>();
        if (peek() == TokenType.LPAREN) {
            take();
            while (peek() == TokenType.IDENTIFIER) {
                SourcePosition ppos = current().position();
                String pname = take().text();
                ctorParams.add(new ParameterDeclaration(ppos,
                        new ArrayList<>(), new TypeReference(ppos, "Object", 0), pname));
                if (peek() == TokenType.COMMA) {
                    take();
                }
            }
            expect(TokenType.RPAREN);
        }
        expect(TokenType.LBRACE);
        List<String> constants = new ArrayList<>();
        // per-constant constructor arguments, aligned by constant name
        List<List<Expression>> constantArgs = new ArrayList<>();
        while (peek() == TokenType.IDENTIFIER) {
            String constantName = take().text();
            List<Expression> args = new ArrayList<>();
            if (peek() == TokenType.LPAREN) {
                take();
                if (peek() != TokenType.RPAREN) {
                    args.add(parseExpression());
                    while (peek() == TokenType.COMMA) {
                        take();
                        args.add(parseExpression());
                    }
                }
                expect(TokenType.RPAREN);
            }
            constants.add(constantName);
            constantArgs.add(args);
            if (peek() == TokenType.COMMA) {
                take();
                continue;
            }
            break;
        }
        // trailing semicolon before optional members
        if (peek() == TokenType.SEMICOLON) {
            take();
        }
        List<MethodDeclaration> methods = new ArrayList<>();
        List<FieldDeclaration> fields = new ArrayList<>();
        List<ConstructorDeclaration> ctors = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            parseClassMember(name, fields, ctors, methods);
        }
        expect(TokenType.RBRACE);
        ClassDeclaration decl = new ClassDeclaration(start, name, modifiers, "java/lang/Enum",
                fields, ctors, methods, constants);
        decl.setEnumConstructorParameters(ctorParams);
        decl.setEnumConstantArguments(constantArgs);
        return decl;
    }

    /**
     * Parses one class member, dispatching on lookahead. A constructor is
     * recognised because its name equals the class name.
     */
    private void parseClassMember(String className,
                                  List<FieldDeclaration> fields,
                                  List<ConstructorDeclaration> constructors,
                                  List<MethodDeclaration> methods) {
        SourcePosition start = current().position();
        List<Modifier> modifiers = parseModifiers();

        // generic method type parameters: static <T> T pick(...)
        // — skipped (erasure), same as class/interface type parameters
        if (peek() == TokenType.LT) {
            int depth = 0;
            while (peek() != TokenType.EOF) {
                TokenType t = take().type();
                if (t == TokenType.LT) {
                    depth++;
                } else if (t == TokenType.GT) {
                    depth--;
                } else if (t == TokenType.SHR) {
                    depth -= 2;
                } else if (t == TokenType.USHR) {
                    depth -= 3;
                }
                if (depth == 0) {
                    break;
                }
            }
        }

        // Type or constructor name
        if (peek() == TokenType.IDENTIFIER && peek(1) == TokenType.LPAREN
                && current().text() != null && current().text().equals(className)) {
            // constructor
            take(); // name
            List<ParameterDeclaration> parameters = parseParameterList();
            BlockStatement body = (BlockStatement) parseMethodBody(true);
            constructors.add(new ConstructorDeclaration(start, modifiers, parameters, body));
            return;
        }

        TypeReference type = parseTypeReference();
        String memberName = expectIdentifier("member name");

        if (peek() == TokenType.LPAREN) {
            List<ParameterDeclaration> parameters = parseParameterList();
            if (peek() == TokenType.THROWS) {
                error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                        "throws clauses are not supported in Milestone 1 (planned: M4)", current());
                while (peek() != TokenType.LBRACE && peek() != TokenType.SEMICOLON && peek() != TokenType.EOF) {
                    take();
                }
            }
            BlockStatement body = (BlockStatement) parseMethodBody(false);
            methods.add(new MethodDeclaration(start, memberName, modifiers, type, parameters, body));
            return;
        }

        // field: the member name already read is the first declarator
        List<VariableDeclarator> declarators = new ArrayList<>();
        VariableDeclarator first = finishDeclarator(memberName, start);
        declarators.add(first);
        while (peek() == TokenType.COMMA) {
            take();
            SourcePosition declaratorPosition = current().position();
            String next = expectIdentifier("variable name");
            declarators.add(finishDeclarator(next, declaratorPosition));
        }
        expect(TokenType.SEMICOLON);
        fields.add(new FieldDeclaration(start, modifiers, type, declarators));
    }

    /** Reads the optional initializer of one declarator whose name is consumed. */
    private VariableDeclarator finishDeclarator(String name, SourcePosition position) {
        Expression initializer = null;
        if (peek() == TokenType.ASSIGN) {
            take();
            initializer = parseExpression();
        }
        return new VariableDeclarator(position, name, initializer);
    }

    private Statement parseMethodBody(boolean required) {
        if (peek() == TokenType.LBRACE) {
            return parseBlock();
        }
        if (peek() == TokenType.SEMICOLON) {
            take();
            return null;
        }
        if (required) {
            error(DiagnosticCode.PARSE_EXPECTED, "expected method body", current());
        } else {
            error(DiagnosticCode.PARSE_EXPECTED, "expected method body or semicolon", current());
        }
        return null;
    }

    private List<ParameterDeclaration> parseParameterList() {
        expect(TokenType.LPAREN);
        List<ParameterDeclaration> parameters = new ArrayList<>();
        if (peek() != TokenType.RPAREN) {
            while (true) {
                SourcePosition start = current().position();
                List<Modifier> modifiers = new ArrayList<>();
                if (peek() == TokenType.FINAL) {
                    modifiers.add(Modifier.FINAL);
                    take();
                }
                TypeReference type = parseTypeReference();
                if (peek() == TokenType.IDENTIFIER) {
                    String name = take().text();
                    parameters.add(new ParameterDeclaration(start, modifiers, type, name));
                } else {
                    error(DiagnosticCode.PARSE_EXPECTED, "expected parameter name", current());
                }
                if (peek() == TokenType.COMMA) {
                    take();
                    continue;
                }
                break;
            }
        }
        expect(TokenType.RPAREN);
        return parameters;
    }

    /** Parses {@code {e1, e2, ...}} including nested initializers. */
    private io.jocompiler.frontend.ast.expr.ArrayInitializerExpression parseArrayInitializer() {
        SourcePosition start = current().position();
        expect(TokenType.LBRACE);
        List<Expression> elements = new ArrayList<>();
        if (peek() != TokenType.RBRACE) {
            while (true) {
                if (peek() == TokenType.LBRACE) {
                    elements.add(parseArrayInitializer());
                } else {
                    elements.add(parseExpression());
                }
                if (peek() == TokenType.COMMA) {
                    take();
                    // trailing comma allowed before }
                    if (peek() == TokenType.RBRACE) {
                        break;
                    }
                    continue;
                }
                break;
            }
        }
        expect(TokenType.RBRACE);
        return new io.jocompiler.frontend.ast.expr.ArrayInitializerExpression(start, elements);
    }

    private List<VariableDeclarator> parseVariableDeclarators() {
        List<VariableDeclarator> declarators = new ArrayList<>();
        while (true) {
            SourcePosition start = current().position();
            String name = expectIdentifier("variable name");
            Expression initializer = null;
            if (peek() == TokenType.ASSIGN) {
                take();
                if (peek() == TokenType.LBRACE) {
                    initializer = parseArrayInitializer();
                } else {
                    initializer = parseExpression();
                }
            }
            declarators.add(new VariableDeclarator(start, name, initializer));
            if (peek() == TokenType.COMMA) {
                take();
                continue;
            }
            break;
        }
        return declarators;
    }

    // ==================================================================
    // Modifiers and types

    private List<Modifier> parseModifiers() {
        List<Modifier> modifiers = new ArrayList<>();
        while (true) {
            switch (peek()) {
                case PUBLIC: modifiers.add(Modifier.PUBLIC); take(); break;
                case PRIVATE: modifiers.add(Modifier.PRIVATE); take(); break;
                case PROTECTED: modifiers.add(Modifier.PROTECTED); take(); break;
                case STATIC: modifiers.add(Modifier.STATIC); take(); break;
                case FINAL: modifiers.add(Modifier.FINAL); take(); break;
                case ABSTRACT: modifiers.add(Modifier.ABSTRACT); take(); break;
                default:
                    return modifiers;
            }
        }
    }

    /** Parses a type: name with optional array dims. */
    private TypeReference parseTypeReference() {
        Token start = current();
        // primitive type names are keywords, not identifiers
        TokenType t = peek();
        if (isPrimitiveType(t)) {
            take();
            int dims = 0;
            while (peek() == TokenType.LBRACKET) {
                take();
                expect(TokenType.RBRACKET);
                dims++;
            }
            return new TypeReference(start.position(), primitiveNameOf(t), dims);
        }
        String name = IdentifierOrKeywordAsName();
        while (peek() == TokenType.DOT) {
            take();
            name = name + "." + IdentifierOrKeywordAsName();
        }
        // type arguments: List<String>, Map<K,V>, diamond <>
        List<TypeReference> typeArguments = new ArrayList<>();
        if (peek() == TokenType.LT) {
            take();
            if (peek() == TokenType.GT) {
                take(); // diamond <>: erased, no arguments
            } else {
                typeArguments.add(parseTypeReference());
                while (peek() == TokenType.COMMA) {
                    take();
                    typeArguments.add(parseTypeReference());
                }
                expect(TokenType.GT);
            }
        }
        int dims = 0;
        while (peek() == TokenType.LBRACKET) {
            take();
            expect(TokenType.RBRACKET);
            dims++;
        }
        return new TypeReference(start.position(), name, dims, typeArguments);
    }

    /** Parses a qualified name (packages, imports). */
    private String parseQualifiedName() {
        StringBuilder sb = new StringBuilder(IdentifierOrKeywordAsName());
        while (peek() == TokenType.DOT) {
            take();
            sb.append('.').append(IdentifierOrKeywordAsName());
        }
        return sb.toString();
    }

    /** Identifier, accepting contextual keywords used as names. */
    private String IdentifierOrKeywordAsName() {
        TokenType t = peek();
        if (t == TokenType.IDENTIFIER || t == TokenType.VAR || t == TokenType.RECORD
                || t == TokenType.YIELD || t == TokenType.SEALED || t == TokenType.PERMITS) {
            return take().text();
        }
        // primitive types can appear in type positions
        if (t == TokenType.INT || t == TokenType.LONG || t == TokenType.BOOLEAN
                || t == TokenType.CHAR || t == TokenType.BYTE || t == TokenType.SHORT
                || t == TokenType.FLOAT || t == TokenType.DOUBLE || t == TokenType.VOID) {
            return take().text();
        }
        error(DiagnosticCode.PARSE_EXPECTED, "expected identifier, found " + current().type(), current());
        return take().text() != null ? current().text() : "<error>";
    }

    private String expectIdentifier(String what) {
        TokenType t = peek();
        if (t == TokenType.IDENTIFIER || t == TokenType.VAR || t == TokenType.RECORD
                || t == TokenType.YIELD || t == TokenType.SEALED || t == TokenType.PERMITS
                || t == TokenType.INT || t == TokenType.LONG || t == TokenType.BOOLEAN
                || t == TokenType.CHAR || t == TokenType.BYTE || t == TokenType.SHORT
                || t == TokenType.FLOAT || t == TokenType.DOUBLE || t == TokenType.VOID) {
            return take().text();
        }
        error(DiagnosticCode.PARSE_EXPECTED, "expected " + what + ", found " + current().type(), current());
        take();
        return "<error>";
    }

    // ==================================================================
    // Statements

    private BlockStatement parseBlock() {
        Token start = current();
        expect(TokenType.LBRACE);
        List<Statement> statements = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            parseStatement(statements);
        }
        expect(TokenType.RBRACE);
        return new BlockStatement(start.position(), statements);
    }

    private void parseStatement(List<Statement> out) {
        SourcePosition start = current().position();
        switch (peek()) {
            case LBRACE:
                out.add(parseBlock());
                return;
            case SEMICOLON:
                take();
                return;
            case IF: {
                take();
                expect(TokenType.LPAREN);
                Expression condition = parseExpression();
                expect(TokenType.RPAREN);
                Statement thenBranch = parseSingleStatement();
                Statement elseBranch = null;
                if (peek() == TokenType.ELSE) {
                    take();
                    elseBranch = parseSingleStatement();
                }
                out.add(new IfStatement(start, condition, thenBranch, elseBranch));
                return;
            }
            case WHILE: {
                take();
                expect(TokenType.LPAREN);
                Expression condition = parseExpression();
                expect(TokenType.RPAREN);
                Statement body = parseSingleStatement();
                out.add(new WhileStatement(start, condition, body, false));
                return;
            }
            case DO: {
                take();
                Statement body = parseSingleStatement();
                expect(TokenType.WHILE);
                expect(TokenType.LPAREN);
                Expression condition = parseExpression();
                expect(TokenType.RPAREN);
                expect(TokenType.SEMICOLON);
                out.add(new WhileStatement(start, condition, body, true));
                return;
            }
            case FOR: {
                out.add(parseForStatement());
                return;
            }
            case RETURN: {
                take();
                Expression value = null;
                if (peek() != TokenType.SEMICOLON) {
                    value = parseExpression();
                }
                expect(TokenType.SEMICOLON);
                out.add(new ReturnStatement(start, value));
                return;
            }
            case THROW: {
                take();
                Expression exception = parseExpression();
                expect(TokenType.SEMICOLON);
                out.add(new io.jocompiler.frontend.ast.stmt.ThrowStatement(start, exception));
                return;
            }
            case TRY: {
                out.add(parseTryStatement());
                return;
            }
            case ASSERT, SYNCHRONIZED: {
                error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                        "assert/synchronized are not supported in v1 (design reference only)",
                        current());
                synchronizeToStatement();
                return;
            }
            case BREAK: {
                take();
                String label = null;
                if (peek() == TokenType.IDENTIFIER) {
                    label = take().text();
                }
                expect(TokenType.SEMICOLON);
                out.add(new io.jocompiler.frontend.ast.stmt.BreakStatement(start, label));
                return;
            }
            case CONTINUE: {
                take();
                String label = null;
                if (peek() == TokenType.IDENTIFIER) {
                    label = take().text();
                }
                expect(TokenType.SEMICOLON);
                out.add(new io.jocompiler.frontend.ast.stmt.ContinueStatement(start, label));
                return;
            }
            case SWITCH: {
                out.add(parseSwitchStatement());
                return;
            }
            case FINAL: {
                List<Modifier> modifiers = parseModifiers();
                out.add(parseLocalVariableStatement(modifiers));
                return;
            }
            default:
                // local variable declaration or expression statement: lookahead
                if (looksLikeLocalVariableDeclaration()) {
                    out.add(parseLocalVariableStatement(new ArrayList<>()));
                    return;
                }
                Expression expr = parseExpression();
                if (peek() == TokenType.COLON && expr instanceof IdentifierExpression lid) {
                    // label: statement — a loop label for break/continue
                    take(); // ':'
                    // labels apply to loops (and blocks); parse the next stmt
                    List<Statement> inner = new ArrayList<>();
                    parseStatement(inner);
                    Statement labeled = inner.isEmpty()
                            ? new io.jocompiler.frontend.ast.stmt.BlockStatement(start, List.of())
                            : inner.get(0);
                    out.add(new io.jocompiler.frontend.ast.stmt.LabeledStatement(start,
                            lid.name(), labeled));
                    return;
                }
                expect(TokenType.SEMICOLON);
                out.add(new ExpressionStatement(start, expr));
        }
    }

    private Statement parseSingleStatement() {
        List<Statement> out = new ArrayList<>();
        parseStatement(out);
        if (out.size() == 1) {
            return out.get(0);
        }
        return new BlockStatement(current().position(), out);
    }

    /**
     * Classic switch: {@code switch (sel) { case C1: ... break; default: ... }}.
     * Case labels are constant expressions; fall-through preserved.
     */
    /** try / catch (...) / finally */
    private Statement parseTryStatement() {
        SourcePosition start = current().position();
        expect(TokenType.TRY);
        BlockStatement tryBody = parseBlock();
        List<io.jocompiler.frontend.ast.stmt.TryStatement.CatchClause> catches = new ArrayList<>();
        Statement finallyBody = null;
        while (peek() == TokenType.CATCH) {
            take();
            expect(TokenType.LPAREN);
            TypeReference exceptionType = parseTypeReference();
            String variableName = expectIdentifier("catch variable");
            expect(TokenType.RPAREN);
            BlockStatement catchBody = parseBlock();
            catches.add(new io.jocompiler.frontend.ast.stmt.TryStatement.CatchClause(
                    exceptionType, variableName, catchBody));
        }
        if (peek() == TokenType.FINALLY) {
            take();
            finallyBody = parseBlock();
        }
        if (catches.isEmpty() && finallyBody == null) {
            error(DiagnosticCode.PARSE_EXPECTED,
                    "try requires at least one catch clause or a finally block", current());
        }
        return new io.jocompiler.frontend.ast.stmt.TryStatement(start, tryBody, catches, finallyBody);
    }

    /**
     * Switch expression: {@code switch (x) { case 1 -> 10; default -> 0; }}.
     * Arrow cases only (block bodies with yield arrive later).
     */
    private Expression parseSwitchExpression() {
        SourcePosition start = current().position();
        expect(TokenType.SWITCH);
        expect(TokenType.LPAREN);
        Expression selector = parseExpression();
        expect(TokenType.RPAREN);
        expect(TokenType.LBRACE);
        List<io.jocompiler.frontend.ast.expr.SwitchExpression.Case> cases = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            boolean isDefault = false;
            io.jocompiler.frontend.ast.Expression constant = null;
            if (peek() == TokenType.CASE) {
                take();
                constant = parseExpression();
            } else if (peek() == TokenType.DEFAULT) {
                take();
                isDefault = true;
            } else {
                error(DiagnosticCode.PARSE_EXPECTED, "expected 'case' or 'default'", current());
                while (peek() != TokenType.CASE && peek() != TokenType.DEFAULT
                        && peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
                    take();
                }
                continue;
            }
            if (peek() == TokenType.ARROW) {
                take();
            } else {
                error(DiagnosticCode.UNSUPPORTED_CONSTRUCT,
                        "switch expressions use '->' cases (':' bodies are statements)", current());
                // recover to the next case
                while (peek() != TokenType.CASE && peek() != TokenType.DEFAULT
                        && peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
                    take();
                }
                continue;
            }
            Expression result = parseExpression();
            expect(TokenType.SEMICOLON);
            cases.add(new io.jocompiler.frontend.ast.expr.SwitchExpression.Case(
                    isDefault ? null : constant, isDefault, result));
        }
        expect(TokenType.RBRACE);
        return new io.jocompiler.frontend.ast.expr.SwitchExpression(start, selector, cases);
    }

    private Statement parseSwitchStatement() {
        SourcePosition start = current().position();
        expect(TokenType.SWITCH);
        expect(TokenType.LPAREN);
        Expression selector = parseExpression();
        expect(TokenType.RPAREN);
        expect(TokenType.LBRACE);
        List<io.jocompiler.frontend.ast.stmt.SwitchStatement.SwitchCase> cases = new ArrayList<>();
        while (peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
            boolean isDefault = false;
            io.jocompiler.frontend.ast.Expression constant = null;
            if (peek() == TokenType.CASE) {
                take();
                constant = parseExpression();
            } else if (peek() == TokenType.DEFAULT) {
                take();
                isDefault = true;
            } else {
                error(DiagnosticCode.PARSE_EXPECTED, "expected 'case' or 'default'", current());
                // recover: skip to next case-like token
                while (peek() != TokenType.CASE && peek() != TokenType.DEFAULT
                        && peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
                    take();
                }
                continue;
            }
            expect(TokenType.COLON);
            List<Statement> body = new ArrayList<>();
            while (peek() != TokenType.CASE && peek() != TokenType.DEFAULT
                    && peek() != TokenType.RBRACE && peek() != TokenType.EOF) {
                parseStatement(body);
            }
            cases.add(new io.jocompiler.frontend.ast.stmt.SwitchStatement.SwitchCase(
                    isDefault ? null : constant, body));
        }
        expect(TokenType.RBRACE);
        return new io.jocompiler.frontend.ast.stmt.SwitchStatement(start, selector, cases);
    }

    private LocalVariableStatement parseLocalVariableStatement(List<Modifier> modifiers) {
        SourcePosition start = current().position();
        TypeReference type = parseTypeReference();
        List<VariableDeclarator> declarators = parseVariableDeclarators();
        expect(TokenType.SEMICOLON);
        return new LocalVariableStatement(start, modifiers, type, declarators);
    }

    private Statement parseForStatement() {
        SourcePosition start = current().position();
        expect(TokenType.FOR);
        expect(TokenType.LPAREN);
        // enhanced for: for (Type name : expr)
        if (isTypeStart(peek())) {
            int save = pos;
            TypeReference elementType = parseTypeReference();
            if (peek() == TokenType.IDENTIFIER && peek(1) == TokenType.COLON) {
                String variableName = take().text();
                take(); // ':'
                Expression iterable = parseExpression();
                expect(TokenType.RPAREN);
                Statement body = parseSingleStatement();
                return new io.jocompiler.frontend.ast.stmt.ForEachStatement(
                        start, elementType, variableName, iterable, body);
            }
            pos = save; // plain for: rewind
        }
        Statement initializer = null;
        if (peek() == TokenType.SEMICOLON) {
            take();
        } else if (peek() == TokenType.FINAL
                || (isTypeStart(peek()) && looksLikeLocalVariableDeclaration())) {
            initializer = parseLocalVariableNoSemicolon(new ArrayList<>());
            expect(TokenType.SEMICOLON);
        } else {
            Expression init = parseExpression();
            expect(TokenType.SEMICOLON);
            initializer = new ExpressionStatement(start, init);
        }
        Expression condition = null;
        if (peek() != TokenType.SEMICOLON) {
            condition = parseExpression();
        }
        expect(TokenType.SEMICOLON);
        Expression update = null;
        if (peek() != TokenType.RPAREN) {
            update = parseExpression();
        }
        expect(TokenType.RPAREN);
        Statement body = parseSingleStatement();
        return new ForStatement(start, initializer, condition, update, body);
    }

    private LocalVariableStatement parseLocalVariableNoSemicolon(List<Modifier> modifiers) {
        SourcePosition start = current().position();
        TypeReference type = parseTypeReference();
        List<VariableDeclarator> declarators = parseVariableDeclarators();
        return new LocalVariableStatement(start, modifiers, type, declarators);
    }

    /**
     * Disambiguates {@code Foo f = ...;} (declaration) from
     * {@code foo();} (expression). Lookahead: Identifier Identifier, or
     * Identifier [ ] Identifier, or Identifier [ ] = ...
     */
    private boolean looksLikeLocalVariableDeclaration() {
        int i = pos;
        // must start with a type-ish token
        if (!isTypeStart(tokens.get(i).type())) {
            return false;
        }
        // primitives: int x = ...
        TokenType first = tokens.get(i).type();
        if (isPrimitiveType(first)) {
            return true;
        }
        // qualified/simple name
        i = skipQualifiedIdentifier(i);
        if (i < 0) {
            return false;
        }
        // generic type arguments: skip <...> (balanced, handles nested and >>)
        if (tokens.get(i).type() == TokenType.LT) {
            int depth = 0;
            while (i < tokens.size()) {
                TokenType t = tokens.get(i).type();
                if (t == TokenType.LT) {
                    depth++;
                } else if (t == TokenType.GT) {
                    depth--;
                } else if (t == TokenType.SHR) {
                    depth -= 2;
                } else if (t == TokenType.USHR) {
                    depth -= 3;
                }
                i++;
                if (depth == 0) {
                    break;
                }
            }
            if (depth != 0) {
                return false;
            }
        }
        // array dims
        while (tokens.get(i).type() == TokenType.LBRACKET) {
            i += 2; // '[' ']'
            if (i >= tokens.size()) {
                return false;
            }
        }
        TokenType next = tokens.get(i).type();
        return next == TokenType.IDENTIFIER || next == TokenType.VAR || next == TokenType.RECORD
                || next == TokenType.YIELD || next == TokenType.SEALED || next == TokenType.PERMITS;
    }

    /**
     * Cast lookahead: '(' primitive-or-name ')' — an identifier after the
     * closing paren (not '(' which would be a parenthesised expression
     * followed by a call, not a cast).
     */
    private boolean isCastTypeAhead() {
        TokenType afterParen = peek(1);
        if (!isPrimitiveType(afterParen) && afterParen != TokenType.IDENTIFIER) {
            return false;
        }
        // scan for the ')' at the RELATIVE offset from the current '('
        int i = 2;
        while (pos + i < tokens.size()) {
            TokenType t = tokens.get(pos + i).type();
            if (t == TokenType.RPAREN) {
                // a cast's operand must START right after the ')': a call's
                // argument list is followed by ; ) , operators or EOF
                TokenType after = pos + i + 1 < tokens.size()
                        ? tokens.get(pos + i + 1).type() : TokenType.EOF;
                return startsUnaryExpression(after);
            }
            if (t == TokenType.DOT && afterParen == TokenType.IDENTIFIER) {
                i += 2; // qualified name component
                continue;
            }
            return false; // anything else: parenthesised expression
        }
        return false;
    }

    /** True when the token can begin the operand of a cast. */
    private boolean startsUnaryExpression(TokenType t) {
        return t == TokenType.IDENTIFIER || t == TokenType.VAR || t == TokenType.RECORD
                || t == TokenType.YIELD || t == TokenType.SEALED || t == TokenType.PERMITS
                || t == TokenType.STRING_LITERAL || t == TokenType.CHAR_LITERAL
                || t == TokenType.INT_LITERAL || t == TokenType.LONG_LITERAL
                || t == TokenType.FLOAT_LITERAL || t == TokenType.DOUBLE_LITERAL
                || t == TokenType.TRUE || t == TokenType.FALSE || t == TokenType.NULL
                || t == TokenType.LPAREN || t == TokenType.NEW || t == TokenType.NOT
                || t == TokenType.MINUS || t == TokenType.PLUS || t == TokenType.BIT_NOT
                || t == TokenType.INCR || t == TokenType.DECR || t == TokenType.SWITCH;
    }

    /** Name invoked by a call on the given postfix primary. */
    private String calleeNameOf(Expression primary) {
        if (primary instanceof FieldAccessExpression fa) {
            return fa.name();
        }
        return null;
    }

    /** Receiver of a chained call (the FieldAccess receiver). */
    private Expression receiverOf(Expression primary) {
        if (primary instanceof FieldAccessExpression fa) {
            return fa.receiver();
        }
        return null;
    }

    /** Source name of a primitive type keyword (void included). */
    private String primitiveNameOf(TokenType t) {
        return switch (t) {
            case INT -> "int";
            case LONG -> "long";
            case FLOAT -> "float";
            case DOUBLE -> "double";
            case BOOLEAN -> "boolean";
            case BYTE -> "byte";
            case SHORT -> "short";
            case CHAR -> "char";
            case VOID -> "void";
            default -> throw new IllegalArgumentException("not a primitive: " + t);
        };
    }

    private boolean isTypeStart(TokenType t) {
        return t == TokenType.IDENTIFIER || t == TokenType.VAR || t == TokenType.RECORD
                || t == TokenType.YIELD || t == TokenType.SEALED || t == TokenType.PERMITS
                || isPrimitiveType(t);
    }

    private boolean isPrimitiveType(TokenType t) {
        return t == TokenType.INT || t == TokenType.LONG || t == TokenType.BOOLEAN
                || t == TokenType.CHAR || t == TokenType.BYTE || t == TokenType.SHORT
                || t == TokenType.FLOAT || t == TokenType.DOUBLE || t == TokenType.VOID;
    }

    private int skipQualifiedIdentifier(int i) {
        TokenType t = tokens.get(i).type();
        if (!isTypeStart(t)) {
            return -1;
        }
        i++;
        while (i + 1 < tokens.size() && tokens.get(i).type() == TokenType.DOT
                && isTypeStart(tokens.get(i + 1).type())) {
            i += 2;
        }
        return i;
    }

    // ==================================================================
    // Expressions (precedence climbing, JLS 15.2 levels)

    public Expression parseExpression() {
        return parseAssignment();
    }

    private Expression parseAssignment() {
        Expression left = parseConditional();
        if (peek() == TokenType.ASSIGN) {
            take();
            Expression value = parseAssignment();
            return new AssignmentExpression(left.position(), left, value);
        }
        io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator compound =
                compoundOperator(peek());
        if (compound != null) {
            take();
            Expression value = parseAssignment();
            return new io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression(
                    left.position(), compound, left, value);
        }
        return left;
    }

    private io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator compoundOperator(TokenType t) {
        return switch (t) {
            case PLUS_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.PLUS;
            case MINUS_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.MINUS;
            case STAR_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.STAR;
            case SLASH_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.SLASH;
            case PERCENT_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.PERCENT;
            case AND_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.AND;
            case OR_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.OR;
            case XOR_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.XOR;
            case SHL_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.SHL;
            case SHR_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.SHR;
            case USHR_ASG -> io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression.Operator.USHR;
            default -> null;
        };
    }

    private Expression parseConditional() {
        Expression condition = parseBinary(0);
        if (peek() == TokenType.QUESTION) {
            take();
            Expression thenValue = parseExpression();
            expect(TokenType.COLON);
            Expression elseValue = parseAssignment();
            return new io.jocompiler.frontend.ast.expr.ConditionalExpression(
                    condition.position(), condition, thenValue, elseValue);
        }
        return condition;
    }

    private Expression parseBinary(int minPrecedence) {
        Expression left = parseUnary();
        while (true) {
            BinaryExpression.Operator op = binaryOperator(peek());
            if (op == null) {
                return left;
            }
            int precedence = precedenceOf(op);
            if (precedence < minPrecedence) {
                return left;
            }
            take();
            Expression right = parseBinary(precedence + 1);
            left = new BinaryExpression(left.position(), op, left, right);
        }
    }

    private BinaryExpression.Operator binaryOperator(TokenType t) {
        return switch (t) {
            case PLUS -> BinaryExpression.Operator.PLUS;
            case MINUS -> BinaryExpression.Operator.MINUS;
            case STAR -> BinaryExpression.Operator.STAR;
            case SLASH -> BinaryExpression.Operator.SLASH;
            case PERCENT -> BinaryExpression.Operator.PERCENT;
            case EQ -> BinaryExpression.Operator.EQ;
            case NE -> BinaryExpression.Operator.NE;
            case LT -> BinaryExpression.Operator.LT;
            case GT -> BinaryExpression.Operator.GT;
            case LE -> BinaryExpression.Operator.LE;
            case GE -> BinaryExpression.Operator.GE;
            case INSTANCEOF -> BinaryExpression.Operator.INSTANCEOF;
            case AND -> BinaryExpression.Operator.AND;
            case OR -> BinaryExpression.Operator.OR;
            case XOR -> BinaryExpression.Operator.XOR;
            case SHL -> BinaryExpression.Operator.SHL;
            case SHR -> BinaryExpression.Operator.SHR;
            case USHR -> BinaryExpression.Operator.USHR;
            case LOGICAL_AND -> BinaryExpression.Operator.LOGICAL_AND;
            case LOGICAL_OR -> BinaryExpression.Operator.LOGICAL_OR;
            default -> null;
        };
    }

    private int precedenceOf(BinaryExpression.Operator op) {
        // JLS 15.2 binary operator precedence, lowest to highest.
        return switch (op) {
            case LOGICAL_OR -> 1;   // ||
            case LOGICAL_AND -> 2;  // &&
            case OR -> 3;           // |  (bitwise inclusive or)
            case XOR -> 4;          // ^
            case AND -> 5;          // &
            case EQ, NE -> 6;       // == !=
            case LT, GT, LE, GE, INSTANCEOF -> 7; // relational
            case SHL, SHR, USHR -> 8;  // << >> >>>
            case PLUS, MINUS -> 9;      // additive
            case STAR, SLASH, PERCENT -> 10; // multiplicative
        };
    }

    private Expression parseUnary() {
        // cast expression at the start: ( type ) unary
        if (peek() == TokenType.LPAREN && isCastTypeAhead()) {
            SourcePosition castPos = current().position();
            take(); // (
            TypeReference castType = parseTypeReference();
            expect(TokenType.RPAREN);
            Expression operand = parseUnary();
            return new io.jocompiler.frontend.ast.expr.CastExpression(castPos, castType, operand);
        }
        switch (peek()) {
            case PLUS: {
                take();
                return new UnaryExpression(current().position(), UnaryExpression.Operator.PLUS, parseUnary(), false);
            }
            case MINUS: {
                SourcePosition at = current().position();
                take();
                return new UnaryExpression(at, UnaryExpression.Operator.MINUS, parseUnary(), false);
            }
            case NOT: {
                SourcePosition at = current().position();
                take();
                return new UnaryExpression(at, UnaryExpression.Operator.NOT, parseUnary(), false);
            }
            case BIT_NOT: {
                SourcePosition at = current().position();
                take();
                return new UnaryExpression(at, UnaryExpression.Operator.BIT_NOT, parseUnary(), false);
            }
            case INCR: {
                SourcePosition at = current().position();
                take();
                Expression operand = parseUnary();
                return new UnaryExpression(at, UnaryExpression.Operator.PREFIX_INCREMENT, operand, false);
            }
            case DECR: {
                SourcePosition at = current().position();
                take();
                Expression operand = parseUnary();
                return new UnaryExpression(at, UnaryExpression.Operator.PREFIX_DECREMENT, operand, false);
            }
            default:
                return parsePostfix();
        }
    }

    private Expression parsePostfix() {
        Expression primary = parsePrimary();
        while (true) {
            switch (peek()) {
                case DOT: {
                    take();
                    String name = IdentifierOrKeywordAsName();
                    if (peek() == TokenType.LPAREN) {
                        List<Expression> arguments = parseArguments();
                        primary = new MethodInvocationExpression(primary.position(), primary, name, arguments);
                    } else {
                        primary = new FieldAccessExpression(primary.position(), primary, name);
                    }
                    continue;
                }
                case LPAREN: {
                    // cast expression: ( type ) unary — only when the
                    // primary so far is not a name (a name followed by '('
                    // is a method call, not a cast)
                    boolean primaryIsName = primary instanceof IdentifierExpression
                            || primary instanceof FieldAccessExpression
                            || primary instanceof MethodInvocationExpression;
                    if (!primaryIsName && isCastTypeAhead()) {
                        SourcePosition castPos = current().position();
                        take(); // (
                        TypeReference castType = parseTypeReference();
                        expect(TokenType.RPAREN);
                        Expression operand = parseUnary();
                        primary = new io.jocompiler.frontend.ast.expr.CastExpression(
                                castPos, castType, operand);
                        continue;
                    }
                    // call on the current primary: qualified
                    // (field access / method chain) or unqualified
                    List<Expression> arguments = parseArguments();
                    if (primary instanceof IdentifierExpression id) {
                        primary = new MethodInvocationExpression(primary.position(), null, id.name(), arguments);
                    } else {
                        // chained call: receiver is the primary itself
                        String invoked = calleeNameOf(primary);
                        if (invoked != null) {
                            primary = new MethodInvocationExpression(primary.position(),
                                    receiverOf(primary), invoked, arguments);
                        } else {
                            error(DiagnosticCode.PARSE_UNEXPECTED_TOKEN,
                                    "unexpected call target", current());
                        }
                    }
                    continue;
                }
                case INCR: {
                    take();
                    primary = new UnaryExpression(primary.position(),
                            UnaryExpression.Operator.POSTFIX_INCREMENT, primary, true);
                    continue;
                }
                case DECR: {
                    take();
                    primary = new UnaryExpression(primary.position(),
                            UnaryExpression.Operator.POSTFIX_DECREMENT, primary, true);
                    continue;
                }
                case LBRACKET: {
                    take();
                    Expression index = parseExpression();
                    expect(TokenType.RBRACKET);
                    primary = new io.jocompiler.frontend.ast.expr.ArrayAccessExpression(
                            primary.position(), primary, index);
                    continue;
                }
                case INSTANCEOF: {
                    take();
                    TypeReference type = parseTypeReference();
                    String binding = null;
                    if (peek() == TokenType.IDENTIFIER) {
                        binding = take().text();
                    }
                    primary = new io.jocompiler.frontend.ast.expr.InstanceOfExpression(
                            primary.position(), primary, type, binding);
                    continue;
                }
                default:
                    return primary;
            }
        }
    }

    private List<Expression> parseArguments() {
        expect(TokenType.LPAREN);
        List<Expression> arguments = new ArrayList<>();
        if (peek() != TokenType.RPAREN) {
            while (true) {
                arguments.add(parseExpression());
                if (peek() == TokenType.COMMA) {
                    take();
                    continue;
                }
                break;
            }
        }
        expect(TokenType.RPAREN);
        return arguments;
    }

    private Expression parsePrimary() {
        Token token = current();
        switch (peek()) {
            case SWITCH: {
                // switch expression (M6): switch (x) { case 1 -> 10; ... }
                return parseSwitchExpression();
            }
            case STRING_LITERAL:
                take();
                return new StringLiteral(token.position(), token.text());
            case TEXT_BLOCK:
                take();
                return new StringLiteral(token.position(), token.text());
            case CHAR_LITERAL: {
                take();
                String text = token.text() == null ? "\0" : token.text();
                return new CharLiteral(token.position(), text.isEmpty() ? '\0' : text.charAt(0));
            }
            case INT_LITERAL: {
                take();
                return new IntLiteral(token.position(), parseInt(token));
            }
            case LONG_LITERAL: {
                take();
                return new LongLiteral(token.position(), parseLong(token));
            }
            case FLOAT_LITERAL: {
                take();
                return new FloatLiteral(token.position(), parseFloat(token));
            }
            case DOUBLE_LITERAL: {
                take();
                return new DoubleLiteral(token.position(), parseDouble(token));
            }
            case TRUE:
                take();
                return new BooleanLiteral(token.position(), true);
            case FALSE:
                take();
                return new BooleanLiteral(token.position(), false);
            case NULL:
                take();
                return new NullLiteral(token.position());
            case THIS:
                take();
                if (peek() == TokenType.LPAREN) {
                    // this(...) constructor call
                    List<Expression> arguments = parseArguments();
                    return new MethodInvocationExpression(token.position(), null, "this", arguments);
                }
                return new io.jocompiler.frontend.ast.expr.ThisExpression(token.position());
            case SUPER: {
                take();
                if (peek() == TokenType.LPAREN) {
                    // super(...) constructor call
                    List<Expression> arguments = parseArguments();
                    return new MethodInvocationExpression(token.position(), null, "super", arguments);
                }
                if (peek() == TokenType.DOT) {
                    // super.field / super.method(): parse the member like a
                    // field access on the 'super' receiver
                    take();
                    String member = expectIdentifier("member after super.");
                    if (peek() == TokenType.LPAREN) {
                        List<Expression> arguments = parseArguments();
                        return new MethodInvocationExpression(
                                token.position(),
                                new io.jocompiler.frontend.ast.expr.SuperExpression(token.position()),
                                member, arguments);
                    }
                    return new io.jocompiler.frontend.ast.expr.FieldAccessExpression(
                            token.position(),
                            new io.jocompiler.frontend.ast.expr.SuperExpression(token.position()),
                            member);
                }
                return new io.jocompiler.frontend.ast.expr.SuperExpression(token.position());
            }
            case NEW: {
                take();
                // primitive or named element type
                String typeName = IdentifierOrKeywordAsName();
                while (peek() == TokenType.DOT) {
                    take();
                    typeName += "." + IdentifierOrKeywordAsName();
                }
                // generic instantiation: skip type arguments (erased at
                // runtime); handles nested <> and the >> closing of two levels
                if (peek() == TokenType.LT) {
                    int depth = 0;
                    while (peek() != TokenType.EOF) {
                        TokenType t = take().type();
                        if (t == TokenType.LT) {
                            depth++;
                        } else if (t == TokenType.GT) {
                            depth--;
                        } else if (t == TokenType.SHR) {
                            depth -= 2;
                        } else if (t == TokenType.USHR) {
                            depth -= 3;
                        }
                        if (depth == 0) {
                            break;
                        }
                    }
                }
                if (peek() == TokenType.LBRACKET) {
                    // new T[expr] / new T[] {init} / new T[expr][expr]...
                    // / new T[n][] (trailing empty dims: null rows)
                    List<Expression> dimensions = new ArrayList<>();
                    boolean hasInitializer = false;
                    int trailingEmpty = 0;
                    while (peek() == TokenType.LBRACKET) {
                        take();
                        if (peek() == TokenType.RBRACKET) {
                            // empty dimension: new T[] {...} or new T[n][]
                            take();
                            if (dimensions.isEmpty() && trailingEmpty == 0) {
                                hasInitializer = true; // new T[] {init}
                            } else {
                                trailingEmpty++;
                            }
                            continue;
                        }
                        if (peek() == TokenType.LBRACE) {
                            break;
                        }
                        dimensions.add(parseExpression());
                        expect(TokenType.RBRACKET);
                    }
                    TypeReference elementType = new TypeReference(token.position(), typeName, 0);
                    if (hasInitializer && peek() == TokenType.LBRACE && dimensions.isEmpty()
                            && trailingEmpty == 0) {
                        // new T[] { ... }: array initializer of the element type
                        return parseArrayInitializer();
                    }
                    // pad explicit dims with nulls for the trailing empties
                    for (int i = 0; i < trailingEmpty; i++) {
                        dimensions.add(null);
                    }
                    return new io.jocompiler.frontend.ast.expr.NewArrayExpression(
                            token.position(), elementType, dimensions);
                }
                List<Expression> arguments = parseArguments();
                return new io.jocompiler.frontend.ast.expr.NewObjectExpression(
                        token.position(), typeName, arguments);
            }
            case LPAREN: {
                take();
                Expression inner = parseExpression();
                expect(TokenType.RPAREN);
                return inner;
            }
            case IDENTIFIER:
            case VAR:
            case RECORD:
            case YIELD:
            case SEALED:
            case PERMITS:
                take();
                return new IdentifierExpression(token.position(), token.text());
            default:
                error(DiagnosticCode.PARSE_UNEXPECTED_TOKEN,
                        "unexpected token " + current().type() + " in expression", current());
                take();
                return new IdentifierExpression(token.position(), "<error>");
        }
    }

    // ==================================================================
    // Literal parsing helpers

    private int parseInt(Token token) {
        String text = stripUnderscores(token.text());
        try {
            if (text.startsWith("0x") || text.startsWith("0X")) {
                if (text.length() == 2) {
                    return 0;
                }
                return (int) Long.parseLong(text.substring(2), 16);
            }
            if (text.startsWith("0b") || text.startsWith("0B")) {
                if (text.length() == 2) {
                    return 0;
                }
                return (int) Long.parseLong(text.substring(2), 2);
            }
            if (text.length() > 1 && text.startsWith("0")) {
                return (int) Long.parseLong(text.substring(1), 8);
            }
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            error(DiagnosticCode.LEX_INVALID_NUMBER, "integer literal out of range: " + token.text(), token);
            return 0;
        }
    }

    private long parseLong(Token token) {
        String text = stripUnderscores(token.text());
        if (text.endsWith("l") || text.endsWith("L")) {
            text = text.substring(0, text.length() - 1);
        }
        try {
            if (text.startsWith("0x") || text.startsWith("0X")) {
                if (text.length() == 2) {
                    return 0;
                }
                return Long.parseLong(text.substring(2), 16);
            }
            if (text.startsWith("0b") || text.startsWith("0B")) {
                if (text.length() == 2) {
                    return 0;
                }
                return Long.parseLong(text.substring(2), 2);
            }
            if (text.length() > 1 && text.startsWith("0")) {
                return Long.parseLong(text.substring(1), 8);
            }
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            error(DiagnosticCode.LEX_INVALID_NUMBER, "long literal out of range: " + token.text(), token);
            return 0L;
        }
    }

    private float parseFloat(Token token) {
        try {
            return Float.parseFloat(stripUnderscores(token.text()));
        } catch (NumberFormatException e) {
            error(DiagnosticCode.LEX_INVALID_NUMBER, "invalid float literal: " + token.text(), token);
            return 0f;
        }
    }

    private double parseDouble(Token token) {
        try {
            return Double.parseDouble(stripUnderscores(token.text()));
        } catch (NumberFormatException e) {
            error(DiagnosticCode.LEX_INVALID_NUMBER, "invalid double literal: " + token.text(), token);
            return 0.0;
        }
    }

    private String stripUnderscores(String text) {
        return text.replace("_", "");
    }

    // ==================================================================
    // Token stream utilities

    private TokenType peek() {
        return current().type();
    }

    private TokenType peek(int ahead) {
        int index = pos + ahead;
        return index < tokens.size() ? tokens.get(index).type() : TokenType.EOF;
    }

    private Token current() {
        return pos < tokens.size() ? tokens.get(pos) : tokens.get(tokens.size() - 1);
    }

    private Token take() {
        Token t = current();
        if (pos < tokens.size() - 1) {
            pos++;
        }
        return t;
    }

    private boolean expect(TokenType expected) {
        if (peek() == expected) {
            take();
            return true;
        }
        error(DiagnosticCode.PARSE_EXPECTED,
                "expected " + expected + ", found " + current().type(), current());
        if (peek() != TokenType.EOF) {
            take();
        }
        return false;
    }

    private void skipParens() {
        expect(TokenType.LPAREN);
        int depth = 1;
        while (depth > 0 && peek() != TokenType.EOF) {
            if (peek() == TokenType.LPAREN) {
                depth++;
            } else if (peek() == TokenType.RPAREN) {
                depth--;
            }
            take();
        }
    }

    // ==================================================================
    // Error recovery

    /** Skips to the next statement boundary. */
    private void synchronizeToStatement() {
        while (peek() != TokenType.EOF) {
            if (peek() == TokenType.SEMICOLON) {
                take();
                return;
            }
            if (peek() == TokenType.RBRACE) {
                return;
            }
            take();
        }
    }

    /** Skips a balanced class body to resynchronise. */
    private void synchronizeToClassEnd() {
        int depth = 0;
        while (peek() != TokenType.EOF) {
            if (peek() == TokenType.LBRACE) {
                depth++;
            } else if (peek() == TokenType.RBRACE) {
                depth--;
                if (depth == 0) {
                    take();
                    return;
                }
            }
            take();
        }
    }

    private void error(DiagnosticCode code, String message, Token at) {
        diagnostics.report(Diagnostic.of(DiagnosticSeverity.ERROR, DiagnosticCategory.SYNTAX,
                code, message, at.position()));
    }
}
