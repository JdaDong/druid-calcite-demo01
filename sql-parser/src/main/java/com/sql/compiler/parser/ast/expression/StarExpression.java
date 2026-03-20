package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 星号表达式节点 (SELECT *)
 */
public class StarExpression extends AstNode {

    private final String tableName; // t.* 中的表名

    public StarExpression() {
        this(null);
    }

    public StarExpression(String tableName) {
        super(NodeType.STAR);
        this.tableName = tableName;
    }

    public String getTableName() {
        return tableName;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitStarExpression(this, context);
    }

    @Override
    public String toString() {
        return tableName != null ? "Star(" + tableName + ".*)" : "Star(*)";
    }
}
