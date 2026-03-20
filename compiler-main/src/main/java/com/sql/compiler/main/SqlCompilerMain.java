package com.sql.compiler.main;

import com.sql.compiler.parser.DruidSqlParser;
import com.sql.compiler.parser.CalciteSqlParser;
import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.DataType;
import com.sql.compiler.semantic.SemanticAnalyzer;
import com.sql.compiler.semantic.SemanticErrors;
import com.sql.compiler.semantic.SymbolTable;
import com.sql.compiler.optimizer.QueryOptimizer;
import com.sql.compiler.codegen.LLVMCodeGenerator;
import com.sql.compiler.execution.JITExecutionEngine;

import org.bytedeco.llvm.LLVM.LLVMModuleRef;
import org.apache.calcite.sql.type.SqlTypeName;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * SQL-to-Machine-Code 多阶段编译器 主入口
 * 
 * ┌─────────────────────────────────────────────────────────────────────────┐
 * │                    SQL-to-Machine-Code Compiler Pipeline               │
 * │                                                                        │
 * │  ┌──────────┐   ┌──────────┐   ┌──────────┐   ┌──────────┐   ┌──────┐│
 * │  │  Stage 1  │──▶│  Stage 2  │──▶│  Stage 3  │──▶│  Stage 4  │──▶│  S5  ││
 * │  │ SQL Parse │   │ Semantic  │   │ Optimize  │   │ LLVM IR   │   │ JIT  ││
 * │  │ (Druid/   │   │ Analysis  │   │ (Calcite  │   │ Generate  │   │ Exec ││
 * │  │  Calcite) │   │           │   │  Rules)   │   │           │   │      ││
 * │  └──────────┘   └──────────┘   └──────────┘   └──────────┘   └──────┘│
 * │                                                                        │
 * │  SQL String ──▶ AST ──▶ Typed AST ──▶ Optimized AST ──▶ LLVM IR ──▶ MC│
 * └─────────────────────────────────────────────────────────────────────────┘
 */
public class SqlCompilerMain {

    private static final Logger log = LoggerFactory.getLogger(SqlCompilerMain.class);

    // 编译管线各阶段
    private final DruidSqlParser druidParser;
    private final CalciteSqlParser calciteParser;
    private final SymbolTable symbolTable;
    private final SemanticAnalyzer semanticAnalyzer;
    private final QueryOptimizer queryOptimizer;

    public SqlCompilerMain() {
        this.druidParser = new DruidSqlParser();
        this.calciteParser = new CalciteSqlParser();
        this.symbolTable = new SymbolTable();
        this.semanticAnalyzer = new SemanticAnalyzer(symbolTable);
        this.queryOptimizer = new QueryOptimizer();
    }

    /**
     * 注册表结构（编译前必须设置元数据）
     */
    public void registerTable(String tableName, Map<String, DataType> columns, List<String> primaryKeys) {
        symbolTable.registerTable(tableName, columns, primaryKeys);

        // 同时注册到Calcite（类型映射）
        Map<String, SqlTypeName> calciteColumns = new HashMap<>();
        for (Map.Entry<String, DataType> entry : columns.entrySet()) {
            calciteColumns.put(entry.getKey(), mapToCalciteType(entry.getValue()));
        }
        calciteParser.registerTable(tableName, calciteColumns);
    }

