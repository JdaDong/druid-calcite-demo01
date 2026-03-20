package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * HAVING子句节点
 */
public class HavingClause extends AstNode {

    private final AstNode condition;

    public HavingClause(AstNode condition) {
        super(NodeType.HAVING_CLAUSE);
        this.condition = condition;
        addChild(condition);
    }

    public AstNode getCondition() {
        return condition;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitHavingClause(this, context);
    }

    @Override
    public String toString() {
        return "HavingClause(" + condition + ")";
    }
}
