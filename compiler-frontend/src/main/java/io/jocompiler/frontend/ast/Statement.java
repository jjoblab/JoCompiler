package io.jocompiler.frontend.ast;

/**
 * Marker superclass of statement nodes.
 */
public abstract class Statement extends AstNode {
    protected Statement(io.jocompiler.api.source.SourcePosition position) {
        super(position);
    }
}
