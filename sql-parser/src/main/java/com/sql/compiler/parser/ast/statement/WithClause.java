package com.sql.compiler.parser.ast.statement;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * WITH子句 (Common Table Expression, CTE)
 * 
 * 支持:
 *   WITH cte_name [(col1, col2)] AS (SELECT ...) SELECT ... FROM cte_name
 *   WITH RECURSIVE cte_name AS (...) SELECT ...
 * 
 * CTE在编译管线中的处理:
 *   1. 解析: Druid SQLWithSubqueryClause → WithClause
 *   2. 语义: 将CTE注册为临时表到符号表，检查列引用
 *   3. 优化: CTE可视为内联视图，支持常量传播等
 *   4. IR生成: 每个CTE生成独立函数，被引用时内联调用
 * 
 * LLVM IR映射:
 *   - 每个CTE → 独立函数 cte_<name>_N(i8* input_data) → i8* result_set
 *   - 主查询中引用CTE → 调用对应函数
 *   - RECURSIVE CTE → 循环调用直到不动点
 */
public class WithClause extends AstNode {

    /**
     * 单个CTE定义
     */
    public record CteDefinition(
            String name,              // CTE名称
            List<String> columnAliases, // 可选的列别名列表
            AstNode query,            // CTE查询体 (SelectStatement 或 UnionStatement)
            boolean recursive         // 是否为递归CTE
    ) {}

    private final List<CteDefinition> cteDefinitions;
    private final AstNode mainQuery; // WITH后面的主查询
    private final boolean recursive; // WITH RECURSIVE

    public WithClause(List<CteDefinition> cteDefinitions, AstNode mainQuery, boolean recursive) {
        super(NodeType.SELECT_STATEMENT); // 复用SELECT_STATEMENT类型
        this.cteDefinitions = cteDefinitions;
        this.mainQuery = mainQuery;
        this.recursive = recursive;
        // 将CTE查询和主查询添加为子节点
        for (CteDefinition cte : cteDefinitions) {
            addChild(cte.query());
        }
        addChild(mainQuery);
    }

    public List<CteDefinition> getCteDefinitions() {
        return cteDefinitions;
    }

    public AstNode getMainQuery() {
        return mainQuery;
    }

    public boolean isRecursive() {
        return recursive;
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitWithClause(this, context);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("WITH ");
        if (recursive) sb.append("RECURSIVE ");
        for (int i = 0; i < cteDefinitions.size(); i++) {
            if (i > 0) sb.append(", ");
            CteDefinition cte = cteDefinitions.get(i);
            sb.append(cte.name());
            if (cte.columnAliases() != null && !cte.columnAliases().isEmpty()) {
                sb.append("(").append(String.join(", ", cte.columnAliases())).append(")");
            }
            sb.append(" AS (...)");
        }
        return sb.toString();
    }
}
