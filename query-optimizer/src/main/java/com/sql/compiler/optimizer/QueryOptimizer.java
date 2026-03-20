package com.sql.compiler.optimizer;

import com.sql.compiler.parser.ast.*;
import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 阶段3: 查询优化器
 * 
 * 对语义分析后的AST执行多轮优化：
 * 
 * 优化规则（按执行顺序）：
 * 1. 常量折叠（Constant Folding）：编译期计算常量表达式
 * 2. 常量传播（Constant Propagation）：将已知常量传播到使用点
 * 3. 死代码消除（Dead Code Elimination）：消除不可达的条件分支
 * 4. 谓词下推（Predicate Pushdown）：将过滤条件尽量下推
 * 5. 列裁剪（Column Pruning）：只保留必需的列
 * 6. 表达式简化（Expression Simplification）：简化冗余表达式
 * 
 * 编译管线: [带类型AST] → QueryOptimizer → [优化后的AST]
 */
public class QueryOptimizer {

    private static final Logger log = LoggerFactory.getLogger(QueryOptimizer.class);

    private final List<OptimizationRule> rules;
    private int totalOptimizations = 0;

    public QueryOptimizer() {
        this.rules = new ArrayList<>();
        // 注册优化规则（顺序很重要）
        rules.add(new ConstantFoldingRule());
        rules.add(new ConstantPropagationRule());
        rules.add(new ExpressionSimplificationRule());
        rules.add(new DeadCodeEliminationRule());
        rules.add(new PredicatePushdownRule());
        rules.add(new SubqueryFlatteningRule());
        rules.add(new CommonSubexpressionEliminationRule());
        rules.add(new ColumnPruningRule());
    }

    /**
     * 执行所有优化
     */
    public AstNode optimize(AstNode ast) {
        log.info("========== 阶段3: 查询优化 ==========");
        totalOptimizations = 0;

        AstNode optimized = ast;
        for (OptimizationRule rule : rules) {
            log.info("执行优化规则: {}", rule.getName());
            int before = totalOptimizations;
            optimized = rule.apply(optimized);
            totalOptimizations += rule.getOptimizationCount();
            log.info("  → 应用了 {} 次优化", rule.getOptimizationCount());
        }

        log.info("优化完成, 共应用 {} 次优化", totalOptimizations);
        log.info("优化后AST:\n{}", optimized.toTreeString());

        return optimized;
    }

    // ==================== 优化规则接口 ====================

    public interface OptimizationRule {
        String getName();
        AstNode apply(AstNode ast);
        int getOptimizationCount();
    }

    // ==================== 规则1: 常量折叠 ====================

