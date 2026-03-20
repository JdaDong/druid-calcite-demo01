package com.sql.compiler.semantic;

import com.sql.compiler.parser.ast.DataType;

import java.util.*;

/**
 * 符号表（Symbol Table）
 * 
 * 编译器语义分析的核心数据结构。
 * 存储表定义、列定义、别名解析等元信息。
 * 
 * 采用作用域链结构（Scope Chain）支持嵌套查询的名称解析。
 */
public class SymbolTable {

    /**
     * 列信息
     */
    public record ColumnInfo(
            String tableName,
            String columnName,
            DataType dataType,
            boolean primaryKey,
            boolean notNull,
            boolean autoIncrement
    ) {
        public String getFullName() {
            return tableName + "." + columnName;
        }
    }

    /**
     * 表信息
     */
    public record TableInfo(
            String tableName,
            Map<String, ColumnInfo> columns,
            List<String> primaryKeys
    ) {
        public ColumnInfo getColumn(String name) {
            return columns.get(name.toLowerCase());
        }

        public boolean hasColumn(String name) {
            return columns.containsKey(name.toLowerCase());
        }

        public Collection<ColumnInfo> getAllColumns() {
            return columns.values();
        }
    }

    /**
     * 作用域（Scope）
     * 支持嵌套子查询的名称解析
     */
    public static class Scope {
        private final Scope parent;
        private final Map<String, TableInfo> tables = new HashMap<>();      // 当前作用域可见的表
        private final Map<String, String> aliases = new HashMap<>();         // 别名 -> 表名
        private final Map<String, DataType> columnTypes = new HashMap<>();   // 列名 -> 推断类型

        public Scope(Scope parent) {
            this.parent = parent;
        }

        public void addTable(TableInfo tableInfo) {
            tables.put(tableInfo.tableName().toLowerCase(), tableInfo);
        }

        public void addAlias(String alias, String tableName) {
            aliases.put(alias.toLowerCase(), tableName.toLowerCase());
        }

        public void setColumnType(String columnName, DataType type) {
            columnTypes.put(columnName.toLowerCase(), type);
        }

        /**
         * 解析表名（考虑别名）
         */
        public TableInfo resolveTable(String name) {
            String lowered = name.toLowerCase();
            // 先查别名
            if (aliases.containsKey(lowered)) {
                String realName = aliases.get(lowered);
                return tables.get(realName);
            }
            // 再查表名
            if (tables.containsKey(lowered)) {
                return tables.get(lowered);
            }
            // 向父作用域查找
            if (parent != null) {
                return parent.resolveTable(name);
            }
            return null;
        }

        /**
         * 解析列名（在所有可见表中查找）
         */
        public ColumnInfo resolveColumn(String columnName) {
            String lowered = columnName.toLowerCase();
            for (TableInfo table : tables.values()) {
                ColumnInfo col = table.getColumn(lowered);
                if (col != null) return col;
            }
            if (parent != null) {
                return parent.resolveColumn(columnName);
            }
            return null;
        }

        /**
         * 解析带表名前缀的列引用
         */
        public ColumnInfo resolveColumn(String tableName, String columnName) {
            TableInfo table = resolveTable(tableName);
            if (table != null) {
                return table.getColumn(columnName.toLowerCase());
            }
            return null;
        }

        public Scope getParent() {
            return parent;
        }

        public Collection<TableInfo> getAllTables() {
            return tables.values();
        }
    }

    // ========== 全局元数据（模拟catalog） ==========
    private final Map<String, TableInfo> catalog = new HashMap<>();
    private Scope currentScope;

    public SymbolTable() {
        this.currentScope = new Scope(null); // 全局作用域
    }

    /**
     * 注册表元信息到catalog
     */
    public void registerTable(String tableName, Map<String, DataType> columns,
                              List<String> primaryKeys) {
        Map<String, ColumnInfo> colInfos = new LinkedHashMap<>();
        for (Map.Entry<String, DataType> entry : columns.entrySet()) {
            String colName = entry.getKey().toLowerCase();
            boolean isPK = primaryKeys.contains(entry.getKey());
            colInfos.put(colName, new ColumnInfo(
                    tableName, entry.getKey(), entry.getValue(), isPK, isPK, false
            ));
        }
        TableInfo tableInfo = new TableInfo(tableName, colInfos, primaryKeys);
        catalog.put(tableName.toLowerCase(), tableInfo);
    }

    /**
     * 将catalog中的表加载到当前作用域
     */
    public boolean loadTableIntoScope(String tableName) {
        TableInfo tableInfo = catalog.get(tableName.toLowerCase());
        if (tableInfo != null) {
            currentScope.addTable(tableInfo);
            return true;
        }
        return false;
    }

    /**
     * 进入新作用域（子查询）
     */
    public void enterScope() {
        currentScope = new Scope(currentScope);
    }

    /**
     * 退出当前作用域
     */
    public void exitScope() {
        if (currentScope.getParent() != null) {
            currentScope = currentScope.getParent();
        }
    }

    public Scope getCurrentScope() {
        return currentScope;
    }

    public TableInfo getTableFromCatalog(String tableName) {
        return catalog.get(tableName.toLowerCase());
    }

    public boolean hasCatalogTable(String tableName) {
        return catalog.containsKey(tableName.toLowerCase());
    }
}
