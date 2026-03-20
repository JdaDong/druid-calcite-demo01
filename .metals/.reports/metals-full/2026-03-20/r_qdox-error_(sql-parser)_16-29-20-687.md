error id: file://<WORKSPACE>/sql-parser/src/main/java/com/sql/compiler/parser/DruidSqlParser.java
file://<WORKSPACE>/sql-parser/src/main/java/com/sql/compiler/parser/DruidSqlParser.java
### com.thoughtworks.qdox.parser.ParseException: syntax error @[934,1]

error in qdox parser
file content:
```java
offset: 38851
uri: file://<WORKSPACE>/sql-parser/src/main/java/com/sql/compiler/parser/DruidSqlParser.java
text:
```scala
package com.sql.compiler.parser;

import com.alibaba.druid.sql.SQLUtils;
import com.alibaba.druid.sql.ast.*;
import com.alibaba.druid.sql.ast.expr.*;
import com.alibaba.druid.sql.ast.statement.*;
import com.alibaba.druid.sql.dialect.mysql.ast.statement.MySqlSelectQueryBlock;
import com.alibaba.druid.sql.dialect.mysql.ast.MySqlKey;
import com.alibaba.druid.sql.dialect.mysql.ast.MySqlUnique;
import com.alibaba.druid.sql.dialect.mysql.parser.MySqlStatementParser;
import com.alibaba.druid.sql.parser.SQLStatementParser;
import com.alibaba.druid.util.JdbcConstants;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.DataType;
import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 阶段1: Druid SQL解析器
 * 
 * 使用Alibaba Druid解析MySQL SQL语句，并将Druid的内部AST
 * 转换为编译器统一的内部AST表示。
 * 
 * 编译管线: [SQL字符串] → DruidSqlParser → [统一AST]
 */
public class DruidSqlParser {

    private static final Logger log = LoggerFactory.getLogger(DruidSqlParser.class);

    /**
     * 解析MySQL SQL语句，返回统一AST
     *
     * @param sql MySQL SQL语句
     * @return 统一AST根节点
     */
    public AstNode parse(String sql) {
        log.info("========== 阶段1: SQL解析 (Druid) ==========");
        log.info("输入SQL: {}", sql);

        // 使用Druid MySQL解析器
        SQLStatementParser parser = new MySqlStatementParser(sql);
        SQLStatement druidStatement = parser.parseStatement();

        log.info("Druid解析完成, 语句类型: {}", druidStatement.getClass().getSimpleName());

        // 将Druid AST转换为内部统一AST
        AstNode astNode = convertDruidStatement(druidStatement);

        log.info("AST转换完成:");
        log.info("\n{}", astNode.toTreeString());

        return astNode;
    }

    /**
     * 分发Druid语句类型
     */
    private AstNode convertDruidStatement(SQLStatement statement) {
        if (statement instanceof SQLSelectStatement selectStmt) {
            SQLSelectQuery query = selectStmt.getSelect().getQuery();
            // 检查是否有WITH子句
            if (selectStmt.getSelect().getWithSubQuery() != null) {
                return convertWithClause(selectStmt.getSelect());
            }
            return convertSelect(query);
        } else if (statement instanceof SQLInsertStatement insertStmt) {
            return convertInsert(insertStmt);
        } else if (statement instanceof SQLUpdateStatement updateStmt) {
            return convertUpdate(updateStmt);
        } else if (statement instanceof SQLDeleteStatement deleteStmt) {
            return convertDelete(deleteStmt);
        } else if (statement instanceof SQLCreateTableStatement createStmt) {
            return convertCreateTable(createStmt);
        } else if (statement instanceof SQLDropTableStatement dropStmt) {
            return convertDropTable(dropStmt);
        } else if (statement instanceof SQLAlterTableStatement alterStmt) {
            return convertAlterTable(alterStmt);
        }
        throw new UnsupportedOperationException("不支持的SQL语句类型: " + statement.getClass().getSimpleName());
    }

    // ==================== SELECT转换 ====================

    private AstNode convertSelect(SQLSelectQuery query) {
        if (query instanceof SQLSelectQueryBlock queryBlock) {
            return convertSelectQueryBlock(queryBlock);
        }
        if (query instanceof SQLUnionQuery unionQuery) {
            return convertUnionQuery(unionQuery);
        }
        throw new UnsupportedOperationException("不支持的查询类型: " + query.getClass().getSimpleName());
    }