    /**
     * 完整编译管线：SQL → 机器码执行
     */
    public CompilationResult compile(String sql) {
        log.info("╔══════════════════════════════════════════════════════════╗");
        log.info("║     SQL-to-Machine-Code 多阶段编译器                      ║");
        log.info("╠══════════════════════════════════════════════════════════╣");
        log.info("║ 输入SQL: {}", sql);
        log.info("╚══════════════════════════════════════════════════════════╝");
        log.info("");

        CompilationResult result = new CompilationResult(sql);

        try {
            // ====== 阶段1: SQL解析 (Druid) ======
            log.info(">>> 阶段1/5: SQL解析...");
            AstNode ast = druidParser.parse(sql);
            result.setAst(ast);
            result.setAstTree(ast.toTreeString());
            log.info("");

            // ====== 阶段2: 语义分析 ======
            log.info(">>> 阶段2/5: 语义分析...");
            SemanticErrors errors = semanticAnalyzer.analyze(ast);
            result.setSemanticErrors(errors);

            if (errors.hasErrors()) {
                log.error("语义分析失败, 终止编译");
                result.setSuccess(false);
                result.setErrorMessage("语义分析错误: " + errors.getErrors());
                return result;
            }
            log.info("");

            // ====== 阶段3: 查询优化 ======
            log.info(">>> 阶段3/5: 查询优化...");
            AstNode optimizedAst = queryOptimizer.optimize(ast);
            result.setOptimizedAst(optimizedAst);
            result.setOptimizedAstTree(optimizedAst.toTreeString());
            log.info("");

            // ====== 阶段4: LLVM IR生成 ======
            log.info(">>> 阶段4/5: LLVM IR生成...");
            LLVMCodeGenerator codeGen = new LLVMCodeGenerator(symbolTable);
            LLVMModuleRef module = codeGen.generateIR(optimizedAst);
            String irCode = codeGen.getIRString();
            result.setLlvmIR(irCode);
            log.info("生成的LLVM IR:\n{}", irCode);
            log.info("");

            // ====== 阶段5: LLVM编译优化 + JIT执行 ======
            log.info(">>> 阶段5/5: LLVM JIT编译与执行...");
            JITExecutionEngine jitEngine = new JITExecutionEngine();

            // 列出生成的函数
            List<String> functions = jitEngine.listFunctions(module);
            log.info("生成的函数: {}", functions);

            if (!functions.isEmpty()) {
                JITExecutionEngine.ExecutionResult execResult =
                        jitEngine.compileAndExecute(module, functions.get(0));
                result.setExecutionResult(execResult);
                result.setSuccess(execResult.success());
                log.info("");

                log.info("优化后LLVM IR:\n{}", execResult.irAfterOpt());
            } else {
                result.setSuccess(true);
                log.info("没有可执行的函数（可能是DDL语句）");
            }

            // 注意: module的所有权已转移给ExecutionEngine，不要再手动dispose
            // codeGen.dispose(); // 不要调用

        } catch (Exception e) {
            log.error("编译失败", e);
            result.setSuccess(false);
            result.setErrorMessage(e.getMessage());
        }

        // 打印编译总结
        printSummary(result);

        return result;
    }

    /**
     * 打印编译总结
     */
    private void printSummary(CompilationResult result) {
        log.info("");
        log.info("╔══════════════════════════════════════════════════════════╗");
        log.info("║                    编译总结                               ║");
        log.info("╠══════════════════════════════════════════════════════════╣");
        log.info("║ SQL: {}", result.getSql());
        log.info("║ 编译状态: {}", result.isSuccess() ? "✓ 成功" : "✗ 失败");

        if (result.getAstTree() != null) {
            log.info("║ AST节点数: 已生成");
        }
        if (result.getOptimizedAstTree() != null) {
            log.info("║ 优化: 已完成");
        }
        if (result.getLlvmIR() != null) {
            log.info("║ LLVM IR: 已生成 ({} 字符)", result.getLlvmIR().length());
        }
        if (result.getExecutionResult() != null) {
            log.info("║ 执行结果: {}", result.getExecutionResult().returnValue());
            log.info("║ 执行时间: {}ms", String.format("%.2f", result.getExecutionResult().executionTimeMs()));
            if (result.getExecutionResult().optimizationStats() != null) {
                var stats = result.getExecutionResult().optimizationStats();
                log.info("║ 优化统计: IR {} → {} 字符 (缩减 {:.1f}%)",
                        stats.irSizeBefore(), stats.irSizeAfter(), stats.compressionRatio());
                log.info("║ 优化耗时: {}ms, JIT编译: {}ms",
                        String.format("%.2f", stats.optimizationTimeMs()),
                        String.format("%.2f", stats.jitCompileTimeMs()));
            }
        }

        log.info("╚══════════════════════════════════════════════════════════╝");
    }

