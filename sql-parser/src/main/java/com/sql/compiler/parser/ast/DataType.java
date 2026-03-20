package com.sql.compiler.parser.ast;

/**
 * 编译器内部数据类型系统
 * 
 * 将SQL的各种数据类型映射到编译器可处理的基础类型，
 * 最终这些类型会映射到LLVM IR的类型系统。
 */
public class DataType {

    public enum TypeKind {
        // 整数类型
        INT8,       // TINYINT
        INT16,      // SMALLINT
        INT32,      // INT
        INT64,      // BIGINT

        // 浮点类型
        FLOAT32,    // FLOAT
        FLOAT64,    // DOUBLE
        DECIMAL,    // DECIMAL

        // 字符串类型
        VARCHAR,    // VARCHAR
        CHAR,       // CHAR
        TEXT,       // TEXT

        // 其他类型
        BOOLEAN,    // BOOLEAN
        DATE,       // DATE
        TIMESTAMP,  // TIMESTAMP/DATETIME
        BLOB,       // BLOB/BINARY

        // 特殊类型
        NULL,       // NULL type
        VOID,       // 无返回值
        UNKNOWN,    // 未确定类型（语义分析前）
    }

    private final TypeKind kind;
    private final int precision;    // 精度（如 DECIMAL(10,2) 的 10）
    private final int scale;        // 标度（如 DECIMAL(10,2) 的 2）
    private final int length;       // 长度（如 VARCHAR(255) 的 255）
    private final boolean nullable; // 是否可为NULL

    public DataType(TypeKind kind) {
        this(kind, 0, 0, 0, true);
    }

    public DataType(TypeKind kind, boolean nullable) {
        this(kind, 0, 0, 0, nullable);
    }

    public DataType(TypeKind kind, int precision, int scale, int length, boolean nullable) {
        this.kind = kind;
        this.precision = precision;
        this.scale = scale;
        this.length = length;
        this.nullable = nullable;
    }

    public TypeKind getKind() {
        return kind;
    }

    public int getPrecision() {
        return precision;
    }

    public int getScale() {
        return scale;
    }

    public int getLength() {
        return length;
    }

    public boolean isNullable() {
        return nullable;
    }

    public boolean isNumeric() {
        return kind == TypeKind.INT8 || kind == TypeKind.INT16 ||
               kind == TypeKind.INT32 || kind == TypeKind.INT64 ||
               kind == TypeKind.FLOAT32 || kind == TypeKind.FLOAT64 ||
               kind == TypeKind.DECIMAL;
    }

    public boolean isInteger() {
        return kind == TypeKind.INT8 || kind == TypeKind.INT16 ||
               kind == TypeKind.INT32 || kind == TypeKind.INT64;
    }

    public boolean isFloatingPoint() {
        return kind == TypeKind.FLOAT32 || kind == TypeKind.FLOAT64;
    }

    public boolean isString() {
        return kind == TypeKind.VARCHAR || kind == TypeKind.CHAR || kind == TypeKind.TEXT;
    }

    /**
     * 获取LLVM IR中对应的类型大小（字节数）
     */
    public int getLLVMSizeInBytes() {
        return switch (kind) {
            case INT8, BOOLEAN -> 1;
            case INT16 -> 2;
            case INT32, FLOAT32 -> 4;
            case INT64, FLOAT64, DATE, TIMESTAMP -> 8;
            case DECIMAL -> 16;  // 128-bit decimal
            case VARCHAR, CHAR, TEXT -> length > 0 ? length : 256;
            case BLOB -> 0;     // 变长
            default -> 0;
        };
    }

    // ========== 常用类型工厂方法 ==========
    public static DataType int32() { return new DataType(TypeKind.INT32); }
    public static DataType int64() { return new DataType(TypeKind.INT64); }
    public static DataType float64() { return new DataType(TypeKind.FLOAT64); }
    public static DataType varchar(int len) { return new DataType(TypeKind.VARCHAR, 0, 0, len, true); }
    public static DataType bool() { return new DataType(TypeKind.BOOLEAN); }
    public static DataType nullType() { return new DataType(TypeKind.NULL); }
    public static DataType unknown() { return new DataType(TypeKind.UNKNOWN); }
    public static DataType decimal(int precision, int scale) { return new DataType(TypeKind.DECIMAL, precision, scale, 0, true); }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(kind.name());
        if (precision > 0) sb.append("(").append(precision).append(",").append(scale).append(")");
        else if (length > 0) sb.append("(").append(length).append(")");
        if (!nullable) sb.append(" NOT NULL");
        return sb.toString();
    }
}
