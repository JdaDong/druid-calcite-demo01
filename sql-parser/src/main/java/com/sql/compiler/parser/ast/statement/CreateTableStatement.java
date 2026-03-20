package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.DataType;
import com.sql.compiler.parser.ast.expression.TableRef;

import java.util.List;
import java.util.Map;

/**
 * CREATE TABLE DDL语句
 * 
 * 支持:
 *   CREATE TABLE [IF NOT EXISTS] table_name (
 *     column_name data_type [constraints],
 *     ...
 *     [PRIMARY KEY (col1, col2)],
 *     [INDEX idx_name (col1)]
 *   ) [ENGINE=InnoDB] [DEFAULT CHARSET=utf8mb4]
 * 
 * LLVM IR映射:
 *   - DDL语句生成元数据注册函数 create_table_N()
 *   - 返回 i32 (0=成功, -1=表已存在)
 */
public class CreateTableStatement extends AstNode {

    /**
     * 列定义
     */
    public record ColumnDefinition(
            String name,
            DataType dataType,
            boolean notNull,
            boolean autoIncrement,
            boolean primaryKey,
            boolean unique,
            String defaultValue,       // 默认值（字符串表示）
            String comment             // 列注释
    ) {}

    /**
     * 索引定义
     */
    public record IndexDefinition(
            String indexName,
            List<String> columns,
            boolean unique
    ) {}

    private final TableRef tableName;
    private final List<ColumnDefinition> columns;
    private final List<String> primaryKeys;
    private final List<IndexDefinition> indexes;
    private final boolean ifNotExists;
    private final Map<String, String> tableOptions; // ENGINE, CHARSET等

    public CreateTableStatement(TableRef tableName, List<ColumnDefinition> columns,
                                 List<String> primaryKeys, List<IndexDefinition> indexes,
                                 boolean ifNotExists, Map<String, String> tableOptions) {
        super(NodeType.SELECT_STATEMENT); // 暂时复用
        this.tableName = tableName;
        this.columns = columns;
        this.primaryKeys = primaryKeys;
        this.indexes = indexes;
        this.ifNotExists = ifNotExists;
        this.tableOptions = tableOptions;
    }

    public TableRef getTableName() { return tableName; }
    public List<ColumnDefinition> getColumns() { return columns; }
    public List<String> getPrimaryKeys() { return primaryKeys; }
    public List<IndexDefinition> getIndexes() { return indexes; }
    public boolean isIfNotExists() { return ifNotExists; }
    public Map<String, String> getTableOptions() { return tableOptions; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitCreateTableStatement(this, context);
    }

    @Override
    public String toString() {
        return "CREATE TABLE " + (ifNotExists ? "IF NOT EXISTS " : "") + tableName.getTableName() +
               " (" + columns.size() + " columns)";
    }
}
