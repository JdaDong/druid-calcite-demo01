# SQL-to-Machine-Code 多阶段编译器

## 项目概述

一个完整的**多阶段编译器**，将MySQL SQL语句编译为机器码并执行。

```
SQL String → Druid/Calcite Parse → AST → Semantic Analysis → Optimization → LLVM IR → JIT Machine Code → Execute
```

## 编译管线架构

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                    SQL-to-Machine-Code Compiler Pipeline                     │
│                                                                              │
│  ┌────────────┐   ┌────────────┐   ┌────────────┐   ┌────────────┐   ┌────┐│
│  │   Stage 1   │──▶│   Stage 2   │──▶│   Stage 3   │──▶│   Stage 4   │──▶│ S5 ││
│  │  SQL Parse  │   │  Semantic   │   │  Optimize   │   │  LLVM IR    │   │JIT ││
│  │  Druid +    │   │  Analysis   │   │  Calcite    │   │  Generate   │   │Exec││
│  │  Calcite    │   │             │   │  Rules      │   │             │   │    ││
│  └────────────┘   └────────────┘   └────────────┘   └────────────┘   └────┘│
│                                                                              │
│  SQL String ──▶ AST ──▶ Typed AST ──▶ Optimized AST ──▶ LLVM IR ──▶ MC    │
└──────────────────────────────────────────────────────────────────────────────┘
```

## 模块说明

| 模块 | 说明 | 核心技术 |
|------|------|---------|
| `sql-parser` | 阶段1: SQL解析 | Alibaba Druid, Apache Calcite |
| `semantic-analyzer` | 阶段2: 语义分析 | 符号表, 类型推断, 作用域链 |
| `query-optimizer` | 阶段3: 查询优化 | 常量折叠, 表达式简化, 谓词下推, 死代码消除 |
| `llvm-ir-generator` | 阶段4: LLVM IR生成 | LLVM C API (JavaCPP), SSA形式 |
| `execution-engine` | 阶段5: JIT编译执行 | MCJIT, 优化Pass, 机器码生成 |
| `compiler-main` | 编译器主入口 | 管线编排, 测试用例 |

## 技术栈

- **Java 17** (语言标准，使用switch表达式、record、sealed类等特性)
- **Alibaba Druid** 1.2.21 - MySQL SQL解析器
- **Apache Calcite** 1.36.0 - 关系代数优化框架
- **LLVM 17** (via JavaCPP/ByteDeco) - 编译器后端
- **Maven** 多模块项目管理

## 各阶段详解

### 阶段1: SQL解析 (Druid + Calcite)
- Druid: 快速MySQL方言解析，生成Druid内部AST
- 转换: Druid AST → 编译器统一内部AST表示
- Calcite: 可选的关系代数转换，用于高级优化

### 阶段2: 语义分析
- **名称解析**: 验证表名、列名是否存在
- **类型推断**: 自动推断表达式类型
- **类型检查**: 算术/比较操作的类型兼容性
- **作用域链**: 支持嵌套子查询的名称解析
- **聚合验证**: GROUP BY一致性检查

### 阶段3: 查询优化
- **常量折叠**: `1 + 2` → `3`
- **表达式简化**: `x * 1` → `x`, `x + 0` → `x`
- **死代码消除**: `WHERE TRUE` → 删除WHERE
- **谓词下推**: 将过滤条件下推到JOIN之前

### 阶段4: LLVM IR生成
- 算术表达式 → `add`, `sub`, `mul`, `sdiv`
- 比较表达式 → `icmp`, `fcmp`
- WHERE过滤 → 条件分支 (`br`, `cond_br`)
- 聚合函数 → 循环 + 累加器
- 类型自动提升（整数到浮点）

### 阶段5: JIT编译执行
**LLVM优化Pass:**
- `mem2reg` - SSA转换
- `instcombine` - 指令合并
- `gvn` - 全局值编号
- `dce` - 死代码消除
- `inline` - 函数内联
- `cfg-simplify` - 控制流简化

**JIT执行:**
- MCJIT编译到本地机器码
- -O2优化级别
- 返回执行结果和性能指标

## 构建和运行

```bash
# 构建
mvn clean install

# 运行编译器演示
mvn exec:java -pl compiler-main -Dexec.mainClass="com.sql.compiler.main.SqlCompilerMain"
```

## 示例SQL

```sql
-- 简单查询 + 常量折叠
SELECT id, name, age + 10, salary * 1 + 0 
FROM users 
WHERE age > 18 AND active = TRUE 
LIMIT 100;

-- JOIN查询
SELECT u.name, o.amount 
FROM users u 
INNER JOIN orders o ON u.id = o.user_id 
WHERE o.amount > 100;

-- 聚合查询
SELECT status, COUNT(*) AS cnt, SUM(amount) AS total 
FROM orders 
GROUP BY status 
HAVING COUNT(*) > 5;
```
# druid-calcite-demo01
