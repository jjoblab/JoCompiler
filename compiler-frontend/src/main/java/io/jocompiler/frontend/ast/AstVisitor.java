package io.jocompiler.frontend.ast;

import io.jocompiler.frontend.ast.expr.AssignmentExpression;
import io.jocompiler.frontend.ast.expr.BinaryExpression;
import io.jocompiler.frontend.ast.expr.BooleanLiteral;
import io.jocompiler.frontend.ast.expr.CharLiteral;
import io.jocompiler.frontend.ast.expr.DoubleLiteral;
import io.jocompiler.frontend.ast.expr.FieldAccessExpression;
import io.jocompiler.frontend.ast.expr.FloatLiteral;
import io.jocompiler.frontend.ast.expr.IdentifierExpression;
import io.jocompiler.frontend.ast.expr.IntLiteral;
import io.jocompiler.frontend.ast.expr.LongLiteral;
import io.jocompiler.frontend.ast.expr.MethodInvocationExpression;
import io.jocompiler.frontend.ast.expr.NewObjectExpression;
import io.jocompiler.frontend.ast.expr.NullLiteral;
import io.jocompiler.frontend.ast.expr.StringLiteral;
import io.jocompiler.frontend.ast.expr.UnaryExpression;
import io.jocompiler.frontend.ast.stmt.BlockStatement;
import io.jocompiler.frontend.ast.stmt.ExpressionStatement;
import io.jocompiler.frontend.ast.stmt.ForStatement;
import io.jocompiler.frontend.ast.stmt.IfStatement;
import io.jocompiler.frontend.ast.stmt.LocalVariableStatement;
import io.jocompiler.frontend.ast.stmt.ReturnStatement;
import io.jocompiler.frontend.ast.stmt.WhileStatement;

/**
 * Visitor over the M1 AST. Every node type has one method; default methods
 * return null so implementers only override what they need.
 */
public interface AstVisitor<R, P> {
    R visitCompilationUnit(CompilationUnit node, P param);

    R visitClassDeclaration(ClassDeclaration node, P param);

    R visitMethodDeclaration(MethodDeclaration node, P param);

    R visitConstructorDeclaration(ConstructorDeclaration node, P param);

    R visitFieldDeclaration(FieldDeclaration node, P param);

    R visitParameterDeclaration(ParameterDeclaration node, P param);

    R visitVariableDeclarator(VariableDeclarator node, P param);

    R visitTypeReference(TypeReference node, P param);

    // Expressions
    R visitStringLiteral(StringLiteral node, P param);

    R visitCharLiteral(CharLiteral node, P param);

    R visitIntLiteral(IntLiteral node, P param);

    R visitLongLiteral(LongLiteral node, P param);

    R visitFloatLiteral(FloatLiteral node, P param);

    R visitDoubleLiteral(DoubleLiteral node, P param);

    R visitBooleanLiteral(BooleanLiteral node, P param);

    R visitNullLiteral(NullLiteral node, P param);

    R visitIdentifierExpression(IdentifierExpression node, P param);

    R visitFieldAccessExpression(FieldAccessExpression node, P param);

    R visitMethodInvocationExpression(MethodInvocationExpression node, P param);

    R visitBinaryExpression(BinaryExpression node, P param);

    R visitUnaryExpression(UnaryExpression node, P param);

    R visitAssignmentExpression(AssignmentExpression node, P param);

    R visitNewObjectExpression(NewObjectExpression node, P param);

    R visitConditionalExpression(io.jocompiler.frontend.ast.expr.ConditionalExpression node, P param);

    R visitCompoundAssignmentExpression(io.jocompiler.frontend.ast.expr.CompoundAssignmentExpression node, P param);

    R visitInstanceOfExpression(io.jocompiler.frontend.ast.expr.InstanceOfExpression node, P param);

    R visitThisExpression(io.jocompiler.frontend.ast.expr.ThisExpression node, P param);

    // Statements
    R visitBlockStatement(BlockStatement node, P param);

    R visitExpressionStatement(ExpressionStatement node, P param);

    R visitReturnStatement(ReturnStatement node, P param);

    R visitLocalVariableStatement(LocalVariableStatement node, P param);

    R visitIfStatement(IfStatement node, P param);

    R visitWhileStatement(WhileStatement node, P param);

    R visitForStatement(ForStatement node, P param);

    R visitBreakStatement(io.jocompiler.frontend.ast.stmt.BreakStatement node, P param);

    R visitContinueStatement(io.jocompiler.frontend.ast.stmt.ContinueStatement node, P param);

    R visitSwitchStatement(io.jocompiler.frontend.ast.stmt.SwitchStatement node, P param);

    R visitThrowStatement(io.jocompiler.frontend.ast.stmt.ThrowStatement node, P param);

    R visitTryStatement(io.jocompiler.frontend.ast.stmt.TryStatement node, P param);

    R visitForEachStatement(io.jocompiler.frontend.ast.stmt.ForEachStatement node, P param);

    R visitNewArrayExpression(io.jocompiler.frontend.ast.expr.NewArrayExpression node, P param);

    R visitArrayAccessExpression(io.jocompiler.frontend.ast.expr.ArrayAccessExpression node, P param);

    /** Switch expressions (M6): default returns null like other unhandled nodes. */
    default R visitSwitchExpression(io.jocompiler.frontend.ast.expr.SwitchExpression node, P param) {
        return null;
    }

    /** Cast expressions: default returns null like other unhandled nodes. */
    default R visitCastExpression(io.jocompiler.frontend.ast.expr.CastExpression node, P param) {
        return null;
    }

    /** Labeled statements: default returns null like other unhandled nodes. */
    default R visitLabeledStatement(io.jocompiler.frontend.ast.stmt.LabeledStatement node, P param) {
        return null;
    }

    /** Super receivers: default delegates to this handling. */
    default R visitSuperExpression(io.jocompiler.frontend.ast.expr.SuperExpression node, P param) {
        return null;
    }

    /** Array initializers: default returns null like other unhandled nodes. */
    default R visitArrayInitializerExpression(io.jocompiler.frontend.ast.expr.ArrayInitializerExpression node, P param) {
        return null;
    }
}
