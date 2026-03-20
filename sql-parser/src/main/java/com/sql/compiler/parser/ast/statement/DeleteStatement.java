package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.expression.TableRef;

/**
 * DELETE语句 AST节点
 */
public class DeleteStatement extends AstNode {

    private final TableRef targetTable;
    private final WhereClause whereClause;

    public DeleteStatement(TableRef targetTable, WhereClause whereClause) {
        super(NodeType.DELETE_STATEMENT);
        this.targetTable = targetTable;
        this.whereClause = whereClause;
        addChild(targetTable);
        if (whereClause != null) addChild(whereClause);
    }

    public TableRef getTargetTable() { return targetTable; }
    public WhereClause getWhereClause() { return whereClause; }
    public boolean hasWhere() { return whereClause != null; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitDeleteStatement(this, context);
    }

    @Override
    public String toString() {
        return "DeleteStatement(table=" + targetTable.getTableName() + ")";
    }
}