    private SqlTypeName mapToCalciteType(DataType dataType) {
        return switch (dataType.getKind()) {
            case INT8, INT16 -> SqlTypeName.SMALLINT;
            case INT32 -> SqlTypeName.INTEGER;
            case INT64 -> SqlTypeName.BIGINT;
            case FLOAT32 -> SqlTypeName.FLOAT;
            case FLOAT64 -> SqlTypeName.DOUBLE;
            case DECIMAL -> SqlTypeName.DECIMAL;
            case VARCHAR, TEXT -> SqlTypeName.VARCHAR;
            case CHAR -> SqlTypeName.CHAR;
            case BOOLEAN -> SqlTypeName.BOOLEAN;
            case DATE -> SqlTypeName.DATE;
            case TIMESTAMP -> SqlTypeName.TIMESTAMP;
            default -> SqlTypeName.VARCHAR;
        };
    }

    // ==================== MAIN方法 ====================

    public static void main(String[] args) {
        SqlCompilerMain compiler = new SqlCompilerMain();

        // 注册表结构
        compiler.registerTable("users", Map.of(
                "id", DataType.int64(),
                "name", DataType.varchar(100),
                "age", DataType.int32(),
                "email", DataType.varchar(200),
                "salary", DataType.float64(),
                "active", DataType.bool(),
                "department", DataType.varchar(50)
        ), List.of("id"));

        compiler.registerTable("orders", Map.of(
                "id", DataType.int64(),
                "user_id", DataType.int64(),
                "amount", DataType.float64(),
                "status", DataType.varchar(20),
                "created_at", new DataType(DataType.TypeKind.TIMESTAMP)
        ), List.of("id"));

        compiler.registerTable("products", Map.of(
                "id", DataType.int64(),
                "name", DataType.varchar(100),
                "price", DataType.float64(),
                "stock", DataType.int32(),
                "category", DataType.varchar(50)
        ), List.of("id"));

        log.info("=".repeat(80));
        log.info("  SQL-to-Machine-Code 多阶段编译器演示 v3.0");
        log.info("  阶段: SQL → Druid/Calcite AST → 语义分析 → 优化 → LLVM IR → JIT执行");
        log.info("  v2.0: CASE WHEN | CAST | 窗口函数 | UNION | 常量传播 | 列裁剪");
        log.info("  v3.0: DDL(CREATE/DROP/ALTER TABLE) | CTE(WITH) | EXISTS | LIKE IR");
        log.info("        子查询展开 | 公共子表达式消除(CSE) | DISTINCT去重 | 聚合增强");
        log.info("=".repeat(80));
        log.info("");

        // ==================== 测试用例 ====================

        // 测试1: 简单查询 + 常量折叠
        log.info("【测试1】简单查询 + 常量折叠:");
        compiler.compile(
                "SELECT id, name, age + 10, salary * 1 + 0 FROM users WHERE age > 18 AND active = TRUE LIMIT 100"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试2: JOIN查询
        log.info("【测试2】JOIN查询:");
        compiler.compile(
                "SELECT u.name, o.amount FROM users u INNER JOIN orders o ON u.id = o.user_id WHERE o.amount > 100"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试3: 聚合查询
        log.info("【测试3】聚合查询:");
        compiler.compile(
                "SELECT status, COUNT(*) AS cnt, SUM(amount) AS total FROM orders GROUP BY status HAVING COUNT(*) > 5"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试4: 复杂表达式 + 常量折叠
        log.info("【测试4】复杂表达式 + 常量折叠:");
        compiler.compile(
                "SELECT id, name, (10 + 20) * 3 AS computed, salary FROM users WHERE age >= 18 AND age <= 65 ORDER BY salary DESC LIMIT 50"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试5: 子查询
        log.info("【测试5】嵌套子查询:");
        compiler.compile(
                "SELECT name, salary FROM users WHERE salary > (SELECT AVG(salary) FROM users)"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // ===== 新增测试用例 =====

        // 测试6: CASE WHEN表达式
        log.info("【测试6】CASE WHEN表达式:");
        compiler.compile(
                "SELECT name, salary, " +
                "CASE WHEN salary > 10000 THEN 'high' " +
                "     WHEN salary > 5000 THEN 'medium' " +
                "     ELSE 'low' END AS salary_level " +
                "FROM users WHERE active = TRUE"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试7: CAST类型转换
        log.info("【测试7】CAST类型转换:");
        compiler.compile(
                "SELECT name, CAST(salary AS INTEGER) AS int_salary, CAST(age AS DOUBLE) AS float_age FROM users WHERE age > 20"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试8: UNION查询
        log.info("【测试8】UNION复合查询:");
        compiler.compile(
                "SELECT name, salary FROM users WHERE department = 'Engineering' " +
                "UNION ALL " +
                "SELECT name, salary FROM users WHERE department = 'Marketing'"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试9: 常量传播优化
        log.info("【测试9】常量传播优化:");
        compiler.compile(
                "SELECT id, name, age + 5 AS age_plus FROM users WHERE age = 25 AND salary > 3000"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试10: 综合复杂查询
        log.info("【测试10】综合复杂查询 (CASE + 聚合 + HAVING + ORDER BY):");
        compiler.compile(
                "SELECT department, " +
                "COUNT(*) AS emp_count, " +
                "SUM(salary) AS total_salary, " +
                "CASE WHEN COUNT(*) > 10 THEN 'large' ELSE 'small' END AS dept_size " +
                "FROM users WHERE active = TRUE " +
                "GROUP BY department " +
                "HAVING COUNT(*) > 2 " +
                "ORDER BY total_salary DESC " +
                "LIMIT 20"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // ===== v3.0 新增测试用例 =====

        // 测试11: CREATE TABLE DDL
        log.info("【测试11】CREATE TABLE DDL语句:");
        compiler.compile(
                "CREATE TABLE IF NOT EXISTS departments (" +
                "  id BIGINT AUTO_INCREMENT PRIMARY KEY," +
                "  name VARCHAR(100) NOT NULL," +
                "  manager_id BIGINT," +
                "  budget DECIMAL(15,2) DEFAULT 0," +
                "  created_at TIMESTAMP" +
                ")"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试12: EXISTS子查询
        log.info("【测试12】EXISTS子查询:");
        compiler.compile(
                "SELECT u.name, u.salary FROM users u " +
                "WHERE EXISTS (SELECT 1 FROM orders o WHERE o.user_id = u.id AND o.amount > 500)"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试13: CTE (WITH子句)
        log.info("【测试13】CTE (WITH子句):");
        compiler.compile(
                "WITH high_earners AS (" +
                "  SELECT name, salary, department FROM users WHERE salary > 8000" +
                ") " +
                "SELECT name, salary FROM high_earners WHERE department = 'Engineering'"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试14: DISTINCT + LIKE + 公共子表达式
        log.info("【测试14】DISTINCT + LIKE + 公共子表达式:");
        compiler.compile(
                "SELECT DISTINCT department, age * 2 AS double_age, age * 2 + 10 AS adjusted " +
                "FROM users WHERE name LIKE '%john%' AND age > 20"
        );

        log.info("\n" + "=".repeat(80) + "\n");

        // 测试15: 综合v3.0复杂查询 (聚合增强 + 子查询展开)
        log.info("【测试15】综合v3.0查询 (聚合增强 + SUM/AVG/MAX/MIN):");
        compiler.compile(
                "SELECT department, " +
                "COUNT(*) AS emp_count, " +
                "SUM(salary) AS total_salary, " +
                "AVG(salary) AS avg_salary, " +
                "MAX(salary) AS max_salary, " +
                "MIN(salary) AS min_salary " +
                "FROM users " +
                "WHERE active = TRUE AND salary > (SELECT AVG(salary) FROM users) " +
                "GROUP BY department " +
                "ORDER BY avg_salary DESC"
        );
    }
}
