package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.List;

/**
 * 函数调用节点
 * 例如: UPPER(name), CONCAT(a, b), NOW()
 */
public class FunctionCall extends AstNode {

    private final String functionName;
    private final List<AstNode> arguments;

    public FunctionCall(String functionName, List<AstNode> arguments) {
        super(NodeType.FUNCTION_CALL);
        this.functionName = functionName.toUpperCase();
        this.arguments = arguments;
        addChildren(arguments);
    }

    public String getFunctionName() {
        return functionName;
    }

    public List<AstNode> getArguments() {
        return arguments;
    }

    public int getArgumentCount() {
        return arguments.size();
    }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitFunctionCall(this, context);
    }

    @Override
    public String toString() {
        return "FunctionCall(" + functionName + ", args=" + arguments.size() + ")";
    }
}
