package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.expression.TableRef;

/**
 * DROP TABLE DDL语句
 * 
 * 支持:
 *   DROP TABLE [IF EXISTS] table_name
 * 
 * LLVM IR映射:
 *   - 生成元数据清理函数 drop_table_N()
 *   - 返回 i32 (0=成功, -1=表不存在)
 */
public class DropTableStatement extends AstNode {

    private final TableRef tableName;
    private final boolean ifExists;

    public DropTableStatement(TableRef tableName, boolean ifExists) {
        super(NodeType.SELECT_STATEMENT); // 暂时复用
        this.tableName = tableName;
        this.ifExists = ifExists;
    }

    public TableRef getTableName() { return tableName; }
    public boolean isIfExists() { return ifExists; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitDropTableStatement(this, context);
    }

    @Override
    public String toString() {
        return "DROP TABLE " + (ifExists ? "IF EXISTS " : "") + tableName.getTableName();
    }
}
