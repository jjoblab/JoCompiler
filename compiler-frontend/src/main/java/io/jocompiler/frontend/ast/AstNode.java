package io.jocompiler.frontend.ast;

import io.jocompiler.api.source.SourcePosition;

/**
 * Base class of every AST node.
 *
 * <p>Nodes keep their source position for diagnostics and debug info.
 * Mutation is controlled: the parser builds trees bottom-up and later
 * phases attach attribution data through {@link #setProperty}; the tree
 * shape itself is fixed after parsing.</p>
 */
public abstract class AstNode {
    private SourcePosition position;

    protected AstNode(SourcePosition position) {
        this.position = position;
    }

    public SourcePosition position() {
        return position;
    }

    /** Accepts a visitor; dispatch is double via each subclass. */
    public abstract <R, P> R accept(AstVisitor<R, P> visitor, P param);
}
