package com.sql.compiler.parser;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.expression.*;
import com.sql.compiler.parser.ast.statement.*;

import org.apache.calcite.config.Lex;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelRoot;
import org.apache.calcite.rel.type.RelDataType;
import org.apache.calcite.rel.type.RelDataTypeFactory;
import org.apache.calcite.rel.type.RelDataTypeSystem;
import org.apache.calcite.schema.SchemaPlus;
import org.apache.calcite.schema.impl.AbstractTable;
import org.apache.calcite.sql.SqlNode;
import org.apache.calcite.sql.parser.SqlParseException;
import org.apache.calcite.sql.parser.SqlParser;
import org.apache.calcite.sql.type.SqlTypeFactoryImpl;
import org.apache.calcite.sql.type.SqlTypeName;
import org.apache.calcite.tools.FrameworkConfig;
import org.apache.calcite.tools.Frameworks;
import org.apache.calcite.tools.Planner;
import org.apache.calcite.sql.validate.SqlValidatorException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * 阶段1补充: Calcite SQL解析器
 * 
 * 使用Apache Calcite进行SQL解析和关系代数转换。
 * Calcite提供了更强大的SQL验证和关系代数表示能力，
 * 与Druid互补使用。
 * 
 * Druid: 快速SQL解析，MySQL方言支持好
 * Calcite: 关系代数、查询优化框架强大
 */
public class CalciteSqlParser {

    private static final Logger log = LoggerFactory.getLogger(CalciteSqlParser.class);

    private final SchemaPlus rootSchema;
    private final FrameworkConfig frameworkConfig;

    public CalciteSqlParser() {
        // 创建Calcite schema（模拟数据库元数据）
        this.rootSchema = Frameworks.createRootSchema(true);
        this.frameworkConfig = buildFrameworkConfig();
    }

    /**
     * 注册表结构（元数据），用于Calcite验证和优化
     * 
     * @param tableName 表名
     * @param columns   列定义 Map<列名, SQL类型>
     */
    public void registerTable(String tableName, Map<String, SqlTypeName> columns) {
        rootSchema.add(tableName, new AbstractTable() {
            @Override
            public RelDataType getRowType(RelDataTypeFactory typeFactory) {
                RelDataTypeFactory.Builder builder = typeFactory.builder();
                for (Map.Entry<String, SqlTypeName> entry : columns.entrySet()) {
                    builder.add(entry.getKey(), entry.getValue());
                }
                return builder.build();
            }
        });
        log.info("注册表: {} (columns={})", tableName, columns.keySet());
    }

    /**
     * 使用Calcite解析SQL为SqlNode
     */
    public SqlNode parseSql(String sql) throws SqlParseException {
        log.info("========== Calcite SQL解析 ==========");
        SqlParser parser = SqlParser.create(sql, SqlParser.config()
                .withLex(Lex.MYSQL)
                .withCaseSensitive(false));
        SqlNode sqlNode = parser.parseStmt();
        log.info("Calcite SqlNode: {}", sqlNode);
        return sqlNode;
    }

    /**
     * 使用Calcite将SQL转换为关系代数（RelNode）
     * 需要先注册表结构
     */
    public RelNode convertToRelAlgebra(String sql) throws Exception {
        log.info("========== Calcite关系代数转换 ==========");

        FrameworkConfig config = buildFrameworkConfig();
        Planner planner = Frameworks.getPlanner(config);

        try {
            // Step 1: 解析
            SqlNode parsed = planner.parse(sql);
            log.info("解析完成: {}", parsed);

            // Step 2: 验证（需要schema）
            SqlNode validated = planner.validate(parsed);
            log.info("验证完成: {}", validated);

            // Step 3: 转换为关系代数
            RelRoot relRoot = planner.rel(validated);
            RelNode relNode = relRoot.project();
            log.info("关系代数: {}", relNode.explain());

            return relNode;
        } finally {
            planner.close();
        }
    }

    private FrameworkConfig buildFrameworkConfig() {
        SqlParser.Config parserConfig = SqlParser.config()
                .withLex(Lex.MYSQL)
                .withCaseSensitive(false);

        return Frameworks.newConfigBuilder()
                .defaultSchema(rootSchema)
                .parserConfig(parserConfig)
                .build();
    }
}
