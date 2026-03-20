package com.sql.compiler.semantic;

import com.sql.compiler.parser.ast.*;
import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 阶段2: 语义分析器
 * 
 * 对解析后的AST进行语义检查:
 * 1. 名称解析（表名、列名是否存在）
 * 2. 类型推断与检查（表达式类型兼容性）
 * 3. 聚合函数验证（GROUP BY一致性）
 * 4. 作用域检查（子查询的列引用范围）
 * 
 * 编译管线: [AST] → SemanticAnalyzer → [带类型注解的AST + 符号表]
 */
public class SemanticAnalyzer implements AstVisitor<DataType, SemanticAnalyzer.AnalyzerContext> {

    private static final Logger log = LoggerFactory.getLogger(SemanticAnalyzer.class);

    private final SymbolTable symbolTable;
    private final SemanticErrors errors;

    /**
     * 分析上下文
     */
    public static class AnalyzerContext {
        boolean inAggregateContext = false;   // 是否在聚合上下文中
        boolean inWhereClause = false;        // 是否在WHERE子句中
        boolean inHavingClause = false;       // 是否在HAVING子句中
    }

    public SemanticAnalyzer(SymbolTable symbolTable) {
        this.symbolTable = symbolTable;
        this.errors = new SemanticErrors();
    }

    /**
     * 执行语义分析
     */
    public SemanticErrors analyze(AstNode ast) {
        log.info("========== 阶段2: 语义分析 ==========");

        AnalyzerContext context = new AnalyzerContext();
        ast.accept(this, context);

        if (errors.hasErrors()) {
            log.error("语义分析发现 {} 个错误:", errors.errorCount());
            for (SemanticErrors.SemanticError error : errors.getErrors()) {
                log.error("  {}", error);
            }
        } else {
            log.info("语义分析通过 ✓");
        }

        if (!errors.getWarnings().isEmpty()) {
            for (SemanticErrors.SemanticError warning : errors.getWarnings()) {
                log.warn("  {}", warning);
            }
        }

        return errors;
    }

    public SymbolTable getSymbolTable() {
        return symbolTable;
    }

    // ==================== 语句分析 ====================

    @Override
    public DataType visitSelectStatement(SelectStatement node, AnalyzerContext ctx) {
        log.info("分析 SELECT 语句...");

        // 先分析FROM（建立作用域中的表信息）
        if (node.getFromClause() != null) {
            node.getFromClause().accept(this, ctx);
        }

        // 分析SELECT列表
        if (node.getSelectList() != null) {
            node.getSelectList().accept(this, ctx);
        }

        // 分析WHERE
        if (node.hasWhere()) {
            ctx.inWhereClause = true;
            DataType whereType = node.getWhereClause().accept(this, ctx);
            ctx.inWhereClause = false;

            // WHERE条件必须是布尔类型
            if (whereType != null && whereType.getKind() != DataType.TypeKind.BOOLEAN &&
                whereType.getKind() != DataType.TypeKind.UNKNOWN) {
                errors.addWarning("WHERE条件应返回布尔值, 实际类型: " + whereType);
            }
        }

        // 分析GROUP BY
        if (node.hasGroupBy()) {
            node.getGroupByClause().accept(this, ctx);
            
            // ===== GROUP BY一致性检查 =====
            // SELECT中非聚合列必须出现在GROUP BY中
            checkGroupByConsistency(node);
        }

        // 分析HAVING
        if (node.hasHaving()) {
            ctx.inHavingClause = true;
            node.getHavingClause().accept(this, ctx);
            ctx.inHavingClause = false;
        }

        // 分析ORDER BY
        if (node.hasOrderBy()) {
            node.getOrderByClause().accept(this, ctx);
        }

        return DataType.unknown();
    }

