package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.expression.TableRef;

import java.util.Map;

/**
 * UPDATE语句 AST节点
 */
public class UpdateStatement extends AstNode {

    private final TableRef targetTable;
    private final Map<String, AstNode> assignments; // column -> value expression
    private final WhereClause whereClause;

    public UpdateStatement(TableRef targetTable, Map<String, AstNode> assignments, WhereClause whereClause) {
        super(NodeType.UPDATE_STATEMENT);
        this.targetTable = targetTable;
        this.assignments = assignments;
        this.whereClause = whereClause;
        addChild(targetTable);
        if (whereClause != null) addChild(whereClause);
    }

    public TableRef getTargetTable() { return targetTable; }
    public Map<String, AstNode> getAssignments() { return assignments; }
    public WhereClause getWhereClause() { return whereClause; }
    public boolean hasWhere() { return whereClause != null; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitUpdateStatement(this, context);
    }

    @Override
    public String toString() {
        return "UpdateStatement(table=" + targetTable.getTableName() +
               ", sets=" + assignments.size() + ")";
    }
}
