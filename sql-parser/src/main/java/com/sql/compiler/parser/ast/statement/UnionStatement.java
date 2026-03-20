package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * UNION/INTERSECT/EXCEPT 集合操作AST节点
 * 
 * SQL: query1 UNION [ALL] query2 [UNION [ALL] query3 ...]
 *      query1 INTERSECT query2
 *      query1 EXCEPT query2
 * 
 * LLVM IR映射:
 * - UNION: 合并两个结果集（去重或不去重）
 * - INTERSECT: 取两个结果集的交集
 * - EXCEPT: 取差集
 */
public class UnionStatement extends AstNode {

    public enum SetOperationType {
        UNION,          // 去重合并
        UNION_ALL,      // 不去重合并
        INTERSECT,      // 交集
        INTERSECT_ALL,  // 不去重交集
        EXCEPT,         // 差集
        EXCEPT_ALL      // 不去重差集
    }

    private final SetOperationType operationType;
    private final AstNode leftQuery;
    private final AstNode rightQuery;
    private final OrderByClause orderBy;   // 最终排序（可选）
    private final LimitClause limit;       // 最终限制（可选）

    public UnionStatement(SetOperationType operationType, AstNode leftQuery, AstNode rightQuery) {
        this(operationType, leftQuery, rightQuery, null, null);
    }

    public UnionStatement(SetOperationType operationType, AstNode leftQuery, AstNode rightQuery,
                          OrderByClause orderBy, LimitClause limit) {
        super(NodeType.SELECT_STATEMENT); // 集合操作仍属于查询范畴
        this.operationType = operationType;
        this.leftQuery = leftQuery;
        this.rightQuery = rightQuery;
        this.orderBy = orderBy;
        this.limit = limit;

        addChild(leftQuery);
        addChild(rightQuery);
    }

    public SetOperationType getOperationType() { return operationType; }
    public AstNode getLeftQuery() { return leftQuery; }
    public AstNode getRightQuery() { return rightQuery; }
    public OrderByClause getOrderBy() { return orderBy; }
    public LimitClause getLimit() { return limit; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitUnionStatement(this, context);
    }

    @Override
    public String toString() {
        return "(" + leftQuery + ") " + operationType.name().replace('_', ' ') + " (" + rightQuery + ")";
    }
}
