package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * SELECT列表节点
 * 存储SELECT后面的列/表达式列表
 */
public class SelectList extends AstNode {

    private final List<AstNode> items;

    public SelectList(List<AstNode> items) {
        super(NodeType.SELECT_LIST);
        this.items = items;
        addChildren(items);
    }

    public List<AstNode> getItems() {
        return items;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitSelectList(this, context);
    }

    @Override
    public String toString() {
        return "SelectList(items=" + items.size() + ")";
    }
}
