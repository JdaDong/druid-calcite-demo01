package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 别名表达式节点
 * 例如: COUNT(*) AS total, price * qty AS amount
 */
public class AliasExpression extends AstNode {

    private final AstNode expression;
    private final String alias;

    public AliasExpression(AstNode expression, String alias) {
        super(NodeType.ALIAS);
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
        return visitor.visitAliasExpression(this, context);
    }

    @Override
    public String toString() {
        return "Alias(" + expression + " AS " + alias + ")";
    }
}
