package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 列引用节点
 * 例如: t.id, name, users.email
 */
public class ColumnRef extends AstNode {

    private final String tableName;  // 可选的表名/别名前缀
    private final String columnName;

    public ColumnRef(String columnName) {
        this(null, columnName);
    }

    public ColumnRef(String tableName, String columnName) {
        super(NodeType.COLUMN_REF);
        this.tableName = tableName;
        this.columnName = columnName;
    }

    public String getTableName() {
        return tableName;
    }

    public String getColumnName() {
        return columnName;
    }

    public String getFullName() {
        return tableName != null ? tableName + "." + columnName : columnName;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitColumnRef(this, context);
    }

    @Override
    public String toString() {
        return "ColumnRef(" + getFullName() + ")";
    }
}
