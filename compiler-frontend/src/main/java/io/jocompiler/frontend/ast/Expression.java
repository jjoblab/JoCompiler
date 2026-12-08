package io.jocompiler.frontend.ast;

/**
 * Marker superclass of expression nodes.
 */
public abstract class Expression extends AstNode {
    protected Expression(io.jocompiler.api.source.SourcePosition position) {
        super(position);
    }
}
