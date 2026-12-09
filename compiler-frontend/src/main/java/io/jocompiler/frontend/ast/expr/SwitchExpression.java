package io.jocompiler.frontend.ast.expr;

import io.jocompiler.api.source.SourcePosition;
import io.jocompiler.frontend.ast.Expression;

import java.util.List;

/**
 * A switch expression: {@code int r = switch (x) { case 1 -> 10; };}.
 *
 * <p>M6 subset: arrow cases with a single result expression
 * ({@code case 1 -> 10;}) plus {@code default}.</p>
 */
public final class SwitchExpression extends Expression {
    /** Selector expression. */
    public final Expression selector;
    /** Cases in declaration order. */
    public final List<Case> cases;

    /** One case: constant (or default) and its result expression. */
    public static final class Case {
        /** Case constant; null for default. */
        public final Expression constant;
        /** True for the default case. */
        public final boolean isDefault;
        /** Result expression of the arrow case. */
        public final Expression result;

        public Case(Expression constant, boolean isDefault, Expression result) {
            this.constant = constant;
            this.isDefault = isDefault;
            this.result = result;
        }
    }

    public SwitchExpression(SourcePosition position, Expression selector, List<Case> cases) {
        super(position);
        this.selector = selector;
        this.cases = List.copyOf(cases);
    }

    public <R, P> R accept(io.jocompiler.frontend.ast.AstVisitor<R, P> visitor, P param) {
        return visitor.visitSwitchExpression(this, param);
    }
}
