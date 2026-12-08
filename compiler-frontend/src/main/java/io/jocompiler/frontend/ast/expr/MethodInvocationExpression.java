package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;

import java.util.List;

/**
 * Method invocation: {@code receiver.name(args)} (receiver null for an
 * unqualified call).
 */
public final class MethodInvocationExpression extends Expression {
    private final Expression receiver;
    private final String name;
    private final List<Expression> arguments;

    public MethodInvocationExpression(io.jocompiler.api.source.SourcePosition position,
                                      Expression receiver, String name, List<Expression> arguments) {
        super(position);
        this.receiver = receiver;
        this.name = name;
        this.arguments = List.copyOf(arguments);
    }

    public Expression receiver() {
        return receiver;
    }

    public String name() {
        return name;
    }

    public List<Expression> arguments() {
        return arguments;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitMethodInvocationExpression(this, param);
    }
}
