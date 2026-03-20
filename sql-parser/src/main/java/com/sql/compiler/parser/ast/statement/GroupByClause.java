package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * GROUP BY子句节点
 */
public class GroupByClause extends AstNode {

    private final List<AstNode> groupByItems;

    public GroupByClause(List<AstNode> groupByItems) {
        super(NodeType.GROUP_BY_CLAUSE);
        this.groupByItems = groupByItems;
        addChildren(groupByItems);
    }

    public List<AstNode> getGroupByItems() {
        return groupByItems;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitGroupByClause(this, context);
    }

    @Override
    public String toString() {
        return "GroupByClause(items=" + groupByItems.size() + ")";
    }
}