    /**
     * 转换UNION/INTERSECT/EXCEPT查询
     */
    private UnionStatement convertUnionQuery(SQLUnionQuery unionQuery) {
        AstNode left = convertSelect(unionQuery.getLeft());
        AstNode right = convertSelect(unionQuery.getRight());

        UnionStatement.SetOperationType opType = switch (unionQuery.getOperator()) {
            case UNION -> UnionStatement.SetOperationType.UNION;
            case UNION_ALL -> UnionStatement.SetOperationType.UNION_ALL;
            case INTERSECT -> UnionStatement.SetOperationType.INTERSECT;
            case EXCEPT -> UnionStatement.SetOperationType.EXCEPT;
            default -> UnionStatement.SetOperationType.UNION;
        };

        // 处理最终的ORDER BY和LIMIT
        OrderByClause orderByClause = null;
        if (unionQuery.getOrderBy() != null) {
            List<OrderByClause.OrderByItem> orderItems = new ArrayList<>();
            for (SQLSelectOrderByItem item : unionQuery.getOrderBy().getItems()) {
                AstNode expr = convertExpression(item.getExpr());
                boolean ascending = item.getType() == null || item.getType() == SQLOrderingSpecification.ASC;
                orderItems.add(new OrderByClause.OrderByItem(expr, ascending));
            }
            orderByClause = new OrderByClause(orderItems);
        }

        LimitClause limitClause = null;
        if (unionQuery.getLimit() != null) {
            SQLLimit limit = unionQuery.getLimit();
            long limitVal = 0, offsetVal = 0;
            if (limit.getRowCount() instanceof SQLIntegerExpr intExpr) {
                limitVal = intExpr.getNumber().longValue();
            }
            if (limit.getOffset() instanceof SQLIntegerExpr intExpr) {
                offsetVal = intExpr.getNumber().longValue();
            }
            limitClause = new LimitClause(limitVal, offsetVal);
        }

        log.info("解析UNION查询: {} {} {}", left, opType, right);
        return new UnionStatement(opType, left, right, orderByClause, limitClause);
    }

    private SelectStatement convertSelectQueryBlock(SQLSelectQueryBlock queryBlock) {
        SelectStatement stmt = new SelectStatement();

        // DISTINCT
        if (queryBlock.getDistionOption() == SQLSetQuantifier.DISTINCT) {
            stmt.distinct(true);
        }

        // SELECT列表
        List<AstNode> selectItems = new ArrayList<>();
        for (SQLSelectItem item : queryBlock.getSelectList()) {
            AstNode expr = convertExpression(item.getExpr());
            String alias = item.getAlias();
            if (alias != null) {
                // 去掉可能的反引号
                alias = alias.replace("`", "").replace("\"", "").replace("'", "");
                selectItems.add(new AliasExpression(expr, alias));
            } else {
                selectItems.add(expr);
            }
        }
        stmt.selectList(new SelectList(selectItems));

        // FROM子句
        if (queryBlock.getFrom() != null) {
            List<AstNode> tables = convertFromSource(queryBlock.getFrom());
            stmt.from(new FromClause(tables));
        }

        // WHERE子句
        if (queryBlock.getWhere() != null) {
            AstNode condition = convertExpression(queryBlock.getWhere());
            stmt.where(new WhereClause(condition));
        }

        // GROUP BY
        if (queryBlock.getGroupBy() != null) {
            SQLSelectGroupByClause groupBy = queryBlock.getGroupBy();
            List<AstNode> groupByItems = new ArrayList<>();
            for (SQLExpr item : groupBy.getItems()) {
                groupByItems.add(convertExpression(item));
            }
            stmt.groupBy(new GroupByClause(groupByItems));

            // HAVING
            if (groupBy.getHaving() != null) {
                stmt.having(new HavingClause(convertExpression(groupBy.getHaving())));
            }
        }

        // ORDER BY
        if (queryBlock.getOrderBy() != null) {
            List<OrderByClause.OrderByItem> orderItems = new ArrayList<>();
            for (SQLSelectOrderByItem item : queryBlock.getOrderBy().getItems()) {
                AstNode expr = convertExpression(item.getExpr());
                boolean ascending = item.getType() == null || item.getType() == SQLOrderingSpecification.ASC;
                orderItems.add(new OrderByClause.OrderByItem(expr, ascending));
            }
            stmt.orderBy(new OrderByClause(orderItems));
        }

        // LIMIT
        if (queryBlock.getLimit() != null) {
            SQLLimit limit = queryBlock.getLimit();
            long limitVal = 0, offsetVal = 0;
            if (limit.getRowCount() instanceof SQLIntegerExpr intExpr) {
                limitVal = intExpr.getNumber().longValue();
            }
            if (limit.getOffset() instanceof SQLIntegerExpr intExpr) {
                offsetVal = intExpr.getNumber().longValue();
            }
            stmt.limit(new LimitClause(limitVal, offsetVal));
        }

        return stmt;
    }

    // ==================== FROM源转换（含JOIN） ====================

    private List<AstNode> convertFromSource(SQLTableSource source) {
        List<AstNode> tables = new ArrayList<>();

        if (source instanceof SQLExprTableSource exprTable) {
            String tableName = exprTable.getTableName();
            if (tableName != null) {
                tableName = tableName.replace("`", "");
            }
            String alias = exprTable.getAlias();
            if (alias != null) {
                alias = alias.replace("`", "");
            }
            String schema = exprTable.getSchema();
            if (schema != null) {
                schema = schema.replace("`", "");
            }
            tables.add(new TableRef(schema, tableName, alias));
        } else if (source instanceof SQLJoinTableSource joinSource) {
            // 递归处理JOIN
            List<AstNode> leftTables = convertFromSource(joinSource.getLeft());
            List<AstNode> rightTables = convertFromSource(joinSource.getRight());

            // 确定JOIN类型
            JoinClause.JoinType joinType = convertJoinType(joinSource.getJoinType());

            // ON条件
            AstNode onCondition = null;
            if (joinSource.getCondition() != null) {
                onCondition = convertExpression(joinSource.getCondition());
            }

            // 获取左右表引用
            TableRef leftRef = findTableRef(leftTables);
            TableRef rightRef = findTableRef(rightTables);

            tables.add(new JoinClause(joinType, leftRef, rightRef, onCondition));
        } else if (source instanceof SQLSubqueryTableSource subqueryTable) {
            SQLSelectQuery subQuery = subqueryTable.getSelect().getQuery();
            AstNode subSelect = convertSelect(subQuery);
            if (subSelect instanceof SelectStatement selectStmt) {
                Subquery subqNode = new Subquery(selectStmt);
                tables.add(subqNode);
            } else {
                tables.add(subSelect);
            }
        }

        return tables;
    }

