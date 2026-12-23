package dev.powerup.language.ast;

import dev.powerup.language.ast.Ast.ElifBranch;
import dev.powerup.language.ast.Ast.ExceptClause;
import dev.powerup.language.ast.Ast.ForStatement;
import dev.powerup.language.ast.Ast.FunctionDefinition;
import dev.powerup.language.ast.Ast.IfStatement;
import dev.powerup.language.ast.Ast.Statement;
import dev.powerup.language.ast.Ast.TryStatement;
import dev.powerup.language.ast.Ast.WhileStatement;
import dev.powerup.language.ast.Ast.YieldStatement;
import java.util.List;
import java.util.Objects;

public final class GeneratorAnalysis {
    private GeneratorAnalysis() {
    }

    public static boolean isGenerator(FunctionDefinition function) {
        Objects.requireNonNull(function, "function");
        return containsOwnYield(function.body());
    }

    public static boolean isGeneratorFunction(FunctionDefinition function) {
        return isGenerator(function);
    }

    private static boolean containsOwnYield(List<Statement> statements) {
        for (Statement statement : statements) {
            if (statement instanceof YieldStatement) {
                return true;
            }
            if (statement instanceof FunctionDefinition) {
                continue;
            }
            if (statement instanceof IfStatement ifStatement) {
                if (containsOwnYield(ifStatement.thenBody()) || containsOwnYield(ifStatement.elseBody())) {
                    return true;
                }
                for (ElifBranch branch : ifStatement.elifBranches()) {
                    if (containsOwnYield(branch.body())) {
                        return true;
                    }
                }
            } else if (statement instanceof WhileStatement whileStatement
                    && containsOwnYield(whileStatement.body())) {
                return true;
            } else if (statement instanceof ForStatement forStatement
                    && containsOwnYield(forStatement.body())) {
                return true;
            } else if (statement instanceof TryStatement tryStatement) {
                if (containsOwnYield(tryStatement.body()) || containsOwnYield(tryStatement.elseBody())
                        || containsOwnYield(tryStatement.finallyBody())) {
                    return true;
                }
                for (ExceptClause handler : tryStatement.handlers()) {
                    if (containsOwnYield(handler.body())) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
