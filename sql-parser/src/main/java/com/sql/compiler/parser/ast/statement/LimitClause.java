package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * LIMIT子句节点
 * 例如: LIMIT 10, LIMIT 10 OFFSET 20
 */
public class LimitClause extends AstNode {

    private final long limit;
    private final long offset;

    public LimitClause(long limit) {
        this(limit, 0);
    }

    public LimitClause(long limit, long offset) {
        super(NodeType.LIMIT_CLAUSE);
        this.limit = limit;
        this.offset = offset;
    }

    public long getLimit() {
        return limit;
    }

    public long getOffset() {
        return offset;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitLimitClause(this, context);
    }

    @Override
    public String toString() {
        return offset > 0 ? "LimitClause(limit=" + limit + ", offset=" + offset + ")"
                : "LimitClause(limit=" + limit + ")";
    }
}
