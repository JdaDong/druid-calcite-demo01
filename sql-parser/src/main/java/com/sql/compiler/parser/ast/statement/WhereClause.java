package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * WHERE子句节点
 */
public class WhereClause extends AstNode {

    private final AstNode condition;

    public WhereClause(AstNode condition) {
        super(NodeType.WHERE_CLAUSE);
        this.condition = condition;
        addChild(condition);
    }

    public AstNode getCondition() {
        return condition;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitWhereClause(this, context);
    }

    @Override
    public String toString() {
        return "WhereClause(" + condition + ")";
    }
}
