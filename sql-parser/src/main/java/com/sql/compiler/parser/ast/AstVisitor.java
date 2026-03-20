package com.sql.compiler.parser.ast;

import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;

/**
 * AST访问者接口（Visitor Pattern）
 * 
 * 编译器各阶段通过实现此接口来遍历和处理AST：
 * - 语义分析器：进行类型检查和符号解析
 * - 查询优化器：进行AST变换和优化
 * - LLVM IR生成器：将AST转换为LLVM IR
 *
 * @param <R> 返回类型
 * @param <C> 上下文类型
 */
public interface AstVisitor<R, C> {

    // ========== 语句级别 ==========
    R visitSelectStatement(SelectStatement node, C context);
    R visitInsertStatement(InsertStatement node, C context);
    R visitUpdateStatement(UpdateStatement node, C context);
    R visitDeleteStatement(DeleteStatement node, C context);
    R visitUnionStatement(UnionStatement node, C context);

    // ========== DDL语句 ==========
    R visitCreateTableStatement(CreateTableStatement node, C context);
    R visitDropTableStatement(DropTableStatement node, C context);
    R visitAlterTableStatement(AlterTableStatement node, C context);

    // ========== CTE (WITH子句) ==========
    R visitWithClause(WithClause node, C context);

    // ========== SELECT子句 ==========
    R visitSelectList(SelectList node, C context);
    R visitSelectItem(SelectItem node, C context);
    R visitFromClause(FromClause node, C context);
    R visitWhereClause(WhereClause node, C context);
    R visitGroupByClause(GroupByClause node, C context);
    R visitHavingClause(HavingClause node, C context);
    R visitOrderByClause(OrderByClause node, C context);
    R visitLimitClause(LimitClause node, C context);
    R visitJoinClause(JoinClause node, C context);

    // ========== 表达式 ==========
    R visitColumnRef(ColumnRef node, C context);
    R visitTableRef(TableRef node, C context);
    R visitLiteral(Literal node, C context);
    R visitBinaryExpression(BinaryExpression node, C context);
    R visitUnaryExpression(UnaryExpression node, C context);
    R visitFunctionCall(FunctionCall node, C context);
    R visitAggregateFunction(AggregateFunction node, C context);
    R visitSubquery(Subquery node, C context);
    R visitStarExpression(StarExpression node, C context);
    R visitAliasExpression(AliasExpression node, C context);
    R visitCaseExpression(CaseExpression node, C context);
    R visitCastExpression(CastExpression node, C context);
    R visitWindowFunction(WindowFunction node, C context);
    R visitExistsExpression(ExistsExpression node, C context);
}
