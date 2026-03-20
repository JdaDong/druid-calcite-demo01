package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * SELECT项目节点
 */
public class SelectItem extends AstNode {

    private final AstNode expression;
    private final String alias;

    public SelectItem(AstNode expression, String alias) {
        super(NodeType.SELECT_ITEM);
        this.expression = expression;
        this.alias = alias;
        addChild(expression);
    }

    public AstNode getExpression() {
        return expression;
    }

    public String getAlias() {
        return alias;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitSelectItem(this, context);
    }

    @Override
    public String toString() {
        return alias != null ? "SelectItem(" + expression + " AS " + alias + ")" : "SelectItem(" + expression + ")";
    }
}
