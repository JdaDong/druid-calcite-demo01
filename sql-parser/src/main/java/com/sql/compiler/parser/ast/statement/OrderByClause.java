package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * ORDER BY子句节点
 */
public class OrderByClause extends AstNode {

    public record OrderByItem(AstNode expression, boolean ascending) {}

    private final List<OrderByItem> items;

    public OrderByClause(List<OrderByItem> items) {
        super(NodeType.ORDER_BY_CLAUSE);
        this.items = items;
        for (OrderByItem item : items) {
            addChild(item.expression());
        }
    }

    public List<OrderByItem> getItems() {
        return items;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitOrderByClause(this, context);
    }

    @Override
    public String toString() {
        return "OrderByClause(items=" + items.size() + ")";
    }
}