    /**
     * GROUP BY一致性检查: SELECT中的非聚合列必须出现在GROUP BY中
     */
    private void checkGroupByConsistency(SelectStatement node) {
        if (node.getSelectList() == null || !node.hasGroupBy()) return;

        // 收集GROUP BY中的列名
        Set<String> groupByColumns = new HashSet<>();
        for (AstNode item : node.getGroupByClause().getGroupByItems()) {
            collectColumnNames(item, groupByColumns);
        }

        // 检查SELECT列表中的非聚合列是否在GROUP BY中
        for (AstNode item : node.getSelectList().getItems()) {
            AstNode expr = item;
            if (expr instanceof AliasExpression alias) {
                expr = alias.getExpression();
            }
            
            // 跳过聚合函数和窗口函数
            if (containsAggregate(expr) || expr instanceof WindowFunction) {
                continue;
            }

            // 收集该SELECT项中的列引用
            Set<String> selectColumns = new HashSet<>();
            collectColumnNames(expr, selectColumns);

            for (String col : selectColumns) {
                if (!groupByColumns.contains(col)) {
                    errors.addError("SELECT中的列 '" + col + "' 未出现在GROUP BY子句中, 也不是聚合函数参数");
                }
            }
        }
    }

    private void collectColumnNames(AstNode node, Set<String> columns) {
        if (node instanceof ColumnRef colRef) {
            columns.add(colRef.getColumnName().toLowerCase());
        }
        for (AstNode child : node.getChildren()) {
            collectColumnNames(child, columns);
        }
    }

    private boolean containsAggregate(AstNode node) {
        if (node instanceof AggregateFunction) return true;
        for (AstNode child : node.getChildren()) {
            if (containsAggregate(child)) return true;
        }
        return false;
    }

    @Override
    public DataType visitInsertStatement(InsertStatement node, AnalyzerContext ctx) {
        log.info("分析 INSERT 语句...");
        String tableName = node.getTargetTable().getTableName();

        if (!symbolTable.hasCatalogTable(tableName)) {
            errors.addError("表不存在: " + tableName);
            return DataType.unknown();
        }

        symbolTable.loadTableIntoScope(tableName);

        // 检查列名是否存在
        SymbolTable.TableInfo tableInfo = symbolTable.getTableFromCatalog(tableName);
        for (String col : node.getColumns()) {
            if (!tableInfo.hasColumn(col)) {
                errors.addError("列不存在: " + tableName + "." + col);
            }
        }

        return DataType.unknown();
    }

    @Override
    public DataType visitUpdateStatement(UpdateStatement node, AnalyzerContext ctx) {
        log.info("分析 UPDATE 语句...");
        String tableName = node.getTargetTable().getTableName();

        if (!symbolTable.hasCatalogTable(tableName)) {
            errors.addError("表不存在: " + tableName);
            return DataType.unknown();
        }

        symbolTable.loadTableIntoScope(tableName);

        // 检查SET中的列是否存在
        SymbolTable.TableInfo tableInfo = symbolTable.getTableFromCatalog(tableName);
        for (String col : node.getAssignments().keySet()) {
            if (!tableInfo.hasColumn(col)) {
                errors.addError("列不存在: " + tableName + "." + col);
            }
        }

        if (node.hasWhere()) {
            node.getWhereClause().accept(this, ctx);
        }

        return DataType.unknown();
    }

    @Override
    public DataType visitDeleteStatement(DeleteStatement node, AnalyzerContext ctx) {
        log.info("分析 DELETE 语句...");
        String tableName = node.getTargetTable().getTableName();

        if (!symbolTable.hasCatalogTable(tableName)) {
            errors.addError("表不存在: " + tableName);
        } else {
            symbolTable.loadTableIntoScope(tableName);
        }

        if (node.hasWhere()) {
            node.getWhereClause().accept(this, ctx);
        } else {
            errors.addWarning("DELETE语句没有WHERE条件, 将删除所有记录");
        }

        return DataType.unknown();
    }

    // ==================== 子句分析 ====================

    @Override
    public DataType visitSelectList(SelectList node, AnalyzerContext ctx) {
        for (AstNode item : node.getItems()) {
            item.accept(this, ctx);
        }
        return DataType.unknown();
    }

    @Override
    public DataType visitSelectItem(SelectItem node, AnalyzerContext ctx) {
        return node.getExpression().accept(this, ctx);
    }

