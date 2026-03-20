package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.DataType;
import com.sql.compiler.parser.ast.expression.TableRef;

import java.util.List;

/**
 * ALTER TABLE DDL语句
 * 
 * 支持:
 *   ALTER TABLE table_name
 *     ADD COLUMN col_name data_type [constraints]
 *     DROP COLUMN col_name
 *     MODIFY COLUMN col_name data_type
 *     RENAME COLUMN old_name TO new_name
 *     ADD INDEX idx_name (col1, col2)
 *     DROP INDEX idx_name
 * 
 * LLVM IR映射:
 *   - 生成schema变更函数 alter_table_N()
 *   - 返回 i32 (变更的操作数量)
 */
public class AlterTableStatement extends AstNode {

    /**
     * ALTER操作类型
     */
    public enum AlterAction {
        ADD_COLUMN,
        DROP_COLUMN,
        MODIFY_COLUMN,
        RENAME_COLUMN,
        ADD_INDEX,
        DROP_INDEX,
        RENAME_TABLE
    }

    /**
     * 单个ALTER操作
     */
    public record AlterOperation(
            AlterAction action,
            String columnName,         // 操作的列名
            DataType newDataType,      // ADD/MODIFY时的新类型
            String newName,            // RENAME时的新名称
            boolean notNull,           // 约束
            String defaultValue,       // 默认值
            List<String> indexColumns  // ADD INDEX时的列列表
    ) {
        /** 简化构造：ADD COLUMN */
        public static AlterOperation addColumn(String name, DataType type, boolean notNull, String defaultValue) {
            return new AlterOperation(AlterAction.ADD_COLUMN, name, type, null, notNull, defaultValue, null);
        }

        /** 简化构造：DROP COLUMN */
        public static AlterOperation dropColumn(String name) {
            return new AlterOperation(AlterAction.DROP_COLUMN, name, null, null, false, null, null);
        }

        /** 简化构造：MODIFY COLUMN */
        public static AlterOperation modifyColumn(String name, DataType type) {
            return new AlterOperation(AlterAction.MODIFY_COLUMN, name, type, null, false, null, null);
        }

        /** 简化构造：RENAME COLUMN */
        public static AlterOperation renameColumn(String oldName, String newName) {
            return new AlterOperation(AlterAction.RENAME_COLUMN, oldName, null, newName, false, null, null);
        }
    }

    private final TableRef tableName;
    private final List<AlterOperation> operations;

    public AlterTableStatement(TableRef tableName, List<AlterOperation> operations) {
        super(NodeType.SELECT_STATEMENT); // 暂时复用
        this.tableName = tableName;
        this.operations = operations;
    }

    public TableRef getTableName() { return tableName; }
    public List<AlterOperation> getOperations() { return operations; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitAlterTableStatement(this, context);
    }

    @Override
    public String toString() {
        return "ALTER TABLE " + tableName.getTableName() + " (" + operations.size() + " operations)";
    }
}
