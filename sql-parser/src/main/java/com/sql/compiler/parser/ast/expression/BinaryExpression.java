package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 二元表达式节点
 * 例如: a + b, x > 10, name = 'John', a AND b
 */
public class BinaryExpression extends AstNode {

    public enum Operator {
        // 算术运算
        ADD("+"), SUBTRACT("-"), MULTIPLY("*"), DIVIDE("/"), MODULO("%"),

        // 比较运算
        EQUAL("="), NOT_EQUAL("!="), LESS_THAN("<"), LESS_THAN_OR_EQUAL("<="),
        GREATER_THAN(">"), GREATER_THAN_OR_EQUAL(">="),

        // 逻辑运算
        AND("AND"), OR("OR"),

        // 字符串运算
        LIKE("LIKE"), NOT_LIKE("NOT LIKE"),

        // 集合运算
        IN("IN"), NOT_IN("NOT IN"),

        // 范围运算
        BETWEEN("BETWEEN"),

        // NULL检查
        IS_NULL("IS NULL"), IS_NOT_NULL("IS NOT NULL");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        public String getSymbol() {
            return symbol;
        }

        public boolean isArithmetic() {
            return this == ADD || this == SUBTRACT || this == MULTIPLY ||
                   this == DIVIDE || this == MODULO;
        }

        public boolean isComparison() {
            return this == EQUAL || this == NOT_EQUAL || this == LESS_THAN ||
                   this == LESS_THAN_OR_EQUAL || this == GREATER_THAN ||
                   this == GREATER_THAN_OR_EQUAL;
        }

        public boolean isLogical() {
            return this == AND || this == OR;
        }
    }

    private final Operator operator;
    private final AstNode left;
    private final AstNode right;

    public BinaryExpression(Operator operator, AstNode left, AstNode right) {
        super(NodeType.BINARY_EXPRESSION);
        this.operator = operator;
        this.left = left;
        this.right = right;
        addChild(left);
        addChild(right);
    }

    public Operator getOperator() {
        return operator;
    }

    public AstNode getLeft() {
        return left;
    }

    public AstNode getRight() {
        return right;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitBinaryExpression(this, context);
    }

    @Override
    public String toString() {
        return "BinaryExpr(" + operator.getSymbol() + ")";
    }
}
