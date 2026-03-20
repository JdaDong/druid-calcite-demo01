package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 聚合函数节点
 * 例如: COUNT(*), SUM(amount), AVG(price), MAX(id), MIN(score)
 */
public class AggregateFunction extends AstNode {

    public enum AggType {
        COUNT, SUM, AVG, MAX, MIN,
        COUNT_DISTINCT,
    }

    private final AggType aggType;
    private final AstNode argument;   // COUNT(*) 时 argument 为 null 或 StarExpression
    private final boolean distinct;

    public AggregateFunction(AggType aggType, AstNode argument, boolean distinct) {
        super(NodeType.AGGREGATE_FUNCTION);
        this.aggType = aggType;
        this.argument = argument;
        this.distinct = distinct;
        if (argument != null) addChild(argument);
    }

    public AggType getAggType() {
        return aggType;
    }

    public AstNode getArgument() {
        return argument;
    }

    public boolean isDistinct() {
        return distinct;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitAggregateFunction(this, context);
    }

    @Override
    public String toString() {
        String d = distinct ? "DISTINCT " : "";
        return "AggFunc(" + aggType + "(" + d + (argument != null ? argument : "*") + "))";
    }
}
