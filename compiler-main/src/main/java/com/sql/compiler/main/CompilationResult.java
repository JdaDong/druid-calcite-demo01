package com.sql.compiler.main;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.semantic.SemanticErrors;
import com.sql.compiler.execution.JITExecutionEngine;

/**
 * 编译结果
 * 
 * 存储编译管线各阶段的中间结果和最终执行结果
 */
public class CompilationResult {

    private final String sql;
    private boolean success;
    private String errorMessage;

    // 阶段1: 解析结果
    private AstNode ast;
    private String astTree;

    // 阶段2: 语义分析结果
    private SemanticErrors semanticErrors;

    // 阶段3: 优化结果
    private AstNode optimizedAst;
    private String optimizedAstTree;

    // 阶段4: LLVM IR
    private String llvmIR;

    // 阶段5: 执行结果
    private JITExecutionEngine.ExecutionResult executionResult;

    public CompilationResult(String sql) {
        this.sql = sql;
        this.success = false;
    }

    // ========== Getters & Setters ==========

    public String getSql() { return sql; }
    public boolean isSuccess() { return success; }
    public void setSuccess(boolean success) { this.success = success; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }

    public AstNode getAst() { return ast; }
    public void setAst(AstNode ast) { this.ast = ast; }
    public String getAstTree() { return astTree; }
    public void setAstTree(String astTree) { this.astTree = astTree; }

    public SemanticErrors getSemanticErrors() { return semanticErrors; }
    public void setSemanticErrors(SemanticErrors semanticErrors) { this.semanticErrors = semanticErrors; }

    public AstNode getOptimizedAst() { return optimizedAst; }
    public void setOptimizedAst(AstNode optimizedAst) { this.optimizedAst = optimizedAst; }
    public String getOptimizedAstTree() { return optimizedAstTree; }
    public void setOptimizedAstTree(String optimizedAstTree) { this.optimizedAstTree = optimizedAstTree; }

    public String getLlvmIR() { return llvmIR; }
    public void setLlvmIR(String llvmIR) { this.llvmIR = llvmIR; }

    public JITExecutionEngine.ExecutionResult getExecutionResult() { return executionResult; }
    public void setExecutionResult(JITExecutionEngine.ExecutionResult executionResult) {
        this.executionResult = executionResult;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("CompilationResult {\n");
        sb.append("  sql: ").append(sql).append("\n");
        sb.append("  success: ").append(success).append("\n");
        if (errorMessage != null) sb.append("  error: ").append(errorMessage).append("\n");
        if (astTree != null) sb.append("  AST:\n").append(astTree).append("\n");
        if (llvmIR != null) sb.append("  LLVM IR: ").append(llvmIR.length()).append(" chars\n");
        if (executionResult != null) sb.append("  execution: ").append(executionResult).append("\n");
        sb.append("}");
        return sb.toString();
    }
}
