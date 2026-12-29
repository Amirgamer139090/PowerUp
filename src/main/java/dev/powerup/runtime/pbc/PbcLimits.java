package dev.powerup.runtime.pbc;

public record PbcLimits(long maxFileSize, long maxSectionSize, int maxSections,
                        int maxOptionalExtensionSections, long maxConstants, long maxNames,
                        long maxStringConstantBytes, long maxNameBytes, long maxFunctions,
                        long maxInstructions, long maxFunctionCodeSize, long maxParameters, long maxSlots,
                        long maxStack, long maxCallDepth, long maxCollectionItems, long maxCallArguments,
                        long maxExceptionRecords, long maxExceptionNesting, long maxFunctionParentDepth,
                        long maxModules, long maxCapabilitiesPerModule, long maxRecursionDeclaration) {
    private static final PbcLimits FORMAT_DEFAULTS = new PbcLimits(1_048_576, 262_144, 32, 16, 4_096, 4_096,
            16_384, 256, 1_024, 32_768, 262_144, 64, 1_024, 256, 64, 1_024, 64, 1_024, 32, 64, 64, 64, 64);

    public PbcLimits {
        requireNonNegative(maxFileSize, maxSectionSize, maxConstants, maxNames, maxStringConstantBytes,
                maxNameBytes, maxFunctions, maxInstructions, maxFunctionCodeSize, maxParameters, maxSlots,
                maxStack, maxCallDepth, maxCollectionItems, maxCallArguments, maxExceptionRecords,
                maxExceptionNesting, maxFunctionParentDepth, maxModules, maxCapabilitiesPerModule,
                maxRecursionDeclaration);
        if (maxSections < 0 || maxOptionalExtensionSections < 0) {
            throw new IllegalArgumentException("section limits must be non-negative");
        }
    }

    public static PbcLimits defaults() {
        return FORMAT_DEFAULTS;
    }

    public static Builder builder() {
        return new Builder(FORMAT_DEFAULTS);
    }

    public static Builder builder(PbcLimits base) {
        return new Builder(base);
    }

    public boolean isWithinFormatCeilings() {
        return maxFileSize <= FORMAT_DEFAULTS.maxFileSize
                && maxSectionSize <= FORMAT_DEFAULTS.maxSectionSize
                && maxSections <= FORMAT_DEFAULTS.maxSections
                && maxOptionalExtensionSections <= FORMAT_DEFAULTS.maxOptionalExtensionSections
                && maxConstants <= FORMAT_DEFAULTS.maxConstants
                && maxNames <= FORMAT_DEFAULTS.maxNames
                && maxStringConstantBytes <= FORMAT_DEFAULTS.maxStringConstantBytes
                && maxNameBytes <= FORMAT_DEFAULTS.maxNameBytes
                && maxFunctions <= FORMAT_DEFAULTS.maxFunctions
                && maxInstructions <= FORMAT_DEFAULTS.maxInstructions
                && maxFunctionCodeSize <= FORMAT_DEFAULTS.maxFunctionCodeSize
                && maxParameters <= FORMAT_DEFAULTS.maxParameters
                && maxSlots <= FORMAT_DEFAULTS.maxSlots
                && maxStack <= FORMAT_DEFAULTS.maxStack
                && maxCallDepth <= FORMAT_DEFAULTS.maxCallDepth
                && maxCollectionItems <= FORMAT_DEFAULTS.maxCollectionItems
                && maxCallArguments <= FORMAT_DEFAULTS.maxCallArguments
                && maxExceptionRecords <= FORMAT_DEFAULTS.maxExceptionRecords
                && maxExceptionNesting <= FORMAT_DEFAULTS.maxExceptionNesting
                && maxFunctionParentDepth <= FORMAT_DEFAULTS.maxFunctionParentDepth
                && maxModules <= FORMAT_DEFAULTS.maxModules
                && maxCapabilitiesPerModule <= FORMAT_DEFAULTS.maxCapabilitiesPerModule
                && maxRecursionDeclaration <= FORMAT_DEFAULTS.maxRecursionDeclaration;
    }

    private static void requireNonNegative(long... values) {
        for (long value : values) {
            if (value < 0) {
                throw new IllegalArgumentException("limits must be non-negative");
            }
        }
    }

    public static final class Builder {
        private long maxFileSize;
        private long maxSectionSize;
        private int maxSections;
        private int maxOptionalExtensionSections;
        private long maxConstants;
        private long maxNames;
        private long maxStringConstantBytes;
        private long maxNameBytes;
        private long maxFunctions;
        private long maxInstructions;
        private long maxFunctionCodeSize;
        private long maxParameters;
        private long maxSlots;
        private long maxStack;
        private long maxCallDepth;
        private long maxCollectionItems;
        private long maxCallArguments;
        private long maxExceptionRecords;
        private long maxExceptionNesting;
        private long maxFunctionParentDepth;
        private long maxModules;
        private long maxCapabilitiesPerModule;
        private long maxRecursionDeclaration;

        private Builder(PbcLimits base) {
            maxFileSize = base.maxFileSize;
            maxSectionSize = base.maxSectionSize;
            maxSections = base.maxSections;
            maxOptionalExtensionSections = base.maxOptionalExtensionSections;
            maxConstants = base.maxConstants;
            maxNames = base.maxNames;
            maxStringConstantBytes = base.maxStringConstantBytes;
            maxNameBytes = base.maxNameBytes;
            maxFunctions = base.maxFunctions;
            maxInstructions = base.maxInstructions;
            maxFunctionCodeSize = base.maxFunctionCodeSize;
            maxParameters = base.maxParameters;
            maxSlots = base.maxSlots;
            maxStack = base.maxStack;
            maxCallDepth = base.maxCallDepth;
            maxCollectionItems = base.maxCollectionItems;
            maxCallArguments = base.maxCallArguments;
            maxExceptionRecords = base.maxExceptionRecords;
            maxExceptionNesting = base.maxExceptionNesting;
            maxFunctionParentDepth = base.maxFunctionParentDepth;
            maxModules = base.maxModules;
            maxCapabilitiesPerModule = base.maxCapabilitiesPerModule;
            maxRecursionDeclaration = base.maxRecursionDeclaration;
        }

        public Builder maxFileSize(long value) {
            maxFileSize = value;
            return this;
        }

        public Builder maxSectionSize(long value) {
            maxSectionSize = value;
            return this;
        }

        public Builder maxSections(int value) {
            maxSections = value;
            return this;
        }

        public Builder maxOptionalExtensionSections(int value) {
            maxOptionalExtensionSections = value;
            return this;
        }

        public Builder maxConstants(long value) {
            maxConstants = value;
            return this;
        }

        public Builder maxNames(long value) {
            maxNames = value;
            return this;
        }

        public Builder maxStringConstantBytes(long value) {
            maxStringConstantBytes = value;
            return this;
        }

        public Builder maxNameBytes(long value) {
            maxNameBytes = value;
            return this;
        }

        public Builder maxFunctions(long value) {
            maxFunctions = value;
            return this;
        }

        public Builder maxInstructions(long value) {
            maxInstructions = value;
            return this;
        }

        public Builder maxFunctionCodeSize(long value) {
            maxFunctionCodeSize = value;
            return this;
        }

        public Builder maxParameters(long value) {
            maxParameters = value;
            return this;
        }

        public Builder maxSlots(long value) {
            maxSlots = value;
            return this;
        }

        public Builder maxStack(long value) {
            maxStack = value;
            return this;
        }

        public Builder maxCallDepth(long value) {
            maxCallDepth = value;
            return this;
        }

        public Builder maxCollectionItems(long value) {
            maxCollectionItems = value;
            return this;
        }

        public Builder maxCallArguments(long value) {
            maxCallArguments = value;
            return this;
        }

        public Builder maxExceptionRecords(long value) {
            maxExceptionRecords = value;
            return this;
        }

        public Builder maxExceptionNesting(long value) {
            maxExceptionNesting = value;
            return this;
        }

        public Builder maxFunctionParentDepth(long value) {
            maxFunctionParentDepth = value;
            return this;
        }

        public Builder maxModules(long value) {
            maxModules = value;
            return this;
        }

        public Builder maxCapabilitiesPerModule(long value) {
            maxCapabilitiesPerModule = value;
            return this;
        }

        public Builder maxRecursionDeclaration(long value) {
            maxRecursionDeclaration = value;
            return this;
        }

        public PbcLimits build() {
            return new PbcLimits(maxFileSize, maxSectionSize, maxSections, maxOptionalExtensionSections,
                    maxConstants, maxNames, maxStringConstantBytes, maxNameBytes, maxFunctions, maxInstructions,
                    maxFunctionCodeSize, maxParameters, maxSlots, maxStack, maxCallDepth, maxCollectionItems,
                    maxCallArguments, maxExceptionRecords, maxExceptionNesting, maxFunctionParentDepth, maxModules,
                    maxCapabilitiesPerModule, maxRecursionDeclaration);
        }
    }
}
