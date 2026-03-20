package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.statement.SelectStatement;

/**
 * 子查询节点
 * 例如: WHERE id IN (SELECT user_id FROM orders)
 */
public class Subquery extends AstNode {

    private final SelectStatement selectStatement;

    public Subquery(SelectStatement selectStatement) {
        super(NodeType.SUBQUERY);
        this.selectStatement = selectStatement;
        addChild(selectStatement);
    }

    public SelectStatement getSelectStatement() {
        return selectStatement;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitSubquery(this, context);
    }

    @Override
    public String toString() {
        return "Subquery(...)";
    }
}