    private TableRef findTableRef(List<AstNode> tables) {
        for (AstNode node : tables) {
            if (node instanceof TableRef ref) return ref;
            if (node instanceof JoinClause join) return join.getRightTable();
        }
        return new TableRef("unknown");
    }

    private JoinClause.JoinType convertJoinType(SQLJoinTableSource.JoinType druidJoinType) {
        if (druidJoinType == null) return JoinClause.JoinType.INNER_JOIN;
        return switch (druidJoinType) {
            case JOIN, INNER_JOIN, COMMA -> JoinClause.JoinType.INNER_JOIN;
            case LEFT_OUTER_JOIN -> JoinClause.JoinType.LEFT_JOIN;
            case RIGHT_OUTER_JOIN -> JoinClause.JoinType.RIGHT_JOIN;
            case FULL_OUTER_JOIN -> JoinClause.JoinType.FULL_OUTER_JOIN;
            case CROSS_JOIN -> JoinClause.JoinType.CROSS_JOIN;
            default -> JoinClause.JoinType.INNER_JOIN;
        };
    }

    // ==================== INSERT转换 ====================

    private InsertStatement convertInsert(SQLInsertStatement insertStmt) {
        String tableName = insertStmt.getTableName().getSimpleName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);

        List<String> columns = new ArrayList<>();
        if (insertStmt.getColumns() != null) {
            for (SQLExpr col : insertStmt.getColumns()) {
                columns.add(col.toString().replace("`", ""));
            }
        }

        List<List<AstNode>> valuesList = new ArrayList<>();
        if (insertStmt.getValuesList() != null) {
            for (SQLInsertStatement.ValuesClause vc : insertStmt.getValuesList()) {
                List<AstNode> row = new ArrayList<>();
                for (SQLExpr val : vc.getValues()) {
                    row.add(convertExpression(val));
                }
                valuesList.add(row);
            }
        }

        SelectStatement selectSource = null;
        if (insertStmt.getQuery() != null) {
            AstNode queryResult = convertSelect(insertStmt.getQuery().getQuery());
            if (queryResult instanceof SelectStatement stmt) {
                selectSource = stmt;
            }
        }

