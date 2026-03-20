package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.DataType;

/**
 * CAST类型转换表达式AST节点
 * 
 * SQL: CAST(expression AS target_type)
 * 
 * LLVM IR映射:
 * - INT → FLOAT:  sitofp i64 %val to double
 * - FLOAT → INT:  fptosi double %val to i64
 * - INT → BOOL:   icmp ne i64 %val, 0
 * - 其他: bitcast 或 trunc/zext
 */
public class CastExpression extends AstNode {

    private final AstNode expression;
    private final DataType targetType;

    public CastExpression(AstNode expression, DataType targetType) {
        super(NodeType.CAST_EXPRESSION);
        this.expression = expression;
        this.targetType = targetType;
        addChild(expression);
    }

    public AstNode getExpression() { return expression; }
    public DataType getTargetType() { return targetType; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitCastExpression(this, context);
    }

    @Override
    public String toString() {
        return "CAST(" + expression + " AS " + targetType + ")";
    }
}
