package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * FROM子句节点
 */
public class FromClause extends AstNode {

    private final List<AstNode> tables; // TableRef 或 JoinClause

    public FromClause(List<AstNode> tables) {
        super(NodeType.FROM_CLAUSE);
        this.tables = tables;
        addChildren(tables);
    }

    public List<AstNode> getTables() {
        return tables;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitFromClause(this, context);
    }

    @Override
    public String toString() {
        return "FromClause(tables=" + tables.size() + ")";
    }
}
