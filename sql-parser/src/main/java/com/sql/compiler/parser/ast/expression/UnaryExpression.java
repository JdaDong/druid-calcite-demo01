package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 一元表达式节点
 * 例如: NOT condition, -value, IS NULL
 */
public class UnaryExpression extends AstNode {

    public enum UnaryOperator {
        NOT("NOT"),
        NEGATE("-"),
        IS_NULL("IS NULL"),
        IS_NOT_NULL("IS NOT NULL"),
        EXISTS("EXISTS"),
        NOT_EXISTS("NOT EXISTS");

        private final String symbol;

        UnaryOperator(String symbol) {
            this.symbol = symbol;
        }

        public String getSymbol() {
            return symbol;
        }
    }

    private final UnaryOperator operator;
    private final AstNode operand;

    public UnaryExpression(UnaryOperator operator, AstNode operand) {
        super(NodeType.UNARY_EXPRESSION);
        this.operator = operator;
        this.operand = operand;
        addChild(operand);
    }

    public UnaryOperator getOperator() {
        return operator;
    }

    public AstNode getOperand() {
        return operand;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitUnaryExpression(this, context);
    }

    @Override
    public String toString() {
        return "UnaryExpr(" + operator.getSymbol() + ")";
    }
}