    @Override
    public DataType visitFromClause(FromClause node, AnalyzerContext ctx) {
        for (AstNode table : node.getTables()) {
            table.accept(this, ctx);
        }
        return DataType.unknown();
    }

    @Override
    public DataType visitWhereClause(WhereClause node, AnalyzerContext ctx) {
        return node.getCondition().accept(this, ctx);
    }

    @Override
    public DataType visitGroupByClause(GroupByClause node, AnalyzerContext ctx) {
        for (AstNode item : node.getGroupByItems()) {
            item.accept(this, ctx);
        }
        return DataType.unknown();
    }

    @Override
    public DataType visitHavingClause(HavingClause node, AnalyzerContext ctx) {
        return node.getCondition().accept(this, ctx);
    }

    @Override
    public DataType visitOrderByClause(OrderByClause node, AnalyzerContext ctx) {
        for (OrderByClause.OrderByItem item : node.getItems()) {
            item.expression().accept(this, ctx);
        }
        return DataType.unknown();
    }

    @Override
    public DataType visitLimitClause(LimitClause node, AnalyzerContext ctx) {
        if (node.getLimit() < 0) {
            errors.addError("LIMIT值不能为负数: " + node.getLimit());
        }
        if (node.getOffset() < 0) {
            errors.addError("OFFSET值不能为负数: " + node.getOffset());
        }
        return DataType.int64();
    }

    @Override
    public DataType visitJoinClause(JoinClause node, AnalyzerContext ctx) {
        node.getLeftTable().accept(this, ctx);
        node.getRightTable().accept(this, ctx);
        if (node.getOnCondition() != null) {
            DataType condType = node.getOnCondition().accept(this, ctx);
            if (condType != null && condType.getKind() != DataType.TypeKind.BOOLEAN &&
                condType.getKind() != DataType.TypeKind.UNKNOWN) {
                errors.addWarning("JOIN条件应返回布尔值, 实际类型: " + condType);
            }
        }
        return DataType.unknown();
    }

    // ==================== 表达式分析 ====================

    @Override
    public DataType visitColumnRef(ColumnRef node, AnalyzerContext ctx) {
        SymbolTable.ColumnInfo colInfo;

        if (node.getTableName() != null) {
            colInfo = symbolTable.getCurrentScope().resolveColumn(node.getTableName(), node.getColumnName());
        } else {
            colInfo = symbolTable.getCurrentScope().resolveColumn(node.getColumnName());
        }

        if (colInfo != null) {
            DataType type = colInfo.dataType();
            node.setDataType(type);
            return type;
        } else {
            // 不报错：可能是表达式别名或尚未解析
            node.setDataType(DataType.unknown());
            return DataType.unknown();
        }
    }

    @Override
    public DataType visitTableRef(TableRef node, AnalyzerContext ctx) {
        String tableName = node.getTableName();

        if (symbolTable.hasCatalogTable(tableName)) {
            symbolTable.loadTableIntoScope(tableName);
            if (node.getAlias() != null) {
                symbolTable.getCurrentScope().addAlias(node.getAlias(), tableName);
            }
            log.info("  表 '{}' 已加载到作用域{}", tableName,
                    node.getAlias() != null ? " (别名: " + node.getAlias() + ")" : "");
        } else {
            errors.addError("表不存在: " + tableName);
        }

        return DataType.unknown();
    }

    @Override
    public DataType visitLiteral(Literal node, AnalyzerContext ctx) {
        // 字面量已在创建时设置类型
        return node.getDataType();
    }

