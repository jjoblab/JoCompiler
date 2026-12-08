package io.jocompiler.frontend.ast.expr;

import io.jocompiler.frontend.ast.AstVisitor;
import io.jocompiler.frontend.ast.Expression;
import io.jocompiler.frontend.ast.TypeReference;

/** instanceof test with pattern binding (M2: type test; patterns arrive in M6). */
public final class InstanceOfExpression extends Expression {
    private final Expression operand;
    private final TypeReference type;
    private final String bindingName;

    public InstanceOfExpression(io.jocompiler.api.source.SourcePosition position,
                                Expression operand, TypeReference type, String bindingName) {
        super(position);
        this.operand = operand;
        this.type = type;
        this.bindingName = bindingName;
    }

    public Expression operand() {
        return operand;
    }

    public TypeReference type() {
        return type;
    }

    /** Pattern variable name, or null for a plain type test. */
    public String bindingName() {
        return bindingName;
    }

    public <R, P> R accept(AstVisitor<R, P> visitor, P param) {
        return visitor.visitInstanceOfExpression(this, param);
    }
}
