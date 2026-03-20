package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.statement.OrderByClause;

import java.util.ArrayList;
import java.util.List;

/**
 * 窗口函数AST节点
 * 
 * SQL: func(...) OVER (PARTITION BY ... ORDER BY ... ROWS/RANGE ...)
 * 
 * 支持的窗口函数:
 * - ROW_NUMBER(): 行号
 * - RANK(): 排名（有间隔）
 * - DENSE_RANK(): 密集排名（无间隔）
 * - NTILE(n): 分桶
 * - LAG(expr, offset, default): 前置行值
 * - LEAD(expr, offset, default): 后继行值
 * - FIRST_VALUE(expr): 窗口首值
 * - LAST_VALUE(expr): 窗口末值
 * - SUM/AVG/COUNT/MAX/MIN OVER(...): 窗口聚合
 * 
 * LLVM IR映射: 生成窗口遍历循环 + 状态维护函数
 */
public class WindowFunction extends AstNode {

    public enum WindowFuncType {
        ROW_NUMBER, RANK, DENSE_RANK, NTILE,
        LAG, LEAD, FIRST_VALUE, LAST_VALUE,
        // 窗口聚合（复用聚合函数语义但带窗口框架）
        WINDOW_SUM, WINDOW_AVG, WINDOW_COUNT, WINDOW_MAX, WINDOW_MIN
    }

    /**
     * 窗口框架类型
     */
    public enum FrameType {
        ROWS,   // 物理行
        RANGE,  // 逻辑范围
        GROUPS  // 分组
    }

    /**
     * 窗口框架边界
     */
    public enum FrameBound {
        UNBOUNDED_PRECEDING,
        N_PRECEDING,      // 当前行前N行
        CURRENT_ROW,
        N_FOLLOWING,      // 当前行后N行
        UNBOUNDED_FOLLOWING
    }

    /**
     * 窗口框架定义
     */
    public record WindowFrame(FrameType type, FrameBound start, int startOffset,
                              FrameBound end, int endOffset) {
        /** 默认框架: RANGE BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW */
        public static WindowFrame defaultFrame() {
            return new WindowFrame(FrameType.RANGE,
                    FrameBound.UNBOUNDED_PRECEDING, 0,
                    FrameBound.CURRENT_ROW, 0);
        }
    }

    private final WindowFuncType funcType;
    private final List<AstNode> arguments;          // 函数参数
    private final List<AstNode> partitionBy;        // PARTITION BY表达式列表
    private final List<OrderByClause.OrderByItem> orderBy;  // ORDER BY
    private final WindowFrame frame;                // 窗口框架

    public WindowFunction(WindowFuncType funcType,
                          List<AstNode> arguments,
                          List<AstNode> partitionBy,
                          List<OrderByClause.OrderByItem> orderBy,
                          WindowFrame frame) {
        super(NodeType.FUNCTION_CALL); // 复用FUNCTION_CALL节点类型
        this.funcType = funcType;
        this.arguments = arguments != null ? arguments : new ArrayList<>();
        this.partitionBy = partitionBy != null ? partitionBy : new ArrayList<>();
        this.orderBy = orderBy != null ? orderBy : new ArrayList<>();
        this.frame = frame != null ? frame : WindowFrame.defaultFrame();

        // 添加子节点
        for (AstNode arg : this.arguments) addChild(arg);
        for (AstNode part : this.partitionBy) addChild(part);
        for (OrderByClause.OrderByItem item : this.orderBy) addChild(item.expression());
    }

    public WindowFuncType getFuncType() { return funcType; }
    public List<AstNode> getArguments() { return arguments; }
    public List<AstNode> getPartitionBy() { return partitionBy; }
    public List<OrderByClause.OrderByItem> getOrderBy() { return orderBy; }
    public WindowFrame getFrame() { return frame; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitWindowFunction(this, context);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(funcType.name()).append("(");
        for (int i = 0; i < arguments.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(arguments.get(i));
        }
        sb.append(") OVER (");
        if (!partitionBy.isEmpty()) {
            sb.append("PARTITION BY ");
            for (int i = 0; i < partitionBy.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(partitionBy.get(i));
            }
        }
        if (!orderBy.isEmpty()) {
            if (!partitionBy.isEmpty()) sb.append(" ");
            sb.append("ORDER BY ");
            for (int i = 0; i < orderBy.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(orderBy.get(i).expression());
                sb.append(orderBy.get(i).ascending() ? " ASC" : " DESC");
            }
        }
        sb.append(")");
        return sb.toString();
    }
}
