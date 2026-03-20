package com.sql.compiler.parser.ast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 统一AST节点基类
 * 
 * 所有SQL语句经过Druid/Calcite解析后，统一转换为此内部AST表示。
 * 此AST是编译器各阶段之间的核心数据结构。
 */
public abstract class AstNode {

    /** AST节点类型枚举 */
    public enum NodeType {
        // 顶层语句
        SELECT_STATEMENT,
        INSERT_STATEMENT,
        UPDATE_STATEMENT,
        DELETE_STATEMENT,

        // SELECT子句组件
        SELECT_LIST,
        SELECT_ITEM,
        FROM_CLAUSE,
        WHERE_CLAUSE,
        GROUP_BY_CLAUSE,
        HAVING_CLAUSE,
        ORDER_BY_CLAUSE,
        LIMIT_CLAUSE,
        JOIN_CLAUSE,

        // 表达式
        COLUMN_REF,          // 列引用
        TABLE_REF,           // 表引用
        LITERAL,             // 字面量
        BINARY_EXPRESSION,   // 二元表达式
        UNARY_EXPRESSION,    // 一元表达式
        FUNCTION_CALL,       // 函数调用
        AGGREGATE_FUNCTION,  // 聚合函数 (SUM, COUNT, AVG, etc.)
        SUBQUERY,            // 子查询
        IN_EXPRESSION,       // IN表达式
        BETWEEN_EXPRESSION,  // BETWEEN表达式
        LIKE_EXPRESSION,     // LIKE表达式
        CASE_EXPRESSION,     // CASE WHEN表达式
        CAST_EXPRESSION,     // CAST类型转换
        ALIAS,               // 别名

        // 特殊节点
        STAR,                // SELECT *
        NULL_LITERAL,        // NULL
        PARAMETER,           // 参数占位符 ?
    }

    private final NodeType nodeType;
    private final List<AstNode> children;
    private DataType dataType;          // 语义分析阶段填充
    private int lineNumber;             // 源码位置信息
    private int columnNumber;

    protected AstNode(NodeType nodeType) {
        this.nodeType = nodeType;
        this.children = new ArrayList<>();
    }

    public NodeType getNodeType() {
        return nodeType;
    }

    public List<AstNode> getChildren() {
        return Collections.unmodifiableList(children);
    }

    public void addChild(AstNode child) {
        if (child != null) {
            children.add(child);
        }
    }

    public void addChildren(List<? extends AstNode> nodes) {
        if (nodes != null) {
            children.addAll(nodes);
        }
    }

    public DataType getDataType() {
        return dataType;
    }

    public void setDataType(DataType dataType) {
        this.dataType = dataType;
    }

    public int getLineNumber() {
        return lineNumber;
    }

    public void setLineNumber(int lineNumber) {
        this.lineNumber = lineNumber;
    }

    public int getColumnNumber() {
        return columnNumber;
    }

    public void setColumnNumber(int columnNumber) {
        this.columnNumber = columnNumber;
    }

    /**
     * 接受访问者模式 - 编译器各阶段通过Visitor遍历AST
     */
    public abstract <R, C> R accept(AstVisitor<R, C> visitor, C context);

    /**
     * 打印AST树形结构（调试用）
     */
    public String toTreeString() {
        StringBuilder sb = new StringBuilder();
        toTreeString(sb, "", true);
        return sb.toString();
    }

    private void toTreeString(StringBuilder sb, String prefix, boolean isLast) {
        sb.append(prefix);
        sb.append(isLast ? "└── " : "├── ");
        sb.append(this.toString());
        sb.append("\n");

        String childPrefix = prefix + (isLast ? "    " : "│   ");
        for (int i = 0; i < children.size(); i++) {
            children.get(i).toTreeString(sb, childPrefix, i == children.size() - 1);
        }
    }
}
