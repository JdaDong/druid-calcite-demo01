package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * 表引用节点
 * 例如: users, orders AS o, db.table_name
 */
public class TableRef extends AstNode {

    private final String schemaName;   // 可选的schema/数据库名
    private final String tableName;
    private final String alias;

    public TableRef(String tableName) {
        this(null, tableName, null);
    }

    public TableRef(String tableName, String alias) {
        this(null, tableName, alias);
    }

    public TableRef(String schemaName, String tableName, String alias) {
        super(NodeType.TABLE_REF);
        this.schemaName = schemaName;
        this.tableName = tableName;
        this.alias = alias;
    }

    public String getSchemaName() {
        return schemaName;
    }

    public String getTableName() {
        return tableName;
    }

    public String getAlias() {
        return alias;
    }

    public String getEffectiveName() {
        return alias != null ? alias : tableName;
    }

    public String getFullTableName() {
        return schemaName != null ? schemaName + "." + tableName : tableName;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitTableRef(this, context);
    }

    @Override
    public String toString() {
        String name = getFullTableName();
        return alias != null ? "TableRef(" + name + " AS " + alias + ")" : "TableRef(" + name + ")";
    }
}
