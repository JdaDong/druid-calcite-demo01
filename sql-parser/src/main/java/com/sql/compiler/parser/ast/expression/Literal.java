package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;
import com.sql.compiler.parser.ast.DataType;

/**
 * 字面量节点
 * 例如: 42, 3.14, 'hello', TRUE, NULL
 */
public class Literal extends AstNode {

    public enum LiteralType {
        INTEGER,
        FLOAT,
        STRING,
        BOOLEAN,
        NULL
    }

    private final LiteralType literalType;
    private final Object value;

    public Literal(LiteralType literalType, Object value) {
        super(value == null ? NodeType.NULL_LITERAL : NodeType.LITERAL);
        this.literalType = literalType;
        this.value = value;

        // 自动推断数据类型
        setDataType(inferType());
    }

    private DataType inferType() {
        return switch (literalType) {
            case INTEGER -> DataType.int64();
            case FLOAT -> DataType.float64();
            case STRING -> DataType.varchar(value != null ? value.toString().length() : 0);
            case BOOLEAN -> DataType.bool();
            case NULL -> DataType.nullType();
        };
    }

    public LiteralType getLiteralType() {
        return literalType;
    }

    public Object getValue() {
        return value;
    }

    public long getIntValue() {
        if (value instanceof Number n) return n.longValue();
        throw new IllegalStateException("Not an integer literal: " + value);
    }

    public double getFloatValue() {
        if (value instanceof Number n) return n.doubleValue();
        throw new IllegalStateException("Not a float literal: " + value);
    }

    public String getStringValue() {
        return value != null ? value.toString() : null;
    }

    public boolean getBooleanValue() {
        if (value instanceof Boolean b) return b;
        throw new IllegalStateException("Not a boolean literal: " + value);
    }

    // 工厂方法
    public static Literal intLiteral(long value) {
        return new Literal(LiteralType.INTEGER, value);
    }

    public static Literal floatLiteral(double value) {
        return new Literal(LiteralType.FLOAT, value);
    }

    public static Literal stringLiteral(String value) {
        return new Literal(LiteralType.STRING, value);
    }

    public static Literal boolLiteral(boolean value) {
        return new Literal(LiteralType.BOOLEAN, value);
    }

    public static Literal nullLiteral() {
        return new Literal(LiteralType.NULL, null);
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitLiteral(this, context);
    }

    @Override
    public String toString() {
        return "Literal(" + literalType + ": " + value + ")";
    }
}
