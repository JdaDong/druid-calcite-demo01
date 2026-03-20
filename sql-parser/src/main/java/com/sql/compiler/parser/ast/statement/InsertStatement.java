package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.expression.TableRef;

import java.util.List;

/**
 * INSERT语句 AST节点
 */
public class InsertStatement extends AstNode {

    private final TableRef targetTable;
    private final List<String> columns;
    private final List<List<AstNode>> valuesList; // 多行INSERT
    private final SelectStatement selectSource;    // INSERT ... SELECT

    public InsertStatement(TableRef targetTable, List<String> columns,
                           List<List<AstNode>> valuesList, SelectStatement selectSource) {
        super(NodeType.INSERT_STATEMENT);
        this.targetTable = targetTable;
        this.columns = columns;
        this.valuesList = valuesList;
        this.selectSource = selectSource;
        addChild(targetTable);
        if (selectSource != null) addChild(selectSource);
    }

    public TableRef getTargetTable() { return targetTable; }
    public List<String> getColumns() { return columns; }
    public List<List<AstNode>> getValuesList() { return valuesList; }
    public SelectStatement getSelectSource() { return selectSource; }
    public boolean isInsertSelect() { return selectSource != null; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitInsertStatement(this, context);
    }

    @Override
    public String toString() {
        return "InsertStatement(table=" + targetTable.getTableName() + ")";
    }
}