        return new InsertStatement(tableRef, columns, valuesList, selectSource);
    }

    // ==================== UPDATE转换 ====================

    private UpdateStatement convertUpdate(SQLUpdateStatement updateStmt) {
        String tableName = updateStmt.getTableName().getSimpleName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);

        Map<String, AstNode> assignments = new LinkedHashMap<>();
        for (SQLUpdateSetItem item : updateStmt.getItems()) {
            String colName = item.getColumn().toString().replace("`", "");
            AstNode value = convertExpression(item.getValue());
            assignments.put(colName, value);
        }

        WhereClause whereClause = null;
        if (updateStmt.getWhere() != null) {
            whereClause = new WhereClause(convertExpression(updateStmt.getWhere()));
        }

        return new UpdateStatement(tableRef, assignments, whereClause);
    }

    // ==================== DELETE转换 ====================

    private DeleteStatement convertDelete(SQLDeleteStatement deleteStmt) {
        String tableName = deleteStmt.getTableName().getSimpleName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);

        WhereClause whereClause = null;
        if (deleteStmt.getWhere() != null) {
            whereClause = new WhereClause(convertExpression(deleteStmt.getWhere()));
        }

        return new DeleteStatement(tableRef, whereClause);
    }

    // ==================== 表达式转换 ====================

    private AstNode convertExpression(SQLExpr expr) {
        if (expr instanceof SQLIdentifierExpr identExpr) {
            return new ColumnRef(identExpr.getName().replace("`", ""));
        }

        if (expr instanceof SQLPropertyExpr propExpr) {
            String owner = propExpr.getOwnerName().replace("`", "");
            String name = propExpr.getName().replace("`", "");
            return new ColumnRef(owner, name);
        }

        if (expr instanceof SQLIntegerExpr intExpr) {
            return Literal.intLiteral(intExpr.getNumber().longValue());
        }

        if (expr instanceof SQLNumberExpr numExpr) {
            return Literal.floatLiteral(numExpr.getNumber().doubleValue());
        }

        if (expr instanceof SQLCharExpr charExpr) {
            return Literal.stringLiteral(charExpr.getText());
        }

        if (expr instanceof SQLBooleanExpr boolExpr) {
            return Literal.boolLiteral(boolExpr.getValue());
        }

        if (expr instanceof SQLNullExpr) {
            return Literal.nullLiteral();
        }

        if (expr instanceof SQLAllColumnExpr) {
            return new StarExpression();
        }

        if (expr instanceof SQLBinaryOpExpr binExpr) {
            return convertBinaryExpression(binExpr);
        }

        if (expr instanceof SQLUnaryExpr unaryExpr) {
            return convertUnaryExpression(unaryExpr);
        }

        if (expr instanceof SQLNotExpr notExpr) {
            AstNode operand = convertExpression(notExpr.getExpr());
            return new UnaryExpression(UnaryExpression.UnaryOperator.NOT, operand);
        }

        if (expr instanceof SQLAggregateExpr aggExpr) {
            return convertAggregateExpression(aggExpr);
        }

        if (expr instanceof SQLMethodInvokeExpr methodExpr) {
            return convertMethodInvoke(methodExpr);
        }

        if (expr instanceof SQLBetweenExpr betweenExpr) {
            return convertBetweenExpression(betweenExpr);
        }

        if (expr instanceof SQLInListExpr inListExpr) {
            return convertInListExpression(inListExpr);
        }

        // CASE WHEN表达式
        if (expr instanceof SQLCaseExpr caseExpr) {
            return convertCaseExpression(caseExpr);
        }

        // CAST表达式
        if (expr instanceof SQLCastExpr castExpr) {
            return convertCastExpression(castExpr);
        }

        // EXISTS子查询
        if (expr instanceof SQLExistsExpr existsExpr) {
            return convertExistsExpression(existsExpr);
        }

        // 默认：尝试以字符串字面量表示
        log.warn("未知表达式类型: {}, 内容: {}", expr.getClass().getSimpleName(), expr);
        return Literal.stringLiteral(expr.toString());
    }

    private AstNode convertBinaryExpression(SQLBinaryOpExpr binExpr) {
        AstNode left = convertExpression(binExpr.getLeft());
        AstNode right = convertExpression(binExpr.getRight());
        BinaryExpression.Operator op = convertBinaryOperator(binExpr.getOperator());
        return new BinaryExpression(op, left, right);
    }

    private BinaryExpression.Operator convertBinaryOperator(SQLBinaryOperator druidOp) {
        return switch (druidOp) {
            case Add -> BinaryExpression.Operator.ADD;
            case Subtract -> BinaryExpression.Operator.SUBTRACT;
            case Multiply -> BinaryExpression.Operator.MULTIPLY;
            case Divide -> BinaryExpression.Operator.DIVIDE;
            case Modulus -> BinaryExpression.Operator.MODULO;
            case Equality -> BinaryExpression.Operator.EQUAL;
            case NotEqual, LessThanOrGreater -> BinaryExpression.Operator.NOT_EQUAL;
            case LessThan -> BinaryExpression.Operator.LESS_THAN;
            case LessThanOrEqual -> BinaryExpression.Operator.LESS_THAN_OR_EQUAL;
            case GreaterThan -> BinaryExpression.Operator.GREATER_THAN;
            case GreaterThanOrEqual -> BinaryExpression.Operator.GREATER_THAN_OR_EQUAL;
            case BooleanAnd -> BinaryExpression.Operator.AND;
            case BooleanOr -> BinaryExpression.Operator.OR;
            case Like -> BinaryExpression.Operator.LIKE;
            case NotLike -> BinaryExpression.Operator.NOT_LIKE;
            case Is -> BinaryExpression.Operator.IS_NULL;
            case IsNot -> BinaryExpression.Operator.IS_NOT_NULL;
            default -> throw new UnsupportedOperationException("不支持的运算符: " + druidOp);
        };
    }

    private AstNode convertUnaryExpression(SQLUnaryExpr unaryExpr) {
        AstNode operand = convertExpression(unaryExpr.getExpr());
        UnaryExpression.UnaryOperator op = switch (unaryExpr.getOperator()) {
            case Not, NOT -> UnaryExpression.UnaryOperator.NOT;
            case Negative -> UnaryExpression.UnaryOperator.NEGATE;
            default -> throw new UnsupportedOperationException("不支持的一元运算符: " + unaryExpr.getOperator());
        };
        return new UnaryExpression(op, operand);
    }

    private AstNode convertAggregateExpression(SQLAggregateExpr aggExpr) {
        String methodName = aggExpr.getMethodName().toUpperCase();
        boolean distinct = aggExpr.getOption() == SQLAggregateOption.DISTINCT;

        // 检查是否有窗口函数 OVER 子句
        if (aggExpr.getOver() != null) {
            return convertWindowAggregateFunction(aggExpr);
        }

        AggregateFunction.AggType aggType = switch (methodName) {
            case "COUNT" -> distinct ? AggregateFunction.AggType.COUNT_DISTINCT : AggregateFunction.AggType.COUNT;
            case "SUM" -> AggregateFunction.AggType.SUM;
            case "AVG" -> AggregateFunction.AggType.AVG;
            case "MAX" -> AggregateFunction.AggType.MAX;
            case "MIN" -> AggregateFunction.AggType.MIN;
            default -> throw new UnsupportedOperationException("不支持的聚合函数: " + methodName);
        };

        AstNode argument = null;
        if (aggExpr.getArguments() != null && !aggExpr.getArguments().isEmpty()) {
            SQLExpr firstArg = aggExpr.getArguments().get(0);
            if (firstArg instanceof SQLAllColumnExpr) {
                argument = new StarExpression();
            } else {
                argument = convertExpression(firstArg);
            }
        }

        return new AggregateFunction(aggType, argument, distinct);
    }

    /**
     * 转换窗口聚合函数: SUM(...) OVER (PARTITION BY ... ORDER BY ...)
     */
    private WindowFunction convertWindowAggregateFunction(SQLAggregateExpr aggExpr) {
        String methodName = aggExpr.getMethodName().toUpperCase();

        WindowFunction.WindowFuncType funcType = switch (methodName) {
            case "ROW_NUMBER" -> WindowFunction.WindowFuncType.ROW_NUMBER;
            case "RANK" -> WindowFunction.WindowFuncType.RANK;
            case "DENSE_RANK" -> WindowFunction.WindowFuncType.DENSE_RANK;
            case "NTILE" -> WindowFunction.WindowFuncType.NTILE;
            case "LAG" -> WindowFunction.WindowFuncType.LAG;
            case "LEAD" -> WindowFunction.WindowFuncType.LEAD;
            case "FIRST_VALUE" -> WindowFunction.WindowFuncType.FIRST_VALUE;
            case "LAST_VALUE" -> WindowFunction.WindowFuncType.LAST_VALUE;
            case "SUM" -> WindowFunction.WindowFuncType.WINDOW_SUM;
            case "AVG" -> WindowFunction.WindowFuncType.WINDOW_AVG;
            case "COUNT" -> WindowFunction.WindowFuncType.WINDOW_COUNT;
            case "MAX" -> WindowFunction.WindowFuncType.WINDOW_MAX;
            case "MIN" -> WindowFunction.WindowFuncType.WINDOW_MIN;
            default -> WindowFunction.WindowFuncType.WINDOW_SUM;
        };

        // 函数参数
        List<AstNode> args = new ArrayList<>();
        if (aggExpr.getArguments() != null) {
            for (SQLExpr arg : aggExpr.getArguments()) {
                if (arg instanceof SQLAllColumnExpr) {
                    args.add(new StarExpression());
                } else {
                    args.add(convertExpression(arg));
                }
            }
        }

        // OVER子句解析
        SQLOver over = aggExpr.getOver();
        List<AstNode> partitionBy = new ArrayList<>();
        List<OrderByClause.OrderByItem> orderBy = new ArrayList<>();

        if (over.getPartitionBy() != null) {
            for (SQLExpr partExpr : over.getPartitionBy()) {
                partitionBy.add(convertExpression(partExpr));
            }
        }

        if (over.getOrderBy() != null) {
            for (SQLSelectOrderByItem item : over.getOrderBy().getItems()) {
                AstNode expr = convertExpression(item.getExpr());
                boolean ascending = item.getType() == null || item.getType() == SQLOrderingSpecification.ASC;
                orderBy.add(new OrderByClause.OrderByItem(expr, ascending));
            }
        }

        // 窗口框架
        WindowFunction.WindowFrame frame = null;
        if (over.getWindowingType() != null) {
            WindowFunction.FrameType frameType = switch (over.getWindowingType()) {
                case ROWS -> WindowFunction.FrameType.ROWS;
                case RANGE -> WindowFunction.FrameType.RANGE;
                default -> WindowFunction.FrameType.RANGE;
            };

            WindowFunction.FrameBound startBound = convertFrameBound(over.getWindowingBetweenBeginBound());
            WindowFunction.FrameBound endBound = convertFrameBound(over.getWindowingBetweenEndBound());

            frame = new WindowFunction.WindowFrame(frameType, startBound, 0, endBound, 0);
        }

        log.info("解析窗口函数: {} OVER(...)", funcType);
        return new WindowFunction(funcType, args, partitionBy, orderBy, frame);
    }

    private WindowFunction.FrameBound convertFrameBound(SQLOver.WindowingBound bound) {
        if (bound == null) return WindowFunction.FrameBound.CURRENT_ROW;
        return switch (bound) {
            case UNBOUNDED_PRECEDING -> WindowFunction.FrameBound.UNBOUNDED_PRECEDING;
            case PRECEDING -> WindowFunction.FrameBound.N_PRECEDING;
            case CURRENT_ROW -> WindowFunction.FrameBound.CURRENT_ROW;
            case FOLLOWING -> WindowFunction.FrameBound.N_FOLLOWING;
            case UNBOUNDED_FOLLOWING -> WindowFunction.FrameBound.UNBOUNDED_FOLLOWING;
        };
    }

    /**
     * 转换CASE WHEN表达式
     */
    private CaseExpression convertCaseExpression(SQLCaseExpr caseExpr) {
        // Simple CASE操作数
        AstNode caseOperand = null;
        if (caseExpr.getValueExpr() != null) {
            caseOperand = convertExpression(caseExpr.getValueExpr());
        }

        // WHEN子句列表
        List<CaseExpression.WhenClause> whenClauses = new ArrayList<>();
        for (SQLCaseExpr.Item item : caseExpr.getItems()) {
            AstNode condition = convertExpression(item.getConditionExpr());
            AstNode result = convertExpression(item.getValueExpr());
            whenClauses.add(new CaseExpression.WhenClause(condition, result));
        }

        // ELSE
        AstNode elseResult = null;
        if (caseExpr.getElseExpr() != null) {
            elseResult = convertExpression(caseExpr.getElseExpr());
        }

        log.info("解析CASE表达式: {} WHEN 分支, ELSE={}", whenClauses.size(), elseResult != null);
        return new CaseExpression(caseOperand, whenClauses, elseResult);
    }

    /**
     * 转换CAST表达式
     */
    private CastExpression convertCastExpression(SQLCastExpr castExpr) {
        AstNode expression = convertExpression(castExpr.getExpr());
        DataType targetType = convertDataType(castExpr.getDataType());
        log.info("解析CAST: {} AS {}", expression, targetType);
        return new CastExpression(expression, targetType);
    }

    /**
     * SQL数据类型名转换为内部DataType
     */
    private DataType convertDataType(SQLDataType sqlDataType) {
        if (sqlDataType == null) return DataType.unknown();
        String typeName = sqlDataType.getName().toUpperCase();
        return switch (typeName) {
            case "INT", "INTEGER" -> DataType.int32();
            case "BIGINT", "LONG" -> DataType.int64();
            case "SMALLINT", "TINYINT" -> new DataType(DataType.TypeKind.INT16);
            case "FLOAT", "REAL" -> new DataType(DataType.TypeKind.FLOAT32);
            case "DOUBLE", "DOUBLE PRECISION" -> DataType.float64();
            case "DECIMAL", "NUMERIC" -> {
                int precision = 10, scale = 0;
                if (sqlDataType.getArguments() != null && !sqlDataType.getArguments().isEmpty()) {
                    precision = ((Number) ((SQLIntegerExpr) sqlDataType.getArguments().get(0)).getNumber()).intValue();
                    if (sqlDataType.getArguments().size() > 1) {
                        scale = ((Number) ((SQLIntegerExpr) sqlDataType.getArguments().get(1)).getNumber()).intValue();
                    }
                }
                yield DataType.decimal(precision, scale);
            }
            case "VARCHAR", "NVARCHAR", "TEXT", "LONGTEXT", "MEDIUMTEXT", "TINYTEXT" -> {
                int length = 255;
                if (sqlDataType.getArguments() != null && !sqlDataType.getArguments().isEmpty()) {
                    length = ((Number) ((SQLIntegerExpr) sqlDataType.getArguments().get(0)).getNumber()).intValue();
                }
                yield DataType.varchar(length);
            }
            case "CHAR", "NCHAR" -> new DataType(DataType.TypeKind.CHAR);
            case "BOOLEAN", "BOOL" -> DataType.bool();
            case "DATE" -> new DataType(DataType.TypeKind.DATE);
            case "TIMESTAMP", "DATETIME" -> new DataType(DataType.TypeKind.TIMESTAMP);
            case "BLOB", "LONGBLOB", "MEDIUMBLOB" -> new DataType(DataType.TypeKind.BLOB);
            default -> DataType.unknown();
        };
    }

    private AstNode convertMethodInvoke(SQLMethodInvokeExpr methodExpr) {
        String funcName = methodExpr.getMethodName();
        List<AstNode> args = new ArrayList<>();
        if (methodExpr.getArguments() != null) {
            for (SQLExpr arg : methodExpr.getArguments()) {
                args.add(convertExpression(arg));
            }
        }
        return new FunctionCall(funcName, args);
    }

    private AstNode convertBetweenExpression(SQLBetweenExpr betweenExpr) {
        AstNode test = convertExpression(betweenExpr.getTestExpr());
        AstNode begin = convertExpression(betweenExpr.getBeginExpr());
        AstNode end = convertExpression(betweenExpr.getEndExpr());

        // BETWEEN a AND b → (test >= begin) AND (test <= end)
        AstNode geBegin = new BinaryExpression(BinaryExpression.Operator.GREATER_THAN_OR_EQUAL, test, begin);
        AstNode leEnd = new BinaryExpression(BinaryExpression.Operator.LESS_THAN_OR_EQUAL, test, end);
        AstNode result = new BinaryExpression(BinaryExpression.Operator.AND, geBegin, leEnd);

        if (betweenExpr.isNot()) {
            return new UnaryExpression(UnaryExpression.UnaryOperator.NOT, result);
        }
        return result;
    }

    private AstNode convertInListExpression(SQLInListExpr inListExpr) {
        AstNode expr = convertExpression(inListExpr.getExpr());
        List<AstNode> listItems = new ArrayList<>();
        for (SQLExpr item : inListExpr.getTargetList()) {
            listItems.add(convertExpression(item));
        }
        // 简化: IN表达式展开为 OR 链
        // a IN (1, 2, 3) → (a = 1) OR (a = 2) OR (a = 3)
        AstNode result = null;
        for (AstNode item : listItems) {
            AstNode eq = new BinaryExpression(BinaryExpression.Operator.EQUAL, expr, item);
            if (result == null) {
                result = eq;
            } else {
                result = new BinaryExpression(BinaryExpression.Operator.OR, result, eq);
            }
        }

        if (inListExpr.isNot() && result != null) {
            return new UnaryExpression(UnaryExpression.UnaryOperator.NOT, result);
        }
        return result;
    }

    /**
     * 格式化SQL（调试用）
     */
    public String formatSql(String sql) {
        return SQLUtils.formatMySql(sql);
    }

    // ==================== EXISTS表达式转换 ====================

    /**
     * 转换EXISTS子查询表达式
     */
    private ExistsExpression convertExistsExpression(SQLExistsExpr existsExpr) {
        SQLSelectQuery subQuery = existsExpr.getSubQuery().getQuery();
        AstNode subSelect = convertSelect(subQuery);
        SelectStatement selectStmt;
        if (subSelect instanceof SelectStatement stmt) {
            selectStmt = stmt;
        } else {
            // 如果是UNION等，包装一下
            selectStmt = new SelectStatement();
        }
        boolean negated = existsExpr.isNot();
        log.info("解析EXISTS子查询: negated={}", negated);
        return new ExistsExpression(selectStmt, negated);
    }

    // ==================== WITH (CTE) 转换 ====================

    /**
     * 转换WITH子句 (Common Table Expressions)
     */
    private WithClause convertWithClause(SQLSelect select) {
        SQLWithSubqueryClause withClause = select.getWithSubQuery();
        boolean recursive = withClause.getRecursive() != null && withClause.getRecursive();

        List<WithClause.CteDefinition> cteDefinitions = new ArrayList<>();
        for (SQLWithSubqueryClause.Entry entry : withClause.getEntries()) {
            String cteName = entry.getAlias() != null ?
                    entry.getAlias().replace("`", "") : "unnamed_cte";

            // 列别名
            List<String> columnAliases = new ArrayList<>();
            if (entry.getColumns() != null) {
                for (SQLName col : entry.getColumns()) {
                    columnAliases.add(col.getSimpleName().replace("`", ""));
                }
            }

            // CTE查询体
            AstNode cteQuery = convertSelect(entry.getSubQuery().getQuery());

            cteDefinitions.add(new WithClause.CteDefinition(
                    cteName, columnAliases, cteQuery, recursive));
        }

        // 主查询
        AstNode mainQuery = convertSelect(select.getQuery());

        log.info("解析WITH子句: {} 个CTE定义, recursive={}", cteDefinitions.size(), recursive);
        return new WithClause(cteDefinitions, mainQuery, recursive);
    }

    // ==================== CREATE TABLE 转换 ====================

    /**
     * 转换CREATE TABLE语句
     */
    private CreateTableStatement convertCreateTable(SQLCreateTableStatement createStmt) {
        String tableName = createStmt.getTableSource().getTableName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);
        boolean ifNotExists = createStmt.isIfNotExiists();

        // 解析列定义
        List<CreateTableStatement.ColumnDefinition> columns = new ArrayList<>();
        List<String> primaryKeys = new ArrayList<>();
        List<CreateTableStatement.IndexDefinition> indexes = new ArrayList<>();

        for (SQLTableElement element : createStmt.getTableElementList()) {
            if (element instanceof SQLColumnDefinition colDef) {
                String colName = colDef.getName().getSimpleName().replace("`", "");
                DataType dataType = colDef.getDataType() != null ?
                        convertDataType(colDef.getDataType()) : DataType.unknown();
                boolean notNull = false;
                boolean autoIncrement = colDef.isAutoIncrement();
                boolean isPK = false;
                boolean unique = false;
                String defaultVal = null;
                String comment = null;

                // 解析列约束
                if (colDef.getConstraints() != null) {
                    for (SQLColumnConstraint constraint : colDef.getConstraints()) {
                        if (constraint instanceof SQLNotNullConstraint) {
                            notNull = true;
                        } else if (constraint instanceof SQLColumnPrimaryKey) {
                            isPK = true;
                            primaryKeys.add(colName);
                        } else if (constraint instanceof SQLColumnUniqueKey) {
                            unique = true;
                        }
                    }
                }

                if (colDef.getDefaultExpr() != null) {
                    defaultVal = colDef.getDefaultExpr().toString();
                }
                if (colDef.getComment() != null) {
                    comment = colDef.getComment().toString().replace("'", "");
                }

                columns.add(new CreateTableStatement.ColumnDefinition(
                        colName, dataType, notNull, autoIncrement, isPK, unique, defaultVal, comment));

            } else if (element instanceof SQLPrimaryKey pkDef) {
                // 表级 PRIMARY KEY
                for (SQLSelectOrderByItem item : pkDef.getColumns()) {
                    String pkCol = item.getExpr().toString().replace("`", "");
                    if (!primaryKeys.contains(pkCol)) {
                        primaryKeys.add(pkCol);
                    }
                }
            } else if (element instanceof SQLUnique uniqueDef) {
                // UNIQUE INDEX
                List<String> idxCols = new ArrayList<>();
                for (SQLSelectOrderByItem item : uniqueDef.getColumns()) {
                    idxCols.add(item.getExpr().toString().replace("`", ""));
                }
                String idxName = uniqueDef.getName() != null ?
                        uniqueDef.getName().getSimpleName() : "unique_" + indexes.size();
                indexes.add(new CreateTableStatement.IndexDefinition(idxName, idxCols, true));
            }
        }

        // 表选项
        Map<String, String> tableOptions = new LinkedHashMap<>();
        if (createStmt.getEngine() != null) {
            tableOptions.put("ENGINE", createStmt.getEngine().getSimpleName());
        }
        if (createStmt.getComment() != null) {
            tableOptions.put("COMMENT", createStmt.getComment());
        }

        log.info("解析CREATE TABLE: {} ({} columns, {} PKs, IF NOT EXISTS={})",
                tableName, columns.size(), primaryKeys.size(), ifNotExists);
        return new CreateTableStatement(tableRef, columns, primaryKeys, indexes, ifNotExists, tableOptions);
    }

    // ==================== DROP TABLE 转换 ====================

    /**
     * 转换DROP TABLE语句
     */
    private DropTableStatement convertDropTable(SQLDropTableStatement dropStmt) {
        // DROP TABLE可以一次删除多张表，这里简化取第一张
        SQLExprTableSource tableSource = dropStmt.getTableSources().get(0);
        String tableName = tableSource.getTableName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);
        boolean ifExists = dropStmt.isIfExists();

        log.info("解析DROP TABLE: {} (IF EXISTS={})", tableName, ifExists);
        return new DropTableStatement(tableRef, ifExists);
    }

    // ==================== ALTER TABLE 转换 ====================

    /**
     * 转换ALTER TABLE语句
     */
    private AlterTableStatement convertAlterTable(SQLAlterTableStatement alterStmt) {
        String tableName = alterStmt.getTableSource().getTableName().replace("`", "");
        TableRef tableRef = new TableRef(tableName);

        List<AlterTableStatement.AlterOperation> operations = new ArrayList<>();

        for (SQLAlterTableItem item : alterStmt.getItems()) {
            if (item instanceof SQLAlterTableAddColumn addCol) {
                for (SQLColumnDefinition colDef : addCol.getColumns()) {
                    String colName = colDef.getName().getSimpleName().replace("`", "");
                    DataType type = colDef.getDataType() != null ?
                            convertDataType(colDef.getDataType()) : DataType.unknown();
                    boolean notNull = false;
                    if (colDef.getConstraints() != null) {
                        for (SQLColumnConstraint c : colDef.getConstraints()) {
                            if (c instanceof SQLNotNullConstraint) notNull = true;
                        }
                    }
                    String defaultVal = colDef.getDefaultExpr() != null ?
                            colDef.getDefaultExpr().toString() : null;
                    operations.add(AlterTableStatement.AlterOperation.addColumn(colName, type, notNull, defaultVal));
                }
            } else if (item instanceof SQLAlterTableDropColumnItem dropCol) {
                for (SQLName col : dropCol.getColumns()) {
                    operations.add(AlterTableStatement.AlterOperation.dropColumn(
                            col.getSimpleName().replace("`", "")));
                }
            }
            // 其他ALTER操作可以继续添加
        }

        log.info("解析ALTER TABLE: {} ({} operations)", tableName, operations.size());
        return new AlterTableStatement(tableRef, operations);
    }
