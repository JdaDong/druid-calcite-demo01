package com.sql.compiler.semantic;

import java.util.ArrayList;
import java.util.List;

/**
 * 语义错误收集器
 */
public class SemanticErrors {

    public enum Severity {
        ERROR, WARNING, INFO
    }

    public record SemanticError(
            Severity severity,
            String message,
            String location // 可选的位置信息
    ) {
        @Override
        public String toString() {
            String loc = location != null ? " at " + location : "";
            return "[" + severity + "]" + loc + " " + message;
        }
    }

    private final List<SemanticError> errors = new ArrayList<>();

    public void addError(String message) {
        errors.add(new SemanticError(Severity.ERROR, message, null));
    }

    public void addError(String message, String location) {
        errors.add(new SemanticError(Severity.ERROR, message, location));
    }

    public void addWarning(String message) {
        errors.add(new SemanticError(Severity.WARNING, message, null));
    }

    public void addWarning(String message, String location) {
        errors.add(new SemanticError(Severity.WARNING, message, location));
    }

    public List<SemanticError> getErrors() {
        return errors.stream().filter(e -> e.severity() == Severity.ERROR).toList();
    }

    public List<SemanticError> getWarnings() {
        return errors.stream().filter(e -> e.severity() == Severity.WARNING).toList();
    }

    public List<SemanticError> getAll() {
        return errors;
    }

    public boolean hasErrors() {
        return errors.stream().anyMatch(e -> e.severity() == Severity.ERROR);
    }

    public int errorCount() {
        return (int) errors.stream().filter(e -> e.severity() == Severity.ERROR).count();
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        for (SemanticError error : errors) {
            sb.append(error).append("\n");
        }
        return sb.toString();
    }
}
