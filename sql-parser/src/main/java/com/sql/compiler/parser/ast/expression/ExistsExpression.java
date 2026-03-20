package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.statement.SelectStatement;

/**
 * EXISTS子查询表达式
 * 
 * EXISTS (SELECT ...) 返回布尔值，判断子查询是否返回至少一行。
 * NOT EXISTS 通过外部 UnaryExpression.NOT 包装实现。
 * 
 * LLVM IR映射策略:
 *   - 子查询生成独立函数 exists_subquery_N(i8*)
 *   - 返回 i1 类型（子查询结果行数 > 0 则为 true）
 *   - 可优化为 semi-join
 */
public class ExistsExpression extends AstNode {

    private final SelectStatement subquery;
    private final boolean negated; // NOT EXISTS

    public ExistsExpression(SelectStatement subquery, boolean negated) {
        super(NodeType.SUBQUERY); // 复用SUBQUERY节点类型
        this.subquery = subquery;
        this.negated = negated;
        addChild(subquery);
    }

    public SelectStatement getSubquery() {
        return subquery;
    }

    public boolean isNegated() {
        return negated;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitExistsExpression(this, context);
    }

    @Override
    public String toString() {
        return (negated ? "NOT EXISTS" : "EXISTS") + "(subquery)";
    }
}
