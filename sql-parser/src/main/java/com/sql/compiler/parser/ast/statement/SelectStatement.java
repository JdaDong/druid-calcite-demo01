package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

/**
 * SELECT语句 AST根节点
 * 
 * 完整表示:
 * SELECT [select_list]
 * FROM [from_clause]
 * [WHERE where_clause]
 * [GROUP BY group_by_clause]
 * [HAVING having_clause]
 * [ORDER BY order_by_clause]
 * [LIMIT limit_clause]
 */
public class SelectStatement extends AstNode {

    private SelectList selectList;
    private FromClause fromClause;
    private WhereClause whereClause;
    private GroupByClause groupByClause;
    private HavingClause havingClause;
    private OrderByClause orderByClause;
    private LimitClause limitClause;
    private boolean distinct;

    public SelectStatement() {
        super(NodeType.SELECT_STATEMENT);
    }

    // ========== Builder Pattern ==========
    public SelectStatement selectList(SelectList selectList) {
        this.selectList = selectList;
        addChild(selectList);
        return this;
    }

    public SelectStatement from(FromClause fromClause) {
        this.fromClause = fromClause;
        addChild(fromClause);
        return this;
    }

    public SelectStatement where(WhereClause whereClause) {
        this.whereClause = whereClause;
        addChild(whereClause);
        return this;
    }

    public SelectStatement groupBy(GroupByClause groupByClause) {
        this.groupByClause = groupByClause;
        addChild(groupByClause);
        return this;
    }

    public SelectStatement having(HavingClause havingClause) {
        this.havingClause = havingClause;
        addChild(havingClause);
        return this;
    }

    public SelectStatement orderBy(OrderByClause orderByClause) {
        this.orderByClause = orderByClause;
        addChild(orderByClause);
        return this;
    }

    public SelectStatement limit(LimitClause limitClause) {
        this.limitClause = limitClause;
        addChild(limitClause);
        return this;
    }

    public SelectStatement distinct(boolean distinct) {
        this.distinct = distinct;
        return this;
    }

    // ========== Getters ==========
    public SelectList getSelectList() { return selectList; }
    public FromClause getFromClause() { return fromClause; }
    public WhereClause getWhereClause() { return whereClause; }
    public GroupByClause getGroupByClause() { return groupByClause; }
    public HavingClause getHavingClause() { return havingClause; }
    public OrderByClause getOrderByClause() { return orderByClause; }
    public LimitClause getLimitClause() { return limitClause; }
    public boolean isDistinct() { return distinct; }

    // ========== Null checks ==========
    public boolean hasWhere() { return whereClause != null; }
    public boolean hasGroupBy() { return groupByClause != null; }
    public boolean hasHaving() { return havingClause != null; }
    public boolean hasOrderBy() { return orderByClause != null; }
    public boolean hasLimit() { return limitClause != null; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitSelectStatement(this, context);
    }

    @Override
    public String toString() {
        return "SelectStatement" + (distinct ? "(DISTINCT)" : "");
    }
}