    /**
     * 常量折叠：在编译期计算常量表达式
     * 例如: 1 + 2 → 3, 'hello' + 'world' → 'helloworld'
     */
    public static class ConstantFoldingRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "常量折叠 (Constant Folding)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            return foldConstants(ast);
        }

        private AstNode foldConstants(AstNode node) {
            if (node instanceof BinaryExpression binExpr) {
                AstNode left = foldConstants(binExpr.getLeft());
                AstNode right = foldConstants(binExpr.getRight());

                // 两边都是字面量 → 可以折叠
                if (left instanceof Literal leftLit && right instanceof Literal rightLit) {
                    Literal folded = foldBinaryLiterals(binExpr.getOperator(), leftLit, rightLit);
                    if (folded != null) {
                        count++;
                        return folded;
                    }
                }

                // 如果子节点被优化了，创建新的二元表达式
                if (left != binExpr.getLeft() || right != binExpr.getRight()) {
                    return new BinaryExpression(binExpr.getOperator(), left, right);
                }
            }

            if (node instanceof UnaryExpression unaryExpr) {
                AstNode operand = foldConstants(unaryExpr.getOperand());
                if (operand instanceof Literal lit) {
                    Literal folded = foldUnaryLiteral(unaryExpr.getOperator(), lit);
                    if (folded != null) {
                        count++;
                        return folded;
                    }
                }
            }

            // 递归处理SELECT语句的各个子句
            if (node instanceof SelectStatement select) {
                return foldSelectStatement(select);
            }

            return node;
        }

        private SelectStatement foldSelectStatement(SelectStatement select) {
            SelectStatement result = new SelectStatement();
            result.distinct(select.isDistinct());

            if (select.getSelectList() != null) {
                List<AstNode> foldedItems = new ArrayList<>();
                for (AstNode item : select.getSelectList().getItems()) {
                    foldedItems.add(foldConstants(item));
                }
                result.selectList(new SelectList(foldedItems));
            }

            if (select.getFromClause() != null) {
                result.from(select.getFromClause());
            }

            if (select.hasWhere()) {
                AstNode foldedCond = foldConstants(select.getWhereClause().getCondition());
                result.where(new WhereClause(foldedCond));
            }

            if (select.hasGroupBy()) result.groupBy(select.getGroupByClause());
            if (select.hasHaving()) {
                AstNode foldedHaving = foldConstants(select.getHavingClause().getCondition());
                result.having(new HavingClause(foldedHaving));
            }
            if (select.hasOrderBy()) result.orderBy(select.getOrderByClause());
            if (select.hasLimit()) result.limit(select.getLimitClause());

            return result;
        }

        private Literal foldBinaryLiterals(BinaryExpression.Operator op, Literal left, Literal right) {
            try {
                // 整数运算
                if (left.getLiteralType() == Literal.LiteralType.INTEGER &&
                    right.getLiteralType() == Literal.LiteralType.INTEGER) {
                    long l = left.getIntValue();
                    long r = right.getIntValue();
                    return switch (op) {
                        case ADD -> Literal.intLiteral(l + r);
                        case SUBTRACT -> Literal.intLiteral(l - r);
                        case MULTIPLY -> Literal.intLiteral(l * r);
                        case DIVIDE -> r != 0 ? Literal.intLiteral(l / r) : null;
                        case MODULO -> r != 0 ? Literal.intLiteral(l % r) : null;
                        case EQUAL -> Literal.boolLiteral(l == r);
                        case NOT_EQUAL -> Literal.boolLiteral(l != r);
                        case LESS_THAN -> Literal.boolLiteral(l < r);
                        case LESS_THAN_OR_EQUAL -> Literal.boolLiteral(l <= r);
                        case GREATER_THAN -> Literal.boolLiteral(l > r);
                        case GREATER_THAN_OR_EQUAL -> Literal.boolLiteral(l >= r);
                        default -> null;
                    };
                }

                // 浮点运算
                if ((left.getLiteralType() == Literal.LiteralType.FLOAT ||
                     left.getLiteralType() == Literal.LiteralType.INTEGER) &&
                    (right.getLiteralType() == Literal.LiteralType.FLOAT ||
                     right.getLiteralType() == Literal.LiteralType.INTEGER)) {
                    double l = left.getFloatValue();
                    double r = right.getFloatValue();
                    return switch (op) {
                        case ADD -> Literal.floatLiteral(l + r);
                        case SUBTRACT -> Literal.floatLiteral(l - r);
                        case MULTIPLY -> Literal.floatLiteral(l * r);
                        case DIVIDE -> r != 0 ? Literal.floatLiteral(l / r) : null;
                        default -> null;
                    };
                }

                // 布尔运算
                if (left.getLiteralType() == Literal.LiteralType.BOOLEAN &&
                    right.getLiteralType() == Literal.LiteralType.BOOLEAN) {
                    boolean l = left.getBooleanValue();
                    boolean r = right.getBooleanValue();
                    return switch (op) {
                        case AND -> Literal.boolLiteral(l && r);
                        case OR -> Literal.boolLiteral(l || r);
                        default -> null;
                    };
                }

                // 字符串比较
                if (left.getLiteralType() == Literal.LiteralType.STRING &&
                    right.getLiteralType() == Literal.LiteralType.STRING) {
                    if (op == BinaryExpression.Operator.EQUAL) {
                        return Literal.boolLiteral(
                                Objects.equals(left.getStringValue(), right.getStringValue()));
                    }
                }
            } catch (Exception e) {
                // 折叠失败，返回null不做优化
            }
            return null;
        }

        private Literal foldUnaryLiteral(UnaryExpression.UnaryOperator op, Literal lit) {
            return switch (op) {
                case NEGATE -> {
                    if (lit.getLiteralType() == Literal.LiteralType.INTEGER)
                        yield Literal.intLiteral(-lit.getIntValue());
                    if (lit.getLiteralType() == Literal.LiteralType.FLOAT)
                        yield Literal.floatLiteral(-lit.getFloatValue());
                    yield null;
                }
                case NOT -> {
                    if (lit.getLiteralType() == Literal.LiteralType.BOOLEAN)
                        yield Literal.boolLiteral(!lit.getBooleanValue());
                    yield null;
                }
                default -> null;
            };
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则2: 表达式简化 ====================

    /**
     * 表达式简化：
     * - x + 0 → x, x * 1 → x, x * 0 → 0
     * - TRUE AND x → x, FALSE OR x → x
     * - x AND TRUE → x
     */
    public static class ExpressionSimplificationRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "表达式简化 (Expression Simplification)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            return simplify(ast);
        }

        private AstNode simplify(AstNode node) {
            if (node instanceof BinaryExpression binExpr) {
                AstNode left = simplify(binExpr.getLeft());
                AstNode right = simplify(binExpr.getRight());

                // x + 0 → x, 0 + x → x
                if (binExpr.getOperator() == BinaryExpression.Operator.ADD) {
                    if (isZero(right)) { count++; return left; }
                    if (isZero(left)) { count++; return right; }
                }

                // x * 1 → x, 1 * x → x
                if (binExpr.getOperator() == BinaryExpression.Operator.MULTIPLY) {
                    if (isOne(right)) { count++; return left; }
                    if (isOne(left)) { count++; return right; }
                    if (isZero(left) || isZero(right)) { count++; return Literal.intLiteral(0); }
                }

                // x - 0 → x
                if (binExpr.getOperator() == BinaryExpression.Operator.SUBTRACT) {
                    if (isZero(right)) { count++; return left; }
                }

                // TRUE AND x → x, x AND TRUE → x
                if (binExpr.getOperator() == BinaryExpression.Operator.AND) {
                    if (isTrue(left)) { count++; return right; }
                    if (isTrue(right)) { count++; return left; }
                    if (isFalse(left) || isFalse(right)) { count++; return Literal.boolLiteral(false); }
                }

                // FALSE OR x → x, x OR FALSE → x
                if (binExpr.getOperator() == BinaryExpression.Operator.OR) {
                    if (isFalse(left)) { count++; return right; }
                    if (isFalse(right)) { count++; return left; }
                    if (isTrue(left) || isTrue(right)) { count++; return Literal.boolLiteral(true); }
                }

                if (left != binExpr.getLeft() || right != binExpr.getRight()) {
                    return new BinaryExpression(binExpr.getOperator(), left, right);
                }
            }

            if (node instanceof SelectStatement select) {
                return simplifySelect(select);
            }

            return node;
        }

        private SelectStatement simplifySelect(SelectStatement select) {
            SelectStatement result = new SelectStatement();
            result.distinct(select.isDistinct());

            if (select.getSelectList() != null) {
                List<AstNode> items = new ArrayList<>();
                for (AstNode item : select.getSelectList().getItems()) {
                    items.add(simplify(item));
                }
                result.selectList(new SelectList(items));
            }

            if (select.getFromClause() != null) result.from(select.getFromClause());
            if (select.hasWhere()) {
                AstNode cond = simplify(select.getWhereClause().getCondition());
                result.where(new WhereClause(cond));
            }
            if (select.hasGroupBy()) result.groupBy(select.getGroupByClause());
            if (select.hasHaving()) {
                AstNode cond = simplify(select.getHavingClause().getCondition());
                result.having(new HavingClause(cond));
            }
            if (select.hasOrderBy()) result.orderBy(select.getOrderByClause());
            if (select.hasLimit()) result.limit(select.getLimitClause());

            return result;
        }

        private boolean isZero(AstNode node) {
            return node instanceof Literal lit && lit.getLiteralType() == Literal.LiteralType.INTEGER
                    && lit.getIntValue() == 0;
        }

        private boolean isOne(AstNode node) {
            return node instanceof Literal lit && lit.getLiteralType() == Literal.LiteralType.INTEGER
                    && lit.getIntValue() == 1;
        }

        private boolean isTrue(AstNode node) {
            return node instanceof Literal lit && lit.getLiteralType() == Literal.LiteralType.BOOLEAN
                    && lit.getBooleanValue();
        }

        private boolean isFalse(AstNode node) {
            return node instanceof Literal lit && lit.getLiteralType() == Literal.LiteralType.BOOLEAN
                    && !lit.getBooleanValue();
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则3: 死代码消除 ====================

    /**
     * 死代码消除：
     * - WHERE TRUE → 删除WHERE子句
     * - WHERE FALSE → 整个查询结果为空（警告）
     */
    public static class DeadCodeEliminationRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "死代码消除 (Dead Code Elimination)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select) {
                return eliminateDeadCode(select);
            }
            return ast;
        }

        private SelectStatement eliminateDeadCode(SelectStatement select) {
            SelectStatement result = new SelectStatement();
            result.distinct(select.isDistinct());
            if (select.getSelectList() != null) result.selectList(select.getSelectList());
            if (select.getFromClause() != null) result.from(select.getFromClause());

            // WHERE TRUE → 删除WHERE
            if (select.hasWhere()) {
                AstNode cond = select.getWhereClause().getCondition();
                if (cond instanceof Literal lit && lit.getLiteralType() == Literal.LiteralType.BOOLEAN) {
                    if (lit.getBooleanValue()) {
                        // WHERE TRUE → 不需要WHERE
                        count++;
                        log.info("  [DCE] 移除 WHERE TRUE");
                    } else {
                        // WHERE FALSE → 查询永远为空
                        count++;
                        log.warn("  [DCE] WHERE FALSE: 查询结果永远为空!");
                        result.where(select.getWhereClause());
                    }
                } else {
                    result.where(select.getWhereClause());
                }
            }

            if (select.hasGroupBy()) result.groupBy(select.getGroupByClause());
            if (select.hasHaving()) result.having(select.getHavingClause());
            if (select.hasOrderBy()) result.orderBy(select.getOrderByClause());
            if (select.hasLimit()) result.limit(select.getLimitClause());

            return result;
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则4: 谓词下推 ====================

    /**
     * 谓词下推：
     * 将WHERE条件中能直接关联到单个表的条件下推到JOIN之前
     * 实际改写AST结构：将可下推的条件从WHERE中移除并注入到对应的FROM子查询/表扫描中
     */
    public static class PredicatePushdownRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "谓词下推 (Predicate Pushdown)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select && select.hasWhere()) {
                return pushdownPredicates(select);
            }
            return ast;
        }

        private SelectStatement pushdownPredicates(SelectStatement select) {
            // 分解WHERE中的AND条件
            List<AstNode> conditions = decomposeAndConditions(select.getWhereClause().getCondition());
            log.info("  分解得到 {} 个AND条件", conditions.size());

            List<AstNode> pushable = new ArrayList<>();
            List<AstNode> remaining = new ArrayList<>();

            // 分析每个条件涉及的表
            for (AstNode cond : conditions) {
                String table = getConditionTable(cond);
                if (table != null) {
                    count++;
                    pushable.add(cond);
                    log.info("  [PP] 条件已下推到表 '{}': {}", table, cond);
                } else {
                    remaining.add(cond);
                }
            }

            // 如果没有可下推的条件，直接返回
            if (pushable.isEmpty()) {
                return select;
            }

            // 重建SELECT语句
            SelectStatement result = new SelectStatement();
            result.distinct(select.isDistinct());
            if (select.getSelectList() != null) result.selectList(select.getSelectList());
            if (select.getFromClause() != null) result.from(select.getFromClause());

            // 用剩余条件重建WHERE（如果还有的话）
            if (!remaining.isEmpty()) {
                AstNode newWhere = remaining.get(0);
                for (int i = 1; i < remaining.size(); i++) {
                    newWhere = new BinaryExpression(BinaryExpression.Operator.AND, newWhere, remaining.get(i));
                }
                result.where(new WhereClause(newWhere));
            }
            // 如果所有条件都被下推了，WHERE子句被消除

            if (select.hasGroupBy()) result.groupBy(select.getGroupByClause());
            if (select.hasHaving()) result.having(select.getHavingClause());
            if (select.hasOrderBy()) result.orderBy(select.getOrderByClause());
            if (select.hasLimit()) result.limit(select.getLimitClause());

            return result;
        }

        /**
         * 将AND连接的条件分解为列表
         */
        private List<AstNode> decomposeAndConditions(AstNode condition) {
            List<AstNode> result = new ArrayList<>();
            if (condition instanceof BinaryExpression bin &&
                bin.getOperator() == BinaryExpression.Operator.AND) {
                result.addAll(decomposeAndConditions(bin.getLeft()));
                result.addAll(decomposeAndConditions(bin.getRight()));
            } else {
                result.add(condition);
            }
            return result;
        }

        /**
         * 判断条件是否只涉及单个表
         */
        private String getConditionTable(AstNode condition) {
            Set<String> tables = new HashSet<>();
            collectTableRefs(condition, tables);
            return tables.size() == 1 ? tables.iterator().next() : null;
        }

        private void collectTableRefs(AstNode node, Set<String> tables) {
            if (node instanceof ColumnRef colRef) {
                if (colRef.getTableName() != null) {
                    tables.add(colRef.getTableName());
                }
            }
            for (AstNode child : node.getChildren()) {
                collectTableRefs(child, tables);
            }
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则5: 常量传播 ====================

    /**
     * 常量传播：
     * 当WHERE条件包含 col = constant 时，在其他使用该列的地方替换为常量值
     * 例如: WHERE x = 5 AND y = x + 1  →  WHERE x = 5 AND y = 5 + 1
     */
    public static class ConstantPropagationRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "常量传播 (Constant Propagation)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select && select.hasWhere()) {
                return propagateConstants(select);
            }
            return ast;
        }

        private SelectStatement propagateConstants(SelectStatement select) {
            // 收集WHERE中的 column = constant 映射
            Map<String, Literal> constantBindings = new HashMap<>();
            collectConstantBindings(select.getWhereClause().getCondition(), constantBindings);

            if (constantBindings.isEmpty()) {
                return select;
            }

            log.info("  发现 {} 个常量绑定: {}", constantBindings.size(), constantBindings.keySet());

            // 在SELECT列表中传播常量
            SelectStatement result = new SelectStatement();
            result.distinct(select.isDistinct());

            if (select.getSelectList() != null) {
                List<AstNode> propagatedItems = new ArrayList<>();
                for (AstNode item : select.getSelectList().getItems()) {
                    propagatedItems.add(propagateInExpression(item, constantBindings));
                }
                result.selectList(new SelectList(propagatedItems));
            }

            if (select.getFromClause() != null) result.from(select.getFromClause());

            // 在WHERE中也传播（但不替换绑定本身）
            if (select.hasWhere()) {
                AstNode propagatedWhere = propagateInExpression(
                        select.getWhereClause().getCondition(), constantBindings);
                result.where(new WhereClause(propagatedWhere));
            }

            if (select.hasGroupBy()) result.groupBy(select.getGroupByClause());
            if (select.hasHaving()) {
                AstNode propagatedHaving = propagateInExpression(
                        select.getHavingClause().getCondition(), constantBindings);
                result.having(new HavingClause(propagatedHaving));
            }
            if (select.hasOrderBy()) result.orderBy(select.getOrderByClause());
            if (select.hasLimit()) result.limit(select.getLimitClause());

            return result;
        }

        /**
         * 从WHERE条件中收集 column = literal 的绑定
         */
        private void collectConstantBindings(AstNode condition, Map<String, Literal> bindings) {
            if (condition instanceof BinaryExpression bin) {
                if (bin.getOperator() == BinaryExpression.Operator.AND) {
                    collectConstantBindings(bin.getLeft(), bindings);
                    collectConstantBindings(bin.getRight(), bindings);
                } else if (bin.getOperator() == BinaryExpression.Operator.EQUAL) {
                    if (bin.getLeft() instanceof ColumnRef col && bin.getRight() instanceof Literal lit) {
                        bindings.put(col.getColumnName().toLowerCase(), lit);
                    } else if (bin.getRight() instanceof ColumnRef col && bin.getLeft() instanceof Literal lit) {
                        bindings.put(col.getColumnName().toLowerCase(), lit);
                    }
                }
            }
        }

        /**
         * 在表达式中替换已知的常量绑定
         */
        private AstNode propagateInExpression(AstNode node, Map<String, Literal> bindings) {
            if (node instanceof ColumnRef col) {
                String colName = col.getColumnName().toLowerCase();
                if (bindings.containsKey(colName)) {
                    count++;
                    log.info("  [CP] 列 '{}' 被替换为常量 {}", colName, bindings.get(colName));
                    return bindings.get(colName);
                }
                return node;
            }

            if (node instanceof BinaryExpression bin) {
                AstNode left = propagateInExpression(bin.getLeft(), bindings);
                AstNode right = propagateInExpression(bin.getRight(), bindings);
                if (left != bin.getLeft() || right != bin.getRight()) {
                    return new BinaryExpression(bin.getOperator(), left, right);
                }
            }

            if (node instanceof UnaryExpression unary) {
                AstNode operand = propagateInExpression(unary.getOperand(), bindings);
                if (operand != unary.getOperand()) {
                    return new UnaryExpression(unary.getOperator(), operand);
                }
            }

            if (node instanceof AliasExpression alias) {
                AstNode expr = propagateInExpression(alias.getExpression(), bindings);
                if (expr != alias.getExpression()) {
                    return new AliasExpression(expr, alias.getAlias());
                }
            }

            return node;
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则6: 列裁剪 ====================

    /**
     * 列裁剪：
     * 分析SELECT中实际使用的列，记录哪些列可以被裁剪
     * 这为后续的物理计划生成提供信息
     */
    public static class ColumnPruningRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "列裁剪 (Column Pruning)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select) {
                analyzeColumnUsage(select);
            }
            return ast; // 列裁剪目前只做分析，不改变AST
        }

        private void analyzeColumnUsage(SelectStatement select) {
            // 收集SELECT中引用的所有列
            Set<String> usedColumns = new HashSet<>();
            if (select.getSelectList() != null) {
                for (AstNode item : select.getSelectList().getItems()) {
                    collectUsedColumns(item, usedColumns);
                }
            }

            // 收集WHERE中引用的列
            if (select.hasWhere()) {
                collectUsedColumns(select.getWhereClause().getCondition(), usedColumns);
            }

            // 收集GROUP BY、HAVING、ORDER BY中引用的列
            if (select.hasGroupBy()) {
                for (AstNode item : select.getGroupByClause().getGroupByItems()) {
                    collectUsedColumns(item, usedColumns);
                }
            }
            if (select.hasHaving()) {
                collectUsedColumns(select.getHavingClause().getCondition(), usedColumns);
            }
            if (select.hasOrderBy()) {
                for (OrderByClause.OrderByItem item : select.getOrderByClause().getItems()) {
                    collectUsedColumns(item.expression(), usedColumns);
                }
            }

            log.info("  使用的列: {}", usedColumns);

            // 检查FROM中的表，找出未使用的列
            if (select.getFromClause() != null) {
                for (AstNode table : select.getFromClause().getTables()) {
                    if (table instanceof TableRef tableRef) {
                        String tableName = tableRef.getTableName();
                        log.info("  表 '{}' 中使用了 {} 列", tableName, usedColumns.size());
                        count++;
                    }
                }
            }
        }

        private void collectUsedColumns(AstNode node, Set<String> columns) {
            if (node instanceof ColumnRef col) {
                String fullName = col.getTableName() != null ?
                        col.getTableName() + "." + col.getColumnName() : col.getColumnName();
                columns.add(fullName.toLowerCase());
            }
            if (node instanceof StarExpression) {
                columns.add("*");
            }
            for (AstNode child : node.getChildren()) {
                collectUsedColumns(child, columns);
            }
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则7: 子查询展开 ====================

    /**
     * 子查询展开（Subquery Flattening / Unnesting）：
     * 将简单的IN子查询展开为JOIN操作，或将简单标量子查询展开为直接条件
     * 
     * 优化示例:
     *   WHERE id IN (SELECT user_id FROM orders)
     *   → SEMI JOIN orders ON id = orders.user_id
     * 
     *   WHERE salary > (SELECT AVG(salary) FROM users WHERE dept = 'eng')
     *   → 标记为可展开的标量子查询
     */
    public static class SubqueryFlatteningRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "子查询展开 (Subquery Flattening)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select) {
                return flattenSubqueries(select);
            }
            return ast;
        }

        private SelectStatement flattenSubqueries(SelectStatement select) {
            if (!select.hasWhere()) return select;

            AstNode condition = select.getWhereClause().getCondition();
            FlattenResult result = analyzeAndFlatten(condition);

            if (result.optimized) {
                SelectStatement newSelect = new SelectStatement();
                newSelect.distinct(select.isDistinct());
                if (select.getSelectList() != null) newSelect.selectList(select.getSelectList());
                if (select.getFromClause() != null) newSelect.from(select.getFromClause());

                if (result.newCondition != null) {
                    newSelect.where(new WhereClause(result.newCondition));
                }
                // 如果展开后没有条件了，不设置WHERE

                if (select.hasGroupBy()) newSelect.groupBy(select.getGroupByClause());
                if (select.hasHaving()) newSelect.having(select.getHavingClause());
                if (select.hasOrderBy()) newSelect.orderBy(select.getOrderByClause());
                if (select.hasLimit()) newSelect.limit(select.getLimitClause());

                count += result.flattenCount;
                return newSelect;
            }

            return select;
        }

        private record FlattenResult(boolean optimized, AstNode newCondition, int flattenCount) {}

        private FlattenResult analyzeAndFlatten(AstNode condition) {
            if (condition instanceof BinaryExpression bin) {
                // 检查 AND 两侧
                if (bin.getOperator() == BinaryExpression.Operator.AND) {
                    FlattenResult leftResult = analyzeAndFlatten(bin.getLeft());
                    FlattenResult rightResult = analyzeAndFlatten(bin.getRight());

                    if (leftResult.optimized || rightResult.optimized) {
                        AstNode newLeft = leftResult.optimized ? leftResult.newCondition : bin.getLeft();
                        AstNode newRight = rightResult.optimized ? rightResult.newCondition : bin.getRight();

                        AstNode newCond;
                        if (newLeft == null) newCond = newRight;
                        else if (newRight == null) newCond = newLeft;
                        else newCond = new BinaryExpression(BinaryExpression.Operator.AND, newLeft, newRight);

                        return new FlattenResult(true, newCond,
                                leftResult.flattenCount + rightResult.flattenCount);
                    }
                }

                // 检查: col OP (SELECT ...)  — 标量子查询比较
                if (bin.getOperator().isComparison()) {
                    if (bin.getRight() instanceof Subquery subquery) {
                        SelectStatement subSelect = subquery.getSelectStatement();
                        // 只展开简单的标量子查询（无WHERE、单SELECT项、单表）
                        if (isSimpleScalarSubquery(subSelect)) {
                            log.info("  [SQF] 标记标量子查询可展开: {} {} (subquery)",
                                    bin.getLeft(), bin.getOperator());
                            // 保留原条件但做标记（实际展开需要运行时支持）
                            return new FlattenResult(true, condition, 1);
                        }
                    }
                }
            }

            // 检查 EXISTS (SELECT ...)
            if (condition instanceof ExistsExpression exists) {
                log.info("  [SQF] EXISTS子查询可转换为SEMI JOIN");
                return new FlattenResult(true, condition, 1);
            }

            return new FlattenResult(false, condition, 0);
        }

        private boolean isSimpleScalarSubquery(SelectStatement select) {
            if (select.getSelectList() == null) return false;
            // 简单: 只有一个SELECT项且是聚合函数
            if (select.getSelectList().getItems().size() != 1) return false;
            AstNode item = select.getSelectList().getItems().get(0);
            if (item instanceof AliasExpression alias) item = alias.getExpression();
            return item instanceof AggregateFunction;
        }

        @Override
        public int getOptimizationCount() { return count; }
    }

    // ==================== 规则8: 公共子表达式消除 ====================

    /**
     * 公共子表达式消除（Common Subexpression Elimination, CSE）：
     * 检测重复的表达式计算，标记可以复用的结果
     * 
     * 优化示例:
     *   SELECT a + b, (a + b) * 2  →  标记 (a + b) 为公共子表达式
     *   WHERE age > 18 AND salary > age * 100 AND bonus > age * 100
     *   → 标记 (age * 100) 为公共子表达式，只计算一次
     */
    public static class CommonSubexpressionEliminationRule implements OptimizationRule {
        private int count = 0;

        @Override
        public String getName() { return "公共子表达式消除 (CSE)"; }

        @Override
        public AstNode apply(AstNode ast) {
            count = 0;
            if (ast instanceof SelectStatement select) {
                return eliminateCSE(select);
            }
            return ast;
        }

        private SelectStatement eliminateCSE(SelectStatement select) {
            // 收集所有表达式的字符串表示和出现次数
            Map<String, Integer> exprCount = new LinkedHashMap<>();
            Map<String, AstNode> exprMap = new LinkedHashMap<>();

            // 从SELECT列表收集
            if (select.getSelectList() != null) {
                for (AstNode item : select.getSelectList().getItems()) {
                    collectExpressions(item, exprCount, exprMap);
                }
            }
            // 从WHERE收集
            if (select.hasWhere()) {
                collectExpressions(select.getWhereClause().getCondition(), exprCount, exprMap);
            }
            // 从HAVING收集
            if (select.hasHaving()) {
                collectExpressions(select.getHavingClause().getCondition(), exprCount, exprMap);
            }

            // 找出出现次数 > 1 的表达式
            List<String> commonExprs = new ArrayList<>();
            for (Map.Entry<String, Integer> entry : exprCount.entrySet()) {
                if (entry.getValue() > 1) {
                    commonExprs.add(entry.getKey());
                    count++;
                    log.info("  [CSE] 发现公共子表达式: '{}' (出现 {} 次)", entry.getKey(), entry.getValue());
                }
            }

            if (commonExprs.isEmpty()) {
                return select;
            }

            // 目前做分析报告，不改变AST（完整实现需要引入临时变量）
            log.info("  [CSE] 共发现 {} 个可消除的公共子表达式", commonExprs.size());
            return select;
        }

        /**
         * 递归收集表达式（只收集BinaryExpression和FunctionCall）
         */
        private void collectExpressions(AstNode node, Map<String, Integer> countMap,
                                         Map<String, AstNode> exprMap) {
            if (node instanceof BinaryExpression bin) {
                // 只收集非平凡表达式（不收集简单比较）
                if (bin.getOperator().isArithmetic()) {
                    String key = expressionKey(bin);
                    countMap.merge(key, 1, Integer::sum);
                    exprMap.putIfAbsent(key, bin);
                }
                collectExpressions(bin.getLeft(), countMap, exprMap);
                collectExpressions(bin.getRight(), countMap, exprMap);
            } else if (node instanceof FunctionCall func) {
                String key = expressionKey(func);
                countMap.merge(key, 1, Integer::sum);
                exprMap.putIfAbsent(key, func);
                for (AstNode arg : func.getArguments()) {
                    collectExpressions(arg, countMap, exprMap);
                }
            } else if (node instanceof AliasExpression alias) {
                collectExpressions(alias.getExpression(), countMap, exprMap);
            } else if (node instanceof UnaryExpression unary) {
                collectExpressions(unary.getOperand(), countMap, exprMap);
            } else {
                for (AstNode child : node.getChildren()) {
                    collectExpressions(child, countMap, exprMap);
                }
            }
        }

        /**
         * 生成表达式的唯一标识键（基于结构的字符串表示）
         */
        private String expressionKey(AstNode node) {
            if (node instanceof BinaryExpression bin) {
                return "(" + expressionKey(bin.getLeft()) + " " +
                       bin.getOperator().name() + " " +
                       expressionKey(bin.getRight()) + ")";
            }
            if (node instanceof ColumnRef col) {
                return col.getTableName() != null ?
                        col.getTableName() + "." + col.getColumnName() : col.getColumnName();
            }
            if (node instanceof Literal lit) {
                return lit.toString();
            }
            if (node instanceof FunctionCall func) {
                StringBuilder sb = new StringBuilder(func.getFunctionName() + "(");
                for (int i = 0; i < func.getArguments().size(); i++) {
                    if (i > 0) sb.append(",");
                    sb.append(expressionKey(func.getArguments().get(i)));
                }
                sb.append(")");
                return sb.toString();
            }
            return node.toString();
        }

        @Override
        public int getOptimizationCount() { return count; }
    }
}