    @Override
    public DataType visitBinaryExpression(BinaryExpression node, AnalyzerContext ctx) {
        DataType leftType = node.getLeft().accept(this, ctx);
        DataType rightType = node.getRight().accept(this, ctx);

        BinaryExpression.Operator op = node.getOperator();

        // 类型推断
        DataType resultType;
        if (op.isComparison() || op.isLogical()) {
            resultType = DataType.bool();
        } else if (op.isArithmetic()) {
            resultType = inferArithmeticType(leftType, rightType);
            // 检查算术运算是否应用于数值类型
            if (leftType != null && !leftType.isNumeric() && leftType.getKind() != DataType.TypeKind.UNKNOWN) {
                errors.addWarning("算术运算左操作数非数值类型: " + leftType);
            }
        } else {
            resultType = DataType.bool();
        }

        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitUnaryExpression(UnaryExpression node, AnalyzerContext ctx) {
        DataType operandType = node.getOperand().accept(this, ctx);

        DataType resultType = switch (node.getOperator()) {
            case NOT -> DataType.bool();
            case NEGATE -> operandType;
            case IS_NULL, IS_NOT_NULL -> DataType.bool();
            case EXISTS, NOT_EXISTS -> DataType.bool();
        };

        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitFunctionCall(FunctionCall node, AnalyzerContext ctx) {
        // 分析参数
        for (AstNode arg : node.getArguments()) {
            arg.accept(this, ctx);
        }

        // 根据函数名推断返回类型
        DataType resultType = inferFunctionReturnType(node.getFunctionName(), node.getArguments());
        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitAggregateFunction(AggregateFunction node, AnalyzerContext ctx) {
        if (ctx.inWhereClause) {
            errors.addError("聚合函数不能出现在WHERE子句中: " + node.getAggType());
        }

        if (node.getArgument() != null) {
            node.getArgument().accept(this, ctx);
        }

        DataType resultType = switch (node.getAggType()) {
            case COUNT, COUNT_DISTINCT -> DataType.int64();
            case SUM, AVG -> DataType.float64();
            case MAX, MIN -> node.getArgument() != null ?
                    node.getArgument().getDataType() : DataType.unknown();
        };

        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitSubquery(Subquery node, AnalyzerContext ctx) {
        symbolTable.enterScope();
        node.getSelectStatement().accept(this, ctx);
        symbolTable.exitScope();
        return DataType.unknown();
    }

    @Override
    public DataType visitStarExpression(StarExpression node, AnalyzerContext ctx) {
        return DataType.unknown();
    }

    @Override
    public DataType visitAliasExpression(AliasExpression node, AnalyzerContext ctx) {
        DataType type = node.getExpression().accept(this, ctx);
        node.setDataType(type);
        return type;
    }

    @Override
    public DataType visitCaseExpression(CaseExpression node, AnalyzerContext ctx) {
        log.info("  分析CASE表达式...");

        // 分析CASE操作数（Simple CASE）
        DataType caseOperandType = null;
        if (node.isSimpleCase()) {
            caseOperandType = node.getCaseOperand().accept(this, ctx);
        }

        // 分析WHEN/THEN分支
        DataType resultType = null;
        for (CaseExpression.WhenClause wc : node.getWhenClauses()) {
            DataType condType = wc.condition().accept(this, ctx);
            DataType thenType = wc.result().accept(this, ctx);

            // Simple CASE: condition类型应与caseOperand兼容
            if (node.isSimpleCase() && caseOperandType != null && condType != null) {
                if (!typesCompatible(caseOperandType, condType)) {
                    errors.addWarning("CASE WHEN条件类型不兼容: " + caseOperandType + " vs " + condType);
                }
            }

            // Searched CASE: condition应为BOOLEAN
            if (!node.isSimpleCase() && condType != null &&
                condType.getKind() != DataType.TypeKind.BOOLEAN &&
                condType.getKind() != DataType.TypeKind.UNKNOWN) {
                errors.addWarning("CASE WHEN条件应为布尔类型, 实际: " + condType);
            }

            // 推断结果类型（取所有THEN分支的最宽类型）
            if (resultType == null) {
                resultType = thenType;
            } else if (thenType != null) {
                resultType = promoteTypes(resultType, thenType);
            }
        }

        // 分析ELSE
        if (node.getElseResult() != null) {
            DataType elseType = node.getElseResult().accept(this, ctx);
            if (resultType != null && elseType != null) {
                resultType = promoteTypes(resultType, elseType);
            }
        }

        if (resultType == null) resultType = DataType.unknown();
        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitCastExpression(CastExpression node, AnalyzerContext ctx) {
        log.info("  分析CAST表达式...");

        // 分析源表达式
        DataType sourceType = node.getExpression().accept(this, ctx);
        DataType targetType = node.getTargetType();

        // 检查是否可以转换
        if (sourceType != null && sourceType.getKind() != DataType.TypeKind.UNKNOWN) {
            if (!canCast(sourceType, targetType)) {
                errors.addWarning("不安全的类型转换: " + sourceType + " → " + targetType);
            }
        }

        node.setDataType(targetType);
        return targetType;
    }

    @Override
    public DataType visitWindowFunction(WindowFunction node, AnalyzerContext ctx) {
        log.info("  分析窗口函数: {}", node.getFuncType());

        // 分析参数
        for (AstNode arg : node.getArguments()) {
            arg.accept(this, ctx);
        }

        // 分析PARTITION BY
        for (AstNode part : node.getPartitionBy()) {
            part.accept(this, ctx);
        }

        // 分析ORDER BY
        for (OrderByClause.OrderByItem item : node.getOrderBy()) {
            item.expression().accept(this, ctx);
        }

        // 推断返回类型
        DataType resultType = switch (node.getFuncType()) {
            case ROW_NUMBER, RANK, DENSE_RANK, NTILE -> DataType.int64();
            case WINDOW_COUNT -> DataType.int64();
            case WINDOW_SUM, WINDOW_AVG -> DataType.float64();
            case WINDOW_MAX, WINDOW_MIN, FIRST_VALUE, LAST_VALUE ->
                    !node.getArguments().isEmpty() && node.getArguments().get(0).getDataType() != null ?
                            node.getArguments().get(0).getDataType() : DataType.unknown();
            case LAG, LEAD ->
                    !node.getArguments().isEmpty() && node.getArguments().get(0).getDataType() != null ?
                            node.getArguments().get(0).getDataType() : DataType.unknown();
        };

        node.setDataType(resultType);
        return resultType;
    }

    @Override
    public DataType visitUnionStatement(UnionStatement node, AnalyzerContext ctx) {
        log.info("  分析UNION语句: {}", node.getOperationType());

        // 分析左右两个查询
        node.getLeftQuery().accept(this, ctx);
        node.getRightQuery().accept(this, ctx);

        // UNION要求两个查询的列数和类型兼容
        // 更完整的检查需要比较两个SELECT的列数和列类型

        return DataType.unknown();
    }

    // ==================== DDL语句分析 ====================

    @Override
    public DataType visitCreateTableStatement(CreateTableStatement node, AnalyzerContext ctx) {
        log.info("分析 CREATE TABLE 语句: {}", node.getTableName().getTableName());
        String tableName = node.getTableName().getTableName();

        // 检查表是否已存在
        if (symbolTable.hasCatalogTable(tableName) && !node.isIfNotExists()) {
            errors.addError("表已存在: " + tableName);
        }

        // 检查列定义
        Set<String> columnNames = new HashSet<>();
        for (CreateTableStatement.ColumnDefinition col : node.getColumns()) {
            if (columnNames.contains(col.name().toLowerCase())) {
                errors.addError("重复的列名: " + col.name());
            }
            columnNames.add(col.name().toLowerCase());

            if (col.dataType() == null || col.dataType().getKind() == DataType.TypeKind.UNKNOWN) {
                errors.addWarning("列 '" + col.name() + "' 的数据类型未指定或未知");
            }
        }

        // 检查主键列是否存在
        for (String pk : node.getPrimaryKeys()) {
            if (!columnNames.contains(pk.toLowerCase())) {
                errors.addError("主键列不存在: " + pk);
            }
        }

        // 动态注册到符号表
        Map<String, DataType> colMap = new LinkedHashMap<>();
        for (CreateTableStatement.ColumnDefinition col : node.getColumns()) {
            colMap.put(col.name(), col.dataType());
        }
        symbolTable.registerTable(tableName, colMap, node.getPrimaryKeys());
        log.info("  表 '{}' 已动态注册到符号表", tableName);

        return DataType.unknown();
    }

    @Override
    public DataType visitDropTableStatement(DropTableStatement node, AnalyzerContext ctx) {
        log.info("分析 DROP TABLE 语句: {}", node.getTableName().getTableName());
        String tableName = node.getTableName().getTableName();

        if (!symbolTable.hasCatalogTable(tableName) && !node.isIfExists()) {
            errors.addError("要删除的表不存在: " + tableName);
        }

        return DataType.unknown();
    }

    @Override
    public DataType visitAlterTableStatement(AlterTableStatement node, AnalyzerContext ctx) {
        log.info("分析 ALTER TABLE 语句: {}", node.getTableName().getTableName());
        String tableName = node.getTableName().getTableName();

        if (!symbolTable.hasCatalogTable(tableName)) {
            errors.addError("要修改的表不存在: " + tableName);
            return DataType.unknown();
        }

        SymbolTable.TableInfo tableInfo = symbolTable.getTableFromCatalog(tableName);

        for (AlterTableStatement.AlterOperation op : node.getOperations()) {
            switch (op.action()) {
                case ADD_COLUMN -> {
                    if (tableInfo.hasColumn(op.columnName())) {
                        errors.addError("列已存在: " + tableName + "." + op.columnName());
                    }
                }
                case DROP_COLUMN -> {
                    if (!tableInfo.hasColumn(op.columnName())) {
                        errors.addError("要删除的列不存在: " + tableName + "." + op.columnName());
                    }
                }
                case MODIFY_COLUMN -> {
                    if (!tableInfo.hasColumn(op.columnName())) {
                        errors.addError("要修改的列不存在: " + tableName + "." + op.columnName());
                    }
                }
                case RENAME_COLUMN -> {
                    if (!tableInfo.hasColumn(op.columnName())) {
                        errors.addError("要重命名的列不存在: " + tableName + "." + op.columnName());
                    }
                    if (tableInfo.hasColumn(op.newName())) {
                        errors.addError("新列名已存在: " + tableName + "." + op.newName());
                    }
                }
                default -> log.info("  ALTER操作: {}", op.action());
            }
        }

        return DataType.unknown();
    }

    // ==================== CTE (WITH子句) 分析 ====================

    @Override
    public DataType visitWithClause(WithClause node, AnalyzerContext ctx) {
        log.info("分析 WITH (CTE) 子句: {} 个CTE定义", node.getCteDefinitions().size());

        // 逐个分析CTE定义，并将其注册为临时表
        for (WithClause.CteDefinition cte : node.getCteDefinitions()) {
            log.info("  分析CTE: '{}'", cte.name());

            // 分析CTE查询体
            symbolTable.enterScope();
            cte.query().accept(this, ctx);
            symbolTable.exitScope();

            // 将CTE注册为可引用的临时表（简化: 使用通用列定义）
            Map<String, DataType> cteCols = new LinkedHashMap<>();
            if (cte.columnAliases() != null && !cte.columnAliases().isEmpty()) {
                for (String alias : cte.columnAliases()) {
                    cteCols.put(alias, DataType.unknown());
                }
            } else {
                // 从CTE查询的SELECT列表推断列名
                if (cte.query() instanceof SelectStatement selectStmt && selectStmt.getSelectList() != null) {
                    int idx = 0;
                    for (AstNode item : selectStmt.getSelectList().getItems()) {
                        String colName;
                        if (item instanceof AliasExpression alias) {
                            colName = alias.getAlias();
                        } else if (item instanceof ColumnRef colRef) {
                            colName = colRef.getColumnName();
                        } else {
                            colName = "col_" + idx;
                        }
                        cteCols.put(colName, DataType.unknown());
                        idx++;
                    }
                }
            }

            if (!cteCols.isEmpty()) {
                symbolTable.registerTable(cte.name(), cteCols, List.of());
                log.info("  CTE '{}' 已注册为临时表 ({} 列)", cte.name(), cteCols.size());
            }
        }

        // 分析主查询
        return node.getMainQuery().accept(this, ctx);
    }

    // ==================== EXISTS 表达式分析 ====================

    @Override
    public DataType visitExistsExpression(ExistsExpression node, AnalyzerContext ctx) {
        log.info("  分析EXISTS子查询...");

        // EXISTS子查询结果是BOOLEAN
        symbolTable.enterScope();
        node.getSubquery().accept(this, ctx);
        symbolTable.exitScope();

        DataType resultType = DataType.bool();
        node.setDataType(resultType);
        return resultType;
    }

    // ==================== 类型辅助方法 ====================

    /**
     * 判断两个类型是否兼容（可比较）
     */
    private boolean typesCompatible(DataType a, DataType b) {
        if (a == null || b == null) return true;
        if (a.getKind() == DataType.TypeKind.UNKNOWN || b.getKind() == DataType.TypeKind.UNKNOWN) return true;
        // 数值类型之间兼容
        if (a.isNumeric() && b.isNumeric()) return true;
        // 字符串类型之间兼容
        if (a.isString() && b.isString()) return true;
        // 相同类型兼容
        return a.getKind() == b.getKind();
    }

    /**
     * 类型提升（取更宽的类型）
     */
    private DataType promoteTypes(DataType a, DataType b) {
        if (a == null || a.getKind() == DataType.TypeKind.UNKNOWN) return b;
        if (b == null || b.getKind() == DataType.TypeKind.UNKNOWN) return a;

        // 浮点 > 整数
        if (a.isFloatingPoint() || b.isFloatingPoint()) return DataType.float64();
        if (a.isInteger() && b.isInteger()) return DataType.int64();
        // 字符串优先
        if (a.isString() || b.isString()) return DataType.varchar(255);
        return a;
    }

    /**
     * 检查是否可以CAST
     */
    private boolean canCast(DataType source, DataType target) {
        if (source == null || target == null) return true;
        // 任何类型→VARCHAR总是安全的
        if (target.isString()) return true;
        // VARCHAR→数值类型可能失败（运行时）
        if (source.isString() && target.isNumeric()) return true;
        // 数值之间总是可以转
        if (source.isNumeric() && target.isNumeric()) return true;
        // BOOLEAN←→数值
        if ((source.getKind() == DataType.TypeKind.BOOLEAN && target.isNumeric()) ||
            (source.isNumeric() && target.getKind() == DataType.TypeKind.BOOLEAN)) return true;
        return source.getKind() == target.getKind();
    }

    // ==================== 辅助方法 ====================

    /**
     * 推断算术运算结果类型
     */
    private DataType inferArithmeticType(DataType left, DataType right) {
        if (left == null || right == null) return DataType.unknown();
        if (left.getKind() == DataType.TypeKind.UNKNOWN || right.getKind() == DataType.TypeKind.UNKNOWN) {
            return DataType.unknown();
        }

        // 浮点 > 整数 的提升规则
        if (left.isFloatingPoint() || right.isFloatingPoint()) {
            return DataType.float64();
        }
        if (left.getKind() == DataType.TypeKind.DECIMAL || right.getKind() == DataType.TypeKind.DECIMAL) {
            return DataType.float64();
        }
        return DataType.int64();
    }

    /**
     * 推断函数返回类型
     */
    private DataType inferFunctionReturnType(String funcName, java.util.List<AstNode> args) {
        return switch (funcName.toUpperCase()) {
            case "UPPER", "LOWER", "TRIM", "LTRIM", "RTRIM", "CONCAT",
                 "SUBSTRING", "REPLACE", "REVERSE" -> DataType.varchar(255);
            case "LENGTH", "CHAR_LENGTH", "POSITION", "INSTR" -> DataType.int64();
            case "ABS", "CEIL", "CEILING", "FLOOR", "ROUND" -> DataType.float64();
            case "NOW", "CURRENT_TIMESTAMP", "CURDATE" -> new DataType(DataType.TypeKind.TIMESTAMP);
            case "YEAR", "MONTH", "DAY", "HOUR", "MINUTE", "SECOND" -> DataType.int32();
            case "IF", "IFNULL", "COALESCE" -> args.isEmpty() ? DataType.unknown() :
                    (args.get(0).getDataType() != null ? args.get(0).getDataType() : DataType.unknown());
            case "CAST", "CONVERT" -> DataType.unknown(); // 需要解析目标类型
            default -> DataType.unknown();
        };
    }
}
