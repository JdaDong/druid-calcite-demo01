package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.expression.TableRef;

/**
 * JOIN子句节点
 * 例如: users INNER JOIN orders ON users.id = orders.user_id
 */
public class JoinClause extends AstNode {

    public enum JoinType {
        INNER_JOIN,
        LEFT_JOIN,
        RIGHT_JOIN,
        FULL_OUTER_JOIN,
        CROSS_JOIN,
    }

    private final JoinType joinType;
    private final TableRef leftTable;
    private final TableRef rightTable;
    private final AstNode onCondition;

    public JoinClause(JoinType joinType, TableRef leftTable, TableRef rightTable, AstNode onCondition) {
        super(NodeType.JOIN_CLAUSE);
        this.joinType = joinType;
        this.leftTable = leftTable;
        this.rightTable = rightTable;
        this.onCondition = onCondition;
        addChild(leftTable);
        addChild(rightTable);
        if (onCondition != null) addChild(onCondition);
    }

    public JoinType getJoinType() {
        return joinType;
    }

    public TableRef getLeftTable() {
        return leftTable;
    }

    public TableRef getRightTable() {
        return rightTable;
    }

    public AstNode getOnCondition() {
        return onCondition;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitJoinClause(this, context);
    }

    @Override
    public String toString() {
        return "JoinClause(" + joinType + " " + leftTable.getTableName() +
               " ⋈ " + rightTable.getTableName() + ")";
    }
}