@@
```

```



#### Error stacktrace:

```
com.thoughtworks.qdox.parser.impl.Parser.yyerror(Parser.java:2025)
	com.thoughtworks.qdox.parser.impl.Parser.yyparse(Parser.java:2147)
	com.thoughtworks.qdox.parser.impl.Parser.parse(Parser.java:2006)
	com.thoughtworks.qdox.library.SourceLibrary.parse(SourceLibrary.java:232)
	com.thoughtworks.qdox.library.SourceLibrary.parse(SourceLibrary.java:190)
	com.thoughtworks.qdox.library.SourceLibrary.addSource(SourceLibrary.java:94)
	com.thoughtworks.qdox.library.SourceLibrary.addSource(SourceLibrary.java:89)
	com.thoughtworks.qdox.library.SortedClassLibraryBuilder.addSource(SortedClassLibraryBuilder.java:162)
	com.thoughtworks.qdox.JavaProjectBuilder.addSource(JavaProjectBuilder.java:174)
	scala.meta.internal.mtags.JavaMtags.indexRoot(JavaMtags.scala:49)
	scala.meta.internal.metals.SemanticdbDefinition$.foreachWithReturnMtags(SemanticdbDefinition.scala:99)
	scala.meta.internal.metals.Indexer.indexSourceFile(Indexer.scala:560)
	scala.meta.internal.metals.Indexer.$anonfun$reindexWorkspaceSources$3(Indexer.scala:691)
	scala.meta.internal.metals.Indexer.$anonfun$reindexWorkspaceSources$3$adapted(Indexer.scala:688)
	scala.collection.IterableOnceOps.foreach(IterableOnce.scala:630)
	scala.collection.IterableOnceOps.foreach$(IterableOnce.scala:628)
	scala.collection.AbstractIterator.foreach(Iterator.scala:1313)
	scala.meta.internal.metals.Indexer.reindexWorkspaceSources(Indexer.scala:688)
	scala.meta.internal.metals.MetalsLspService.$anonfun$onChange$2(MetalsLspService.scala:940)
	scala.runtime.java8.JFunction0$mcV$sp.apply(JFunction0$mcV$sp.scala:18)
	scala.concurrent.Future$.$anonfun$apply$1(Future.scala:691)
	scala.concurrent.impl.Promise$Transformation.run(Promise.scala:500)
	java.base/java.util.concurrent.ThreadPoolExecutor.runWorker(ThreadPoolExecutor.java:1090)
	java.base/java.util.concurrent.ThreadPoolExecutor$Worker.run(ThreadPoolExecutor.java:614)
	java.base/java.lang.Thread.run(Thread.java:1474)
```
#### Short summary: 

QDox parse error in file://<WORKSPACE>/sql-parser/src/main/java/com/sql/compiler/parser/DruidSqlParser.java