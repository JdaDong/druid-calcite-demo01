package com.sql.compiler.parser.ast.expression;

import com.sql.compiler.parser.ast.AstNode;
import com.sql.compiler.parser.ast.AstVisitor;

import java.util.ArrayList;
import java.util.List;

/**
 * CASE WHEN表达式AST节点
 * 
 * 支持两种形式:
 * 1. Simple CASE:  CASE expr WHEN val1 THEN result1 WHEN val2 THEN result2 ELSE default END
 * 2. Searched CASE: CASE WHEN cond1 THEN result1 WHEN cond2 THEN result2 ELSE default END
 * 
 * LLVM IR映射: 级联的 br/phi 或 select 指令
 */
public class CaseExpression extends AstNode {

    /**
     * CASE分支
     */
    public record WhenClause(AstNode condition, AstNode result) {}

    private final AstNode caseOperand;        // Simple CASE的操作数（Searched CASE为null）
    private final List<WhenClause> whenClauses;
    private final AstNode elseResult;         // ELSE分支（可为null）

    /**
     * Searched CASE: CASE WHEN cond THEN result ... ELSE default END
     */
    public CaseExpression(List<WhenClause> whenClauses, AstNode elseResult) {
        this(null, whenClauses, elseResult);
    }

    /**
     * Simple CASE: CASE operand WHEN val THEN result ... ELSE default END
     */
    public CaseExpression(AstNode caseOperand, List<WhenClause> whenClauses, AstNode elseResult) {
        super(NodeType.CASE_EXPRESSION);
        this.caseOperand = caseOperand;
        this.whenClauses = whenClauses != null ? whenClauses : new ArrayList<>();
        this.elseResult = elseResult;

        // 添加子节点用于遍历
        if (caseOperand != null) addChild(caseOperand);
        for (WhenClause wc : this.whenClauses) {
            addChild(wc.condition());
            addChild(wc.result());
        }
        if (elseResult != null) addChild(elseResult);
    }

    public AstNode getCaseOperand() { return caseOperand; }
    public List<WhenClause> getWhenClauses() { return whenClauses; }
    public AstNode getElseResult() { return elseResult; }
    public boolean isSimpleCase() { return caseOperand != null; }

    @Override
    public <R, C> R accept(AstVisitor<R, C> visitor, C context) {
        return visitor.visitCaseExpression(this, context);
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("CASE");
        if (caseOperand != null) sb.append(" ").append(caseOperand);
        for (WhenClause wc : whenClauses) {
            sb.append(" WHEN ").append(wc.condition()).append(" THEN ").append(wc.result());
        }
        if (elseResult != null) sb.append(" ELSE ").append(elseResult);
        sb.append(" END");
        return sb.toString();
    }
}
