package dev.powerup.blueprint;

public record BlueprintCompilerLimits(int maxNodes, int maxConnections, int maxExpressionDepth, int maxFlowDepth,
                                      int maxStatements, int maxGeneratedIdentifierLength, int maxDiagnostics,
                                      long maxWork) {
    public BlueprintCompilerLimits {
        if (maxNodes < 0 || maxConnections < 0 || maxExpressionDepth <= 0 || maxFlowDepth <= 0 || maxStatements < 0
                || maxGeneratedIdentifierLength <= 0 || maxDiagnostics <= 0 || maxWork <= 0) {
            throw new IllegalArgumentException("Invalid Blueprint compiler limits");
        }
    }

    public static BlueprintCompilerLimits defaults() {
        return new BlueprintCompilerLimits(1_024, 8_192, 64, 64, 2_048, 64, 256, 1_000_000);
    }
}
