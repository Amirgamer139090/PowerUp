package dev.powerup.compiler;

import dev.powerup.compiler.InstructionEmitter.Label;
import dev.powerup.language.AccessCategory;
import dev.powerup.language.BindingReference;
import dev.powerup.language.BindingRole;
import dev.powerup.language.NameResolver;
import dev.powerup.language.ResolutionResult;
import dev.powerup.language.Scope;
import dev.powerup.language.SourceLocation;
import dev.powerup.language.Symbol;
import dev.powerup.language.SymbolKind;
import dev.powerup.language.ValidationResult;
import dev.powerup.language.Validator;
import dev.powerup.language.ast.Ast.*;
import dev.powerup.runtime.pbc.PbcLimits;
import dev.powerup.runtime.pbc.PbcModule;
import dev.powerup.runtime.pbc.PbcOpcode;
import dev.powerup.runtime.pbc.PbcVerificationResult;
import dev.powerup.runtime.pbc.PbcVerifier;
import dev.powerup.runtime.pbc.UnpackPattern;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

final class CompilerEngine {
    private static final long NO_NAME = 0xFFFFFFFFL;
    private static final long NO_OFFSET = 0xFFFFFFFFL;
    private static final long UINT32_MAX = 0xFFFFFFFFL;
    private static final BigInteger LONG_MIN = BigInteger.valueOf(Long.MIN_VALUE);
    private static final BigInteger LONG_MAX = BigInteger.valueOf(Long.MAX_VALUE);
    private static final Pattern DECIMAL_FLOAT = Pattern.compile(
            "(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");

    private final Program program;
    private final ResolutionResult resolution;
    private final CompilerOptions options;
    private final PbcLimits limits;
    private final CompilerTables tables;
    private final Map<Name, BindingReference> referencesByNode = new IdentityHashMap<>();
    private final Map<Literal, PbcModule.Constant> literalConstants = new IdentityHashMap<>();
    private final Set<Literal> noneLiterals = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<FunctionPlan> allPlans = new ArrayList<>();
    private final Map<Integer, FunctionPlan> plansByScope = new HashMap<>();
    private final Map<FunctionDefinition, FunctionPlan> plansByDefinition = new IdentityHashMap<>();
    private final Map<ClassDefinition, FunctionPlan> plansByClass = new IdentityHashMap<>();
    private final Map<ClassDefinition, Scope> scopesByClass = new IdentityHashMap<>();
    private final Map<Integer, ClassDefinition> classesBySymbolId = new HashMap<>();
    private final List<ClassPlan> classPlans = new ArrayList<>();
    private final Map<FieldDeclaration, Integer> fieldMemberIds = new IdentityHashMap<>();
    private final Map<ClassAttribute, Integer> attributeMemberIds = new IdentityHashMap<>();
    private final Map<MethodDefinition, Integer> methodMemberIds = new IdentityHashMap<>();
    private final List<PbcModule.CallDescriptor> callDescriptors = new ArrayList<>();
    private final List<UnpackPattern> unpackPatterns = new ArrayList<>();
    private final List<String> moduleRequirements = new ArrayList<>();
    private final Map<String, Integer> moduleRequirementIndexes = new HashMap<>();
    private final Set<String> exportedNames = new HashSet<>();
    private final Map<String, String> importedNameToModule = new HashMap<>();
    private final List<dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes> typeRecords = new ArrayList<>();
    private final Map<Integer, dev.powerup.language.types.TypeDescriptor> globalTypeRecords = new HashMap<>();
    private final Map<dev.powerup.runtime.pbc.FieldTypeMetadata.Key, dev.powerup.language.types.TypeDescriptor> fieldTypeRecords = new HashMap<>();
    private final Map<InstructionEmitter.Instruction, dev.powerup.language.types.TypeDescriptor> localStoreTypes = new IdentityHashMap<>();
    private final Map<dev.powerup.runtime.pbc.LocalTypeMetadata.Key, dev.powerup.language.types.TypeDescriptor> localTypeRecords = new HashMap<>();
    private final Map<FunctionPlan, Map<String, dev.powerup.language.types.TypeDescriptor>> typedLocalsByPlan = new IdentityHashMap<>();
    private boolean keywordCalls;
    private boolean hasImports;
    private FunctionPlan modulePlan;

    private CompilerEngine(Program program, ResolutionResult resolution, CompilerOptions options) {
        this.program = program;
        this.resolution = resolution;
        this.options = options;
        this.limits = options.verificationProfile().limits();
        this.tables = new CompilerTables(limits);
    }

    static CompilationResult compile(Program program, CompilerOptions options) {
        Objects.requireNonNull(program, "program");
        Objects.requireNonNull(options, "options");
        try {
            ValidationResult validation = Validator.validate(program);
            if (validation.hasErrors()) {
                return CompilationResult.failure(validation.diagnostics().stream()
                        .map(diagnostic -> new CompilationDiagnostic(diagnostic.location(),
                                CompilationDiagnosticCodes.VALIDATION_FAILED,
                                diagnostic.code() + ": " + diagnostic.message()))
                        .toList());
            }
            ResolutionResult resolution = NameResolver.resolve(program, options.builtinRegistry());
            if (resolution.hasErrors()) {
                return CompilationResult.failure(resolution.diagnostics().stream()
                        .map(diagnostic -> new CompilationDiagnostic(diagnostic.location(),
                                CompilationDiagnosticCodes.RESOLUTION_FAILED,
                                diagnostic.code() + ": " + diagnostic.message()))
                        .toList());
            }
            dev.powerup.language.types.TypeChecker.TypeCheckResult typeCheck =
                    dev.powerup.language.types.TypeChecker.check(program);
            if (typeCheck.hasErrors()) {
                return CompilationResult.failure(typeCheck.diagnostics().stream()
                        .map(diagnostic -> new CompilationDiagnostic(diagnostic.location(),
                                CompilationDiagnosticCodes.TYPE_CHECK_FAILED,
                                diagnostic.code() + ": " + diagnostic.message()))
                        .toList());
            }
            return new CompilerEngine(program, resolution, options).run();
        } catch (CompilationException exception) {
            return CompilationResult.failure(List.of(exception.diagnostic()));
        } catch (RuntimeException exception) {
            return CompilationResult.failure(List.of(new CompilationDiagnostic(program.location(),
                    CompilationDiagnosticCodes.INTERNAL_COMPILATION_ERROR,
                    "Internal compiler failure: " + exception.getClass().getSimpleName() + ".")));
        }
    }

    private CompilationResult run() throws CompilationException {
        for (BindingReference reference : resolution.references()) {
            referencesByNode.put(reference.node(), reference);
        }
        collectProgram();
        sortModuleRequirements();
        createPlans();
        collectTypeMetadata();
        buildLocalMetadata();
        buildFreeMetadata();
        buildModuleMetadata();
        collectGlobalTypeMetadata();
        collectFieldTypeMetadata();
        checkOptions();
        tables.freeze();
        compileFunctions();
        PbcModule module = buildModule();
        PbcVerificationResult verification = PbcVerifier.verify(module, options.verificationProfile());
        if (!verification.isValid()) {
            return CompilationResult.failure(verification.diagnostics().stream()
                    .map(diagnostic -> new CompilationDiagnostic(program.location(),
                            CompilationDiagnosticCodes.VERIFICATION_FAILED,
                            diagnostic.code() + " at function " + diagnostic.functionId() + ", bytecode offset "
                                    + diagnostic.offset() + ": " + diagnostic.message()))
                    .toList());
        }
        return CompilationResult.success(module);
    }

    private void collectProgram() throws CompilationException {
        collectStatements(program.statements());
        for (Scope scope : resolution.scopes()) {
            if (scope.isModule() || scope.isFunction()) {
                for (Symbol symbol : scope.localSymbols()) {
                    tables.addName(symbol.name(), firstLocation(symbol));
                }
                for (Symbol symbol : scope.freeVariables()) {
                    tables.addName(symbol.name(), firstLocation(symbol));
                }
                for (Symbol symbol : scope.capturedSymbols()) {
                    tables.addName(symbol.name(), firstLocation(symbol));
                }
            }
        }
        for (BindingReference reference : resolution.references()) {
            if (reference.category() == AccessCategory.BUILTIN) {
                tables.addName(reference.name(), reference.location());
            }
        }
    }

    private void collectStatements(List<Statement> statements) throws CompilationException {
        for (Statement statement : statements) {
            switch (statement) {
                case Assignment assignment -> {
                    collectName(assignment.target());
                    collectExpression(assignment.value());
                }
                case UnpackAssignment unpack -> {
                    collectUnpackTargets(unpack.targets());
                    collectExpression(unpack.value());
                }
                case ListAppendStatement append -> {
                    collectName(append.target());
                    collectExpression(append.value());
                }
                case SubscriptAssignment subscriptAssignment -> {
                    collectExpression(subscriptAssignment.target());
                    collectExpression(subscriptAssignment.value());
                }
                case ExpressionStatement expressionStatement -> collectExpression(expressionStatement.expression());
                case FunctionDefinition function -> {
                    collectName(function.name());
                    for (Name parameter : function.parameters()) {
                        collectName(parameter);
                    }
                    for (Optional<Expression> defaultValue : function.defaults()) {
                        if (defaultValue.isPresent()) {
                            collectExpression(defaultValue.orElseThrow());
                        }
                    }
                    collectStatements(function.body());
                }
                case ClassDefinition classDefinition -> collectClass(classDefinition);
                case AttributeAssignment assignment -> {
                    collectExpression(assignment.target().object());
                    collectName(assignment.target().attribute());
                    collectExpression(assignment.value());
                }
                case IfStatement ifStatement -> {
                    collectExpression(ifStatement.condition());
                    collectStatements(ifStatement.thenBody());
                    for (ElifBranch branch : ifStatement.elifBranches()) {
                        collectExpression(branch.condition());
                        collectStatements(branch.body());
                    }
                    collectStatements(ifStatement.elseBody());
                }
                case WhileStatement whileStatement -> {
                    collectExpression(whileStatement.condition());
                    collectStatements(whileStatement.body());
                }
                case ForStatement forStatement -> {
                    collectName(forStatement.target());
                    collectExpression(forStatement.iterable());
                    collectStatements(forStatement.body());
                }
                case TryStatement tryStatement -> {
                    collectStatements(tryStatement.body());
                    for (ExceptClause handler : tryStatement.handlers()) {
                        if (handler.exceptionType().isPresent()) {
                            Name type = handler.exceptionType().orElseThrow();
                            tables.addName(type.name(), type.location());
                        }
                        if (handler.binding().isPresent()) {
                            collectName(handler.binding().orElseThrow());
                        }
                        collectStatements(handler.body());
                    }
                    collectStatements(tryStatement.elseBody());
                    collectStatements(tryStatement.finallyBody());
                }
                case RaiseStatement raiseStatement -> collectExpression(raiseStatement.value());
                case ImportStatement importStatement -> {
                    hasImports = true;
                    for (ImportStatement.ModuleAlias module : importStatement.modules()) {
                        registerModuleRequirement(module.moduleName(), module.location());
                        tables.addName(module.bindingName(), module.location());
                    }
                }
                case FromImportStatement fromImportStatement -> {
                    hasImports = true;
                    registerModuleRequirement(fromImportStatement.moduleName(), fromImportStatement.location());
                    for (FromImportStatement.ImportName imported : fromImportStatement.names()) {
                        tables.addName(imported.name().name(), imported.name().location());
                        tables.addName(imported.bindingName(), imported.location());
                        importedNameToModule.put(imported.bindingName(), fromImportStatement.moduleName());
                    }
                }
                case ExportStatement exportStatement -> {
                    for (Name name : exportStatement.names()) {
                        exportedNames.add(name.name());
                        tables.addName(name.name(), name.location());
                    }
                }
                case ReturnStatement returnStatement -> {
                    if (returnStatement.value().isPresent()) {
                        collectExpression(returnStatement.value().orElseThrow());
                    }
                }
                case YieldStatement yieldStatement -> {
                    if (yieldStatement.value().isPresent()) {
                        collectExpression(yieldStatement.value().orElseThrow());
                    }
                }
                case BreakStatement ignored -> {
                }
                case ContinueStatement ignored -> {
                }
                case PassStatement ignored -> {
                }
                default -> throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, statement.location(),
                        "Unsupported statement for compilation: " + statement.getClass().getSimpleName() + ".");
            }
        }
    }

    private void collectUnpackTargets(List<UnpackTarget> targets) throws CompilationException {
        boolean starSeen = false;
        for (UnpackTarget target : targets) {
            if (target.starred()) {
                if (target.nested()) {
                    throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, target.location(),
                            "Starred nested unpacking targets are not supported.");
                }
                if (starSeen) {
                    throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, target.location(),
                            "Multiple starred targets are not allowed in one unpacking pattern.");
                }
                starSeen = true;
            }
            if (target.nested()) {
                collectUnpackTargets(target.children());
            } else {
                collectName(target.name());
            }
        }
    }

    private void collectClass(ClassDefinition classDefinition) throws CompilationException {
        collectName(classDefinition.name());
        collectName(classDefinition.classBody().name());
        if (classDefinition.base().isPresent()) {
            collectExpression(classDefinition.base().orElseThrow());
        }
        for (ClassItem item : classDefinition.items()) {
            switch (item) {
                case FieldDeclaration field -> collectName(field.name());
                case ClassAttribute attribute -> {
                    collectName(attribute.name());
                    collectExpression(attribute.value());
                }
                case MethodDefinition method -> {
                    FunctionDefinition function = method.function();
                    collectName(function.name());
                    for (Name parameter : function.parameters()) {
                        collectName(parameter);
                    }
                    for (Optional<Expression> defaultValue : function.defaults()) {
                        if (defaultValue.isPresent()) {
                            collectExpression(defaultValue.orElseThrow());
                        }
                    }
                    collectStatements(function.body());
                }
                case ClassPass ignored -> {
                }
            }
        }
        BindingReference declaration = referencesByNode.get(classDefinition.name());
        if (declaration != null) {
            classesBySymbolId.put(declaration.symbolId(), classDefinition);
        }
        for (Scope scope : resolution.scopes()) {
            if (scope.isClass() && scope.function().orElse(null) == classDefinition.classBody()) {
                scopesByClass.put(classDefinition, scope);
                break;
            }
        }
    }

    private void collectExpression(Expression expression) throws CompilationException {
        switch (expression) {
            case Literal literal -> {
                PbcModule.Constant constant = constant(literal);
                if (constant == null) {
                    noneLiterals.add(literal);
                } else {
                    literalConstants.put(literal, constant);
                    tables.addConstant(constant, literal.location());
                }
            }
            case Name name -> collectName(name);
            case UnaryExpression unary -> collectExpression(unary.operand());
            case AwaitExpression await -> collectExpression(await.operand());
            case BinaryExpression binary -> {
                collectExpression(binary.left());
                collectExpression(binary.right());
            }
            case ComparisonExpression comparison -> {
                collectExpression(comparison.left());
                collectExpression(comparison.right());
            }
            case ConditionalExpression conditional -> {
                collectExpression(conditional.condition());
                collectExpression(conditional.ifTrue());
                collectExpression(conditional.ifFalse());
            }
            case FunctionCall call -> {
                collectExpression(call.callee());
                for (Expression argument : call.arguments()) {
                    collectExpression(argument);
                }
                for (KeywordArgument keyword : call.keywords()) {
                    collectName(keyword.name());
                    collectExpression(keyword.value());
                    keywordCalls = true;
                }
                if (call.positionalExpansion().isPresent()) {
                    collectExpression(call.positionalExpansion().orElseThrow());
                    keywordCalls = true;
                }
                if (call.keywordExpansion().isPresent()) {
                    collectExpression(call.keywordExpansion().orElseThrow());
                    keywordCalls = true;
                }
            }
            case AttributeAccess access -> {
                collectExpression(access.object());
                collectName(access.attribute());
            }
            case ListLiteral list -> {
                for (Expression element : list.elements()) {
                    collectExpression(element);
                }
            }
            case DictLiteral dict -> {
                for (DictEntry entry : dict.entries()) {
                    collectExpression(entry.key());
                    collectExpression(entry.value());
                }
            }
            case ListComprehension comprehension -> collectExpression(comprehension.loweredCall());
            case DictComprehension comprehension -> collectExpression(comprehension.loweredCall());
            case Subscript subscript -> {
                collectExpression(subscript.object());
                collectExpression(subscript.index());
            }
            case Slice slice -> {
                collectExpression(slice.object());
                if (slice.start().isPresent()) collectExpression(slice.start().orElseThrow());
                if (slice.stop().isPresent()) collectExpression(slice.stop().orElseThrow());
                if (slice.step().isPresent()) collectExpression(slice.step().orElseThrow());
            }
            case LambdaExpression lambda -> {
                collectName(lambda.definition().name());
                collectStatements(lambda.definition().body());
            }
            case SuperExpression ignored -> {
            }
            default -> throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, expression.location(),
                    "Unsupported expression for compilation: " + expression.getClass().getSimpleName() + ".");
        }
    }

    private void collectName(Name name) throws CompilationException {
        tables.addName(name.name(), name.location());
    }

    private void collectTypeMetadata() throws CompilationException {
        for (FunctionPlan plan : allPlans) {
            if (plan.functionId <= 0 || plan.definition == null) {
                continue;
            }
            FunctionDefinition func = plan.definition;
            boolean hasAnnotations = func.hasAnnotations();
            if (!hasAnnotations) {
                continue;
            }
            List<dev.powerup.language.types.TypeDescriptor> paramTypes = new ArrayList<>();
            for (Optional<TypeExpr> ann : func.parameterAnnotations()) {
                if (ann.isPresent()) {
                    var result = dev.powerup.language.types.TypeResolver.resolve(ann.orElseThrow());
                    dev.powerup.language.types.TypeDescriptor resolved = resolveTypeWithImports(
                            result.descriptor());
                    paramTypes.add(resolved);
                    collectClassRefNames(resolved);
                } else {
                    paramTypes.add(dev.powerup.language.types.TypeDescriptor.unknown());
                }
            }
            dev.powerup.language.types.TypeDescriptor returnType =
                    dev.powerup.language.types.TypeDescriptor.unknown();
            if (func.returnAnnotation().isPresent()) {
                var r = dev.powerup.language.types.TypeResolver.resolve(
                        func.returnAnnotation().orElseThrow());
                dev.powerup.language.types.TypeDescriptor resolvedReturn = resolveTypeWithImports(
                        r.descriptor());
                collectClassRefNames(resolvedReturn);
                returnType = resolvedReturn;
            }
            typeRecords.add(new dev.powerup.runtime.pbc.TypeMetadata.FunctionTypes(
                    plan.functionId, paramTypes, returnType, true));
        }
    }

    private void collectGlobalTypeMetadata() throws CompilationException {
        for (Statement statement : program.statements()) {
            if (statement instanceof Assignment assignment && assignment.annotation().isPresent()) {
                BindingReference ref = referencesByNode.get(assignment.target());
                if (ref == null || ref.category() != AccessCategory.GLOBAL) {
                    continue;
                }
                Integer slot = modulePlan.globalBySymbol.get(ref.symbolId());
                if (slot == null) {
                    continue;
                }
                var resolved = dev.powerup.language.types.TypeResolver.resolve(
                        assignment.annotation().orElseThrow());
                dev.powerup.language.types.TypeDescriptor descriptor = resolveTypeWithImports(
                        resolved.descriptor());
                if (descriptor.isUnknown()) {
                    continue;
                }
                collectClassRefNames(descriptor);
                globalTypeRecords.put(slot, descriptor);
            }
        }
    }

    private void collectFieldTypeMetadata() throws CompilationException {
        for (Statement statement : program.statements()) {
            if (statement instanceof ClassDefinition classDef) {
                collectFieldTypeMetadataFromClass(classDef);
            }
        }
    }

    private void collectFieldTypeMetadataFromClass(ClassDefinition classDef)
            throws CompilationException {
        String className = classDef.name().name();
        for (ClassItem item : classDef.items()) {
            switch (item) {
                case FieldDeclaration field -> {
                    if (field.annotation().isPresent()) {
                        var resolved = dev.powerup.language.types.TypeResolver.resolve(
                                field.annotation().orElseThrow());
                        dev.powerup.language.types.TypeDescriptor descriptor = resolveTypeWithImports(
                                resolved.descriptor());
                        if (!descriptor.isUnknown()) {
                            collectClassRefNames(descriptor);
                            fieldTypeRecords.put(
                                    new dev.powerup.runtime.pbc.FieldTypeMetadata.Key(
                                            className, field.name().name()),
                                    descriptor);
                        }
                    }
                }
                case ClassAttribute attribute -> {
                    if (attribute.annotation().isPresent()) {
                        var resolved = dev.powerup.language.types.TypeResolver.resolve(
                                attribute.annotation().orElseThrow());
                        dev.powerup.language.types.TypeDescriptor descriptor = resolveTypeWithImports(
                                resolved.descriptor());
                        if (!descriptor.isUnknown()) {
                            collectClassRefNames(descriptor);
                            fieldTypeRecords.put(
                                    new dev.powerup.runtime.pbc.FieldTypeMetadata.Key(
                                            className, attribute.name().name()),
                                    descriptor);
                        }
                    }
                }
                default -> {
                }
            }
        }
    }

    private dev.powerup.language.types.TypeDescriptor resolveTypeWithImports(
            dev.powerup.language.types.TypeDescriptor descriptor) {
        if (descriptor instanceof dev.powerup.language.types.TypeDescriptor.ClassRef cr
                && cr.moduleName().isEmpty()) {
            String sourceModule = importedNameToModule.get(cr.className());
            if (sourceModule != null) {
                return new dev.powerup.language.types.TypeDescriptor.ClassRef(
                        cr.className(), Optional.of(sourceModule));
            }
        } else if (descriptor instanceof dev.powerup.language.types.TypeDescriptor.Union union) {
            List<dev.powerup.language.types.TypeDescriptor> resolvedMembers = new ArrayList<>();
            for (dev.powerup.language.types.TypeDescriptor member : union.members()) {
                resolvedMembers.add(resolveTypeWithImports(member));
            }
            return new dev.powerup.language.types.TypeDescriptor.Union(resolvedMembers);
        } else if (descriptor instanceof dev.powerup.language.types.TypeDescriptor.Collection collection) {
            List<dev.powerup.language.types.TypeDescriptor> resolvedElements = new ArrayList<>();
            for (dev.powerup.language.types.TypeDescriptor element : collection.elementTypes()) {
                resolvedElements.add(resolveTypeWithImports(element));
            }
            return new dev.powerup.language.types.TypeDescriptor.Collection(
                    collection.kind(), resolvedElements);
        }
        return descriptor;
    }

    private void collectClassRefNames(dev.powerup.language.types.TypeDescriptor type)
            throws CompilationException {
        if (type instanceof dev.powerup.language.types.TypeDescriptor.ClassRef cr) {
            if (cr.moduleName().isPresent()) {
                tables.addName(cr.moduleName().orElseThrow(), program.location());
            }
            tables.addName(cr.displayName(), program.location());
            tables.addName(cr.className(), program.location());
        } else if (type instanceof dev.powerup.language.types.TypeDescriptor.Union union) {
            for (dev.powerup.language.types.TypeDescriptor member : union.members()) {
                collectClassRefNames(member);
            }
        } else if (type instanceof dev.powerup.language.types.TypeDescriptor.Collection collection) {
            for (dev.powerup.language.types.TypeDescriptor element : collection.elementTypes()) {
                collectClassRefNames(element);
            }
        } else if (type instanceof dev.powerup.language.types.TypeDescriptor.Function func) {
            for (dev.powerup.language.types.TypeDescriptor param : func.parameterTypes()) {
                collectClassRefNames(param);
            }
            collectClassRefNames(func.returnType());
        }
    }

    private void sortModuleRequirements() {
        moduleRequirements.sort(CompilerEngine::compareUtf8);
        moduleRequirementIndexes.clear();
        for (int index = 0; index < moduleRequirements.size(); index++) {
            moduleRequirementIndexes.put(moduleRequirements.get(index), index);
        }
    }

    private void registerModuleRequirement(String moduleName, SourceLocation location) throws CompilationException {
        if (moduleRequirementIndexes.containsKey(moduleName)) {
            return;
        }
        if (moduleRequirements.size() >= limits.maxModules()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, location,
                    "Module requirement limit exceeded.");
        }
        tables.addName(moduleName, location);
        moduleRequirementIndexes.put(moduleName, moduleRequirements.size());
        moduleRequirements.add(moduleName);
    }

    private PbcModule.Constant constant(Literal literal) throws CompilationException {
        return switch (literal.kind()) {
            case NONE -> null;
            case TRUE -> PbcModule.Constant.bool(true);
            case FALSE -> PbcModule.Constant.bool(false);
            case INTEGER -> PbcModule.Constant.integer(integer(literal));
            case FLOAT -> PbcModule.Constant.floating(floating(literal));
            case STRING -> PbcModule.Constant.string(PbcModule.Text.of(string(literal)));
        };
    }

    private long integer(Literal literal) throws CompilationException {
        String value = literal.value().replace("_", "");
        try {
            BigInteger parsed;
            if (value.startsWith("0x") || value.startsWith("0X")) {
                parsed = new BigInteger(value.substring(2), 16);
            } else if (value.startsWith("0o") || value.startsWith("0O")) {
                parsed = new BigInteger(value.substring(2), 8);
            } else if (value.startsWith("0b") || value.startsWith("0B")) {
                parsed = new BigInteger(value.substring(2), 2);
            } else {
                if (!value.matches("[0-9]+")) {
                    throw new NumberFormatException();
                }
                parsed = new BigInteger(value, 10);
            }
            if (parsed.compareTo(LONG_MIN) < 0 || parsed.compareTo(LONG_MAX) > 0) {
                throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                        "Integer literal is outside the signed 64-bit range.");
            }
            return parsed.longValue();
        } catch (NumberFormatException | IndexOutOfBoundsException exception) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                    "Invalid integer literal '" + literal.value() + "'.");
        }
    }

    private double floating(Literal literal) throws CompilationException {
        String value = literal.value().replace("_", "");
        if (!DECIMAL_FLOAT.matcher(value).matches()) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                    "Invalid floating-point literal '" + literal.value() + "'.");
        }
        try {
            double parsed = Double.parseDouble(value);
            if (Double.isNaN(parsed)) {
                throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                        "NaN is not a floating-point literal.");
            }
            return parsed;
        } catch (NumberFormatException exception) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                    "Invalid floating-point literal '" + literal.value() + "'.");
        }
    }

    private String string(Literal literal) throws CompilationException {
        String value = literal.value();
        if (value.length() < 2) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(), "Invalid string literal.");
        }
        char quote = value.charAt(0);
        if ((quote != '\'' && quote != '"') || value.charAt(value.length() - 1) != quote) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(), "Invalid string literal.");
        }
        StringBuilder result = new StringBuilder();
        int index = 1;
        int end = value.length() - 1;
        while (index < end) {
            char current = value.charAt(index++);
            if (current != '\\') {
                result.append(current);
                continue;
            }
            if (index >= end) {
                throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                        "String literal ends with an incomplete escape.");
            }
            char escaped = value.charAt(index++);
            switch (escaped) {
                case '\\' -> result.append('\\');
                case '\'' -> result.append('\'');
                case '"' -> result.append('"');
                case 'n' -> result.append('\n');
                case 'r' -> result.append('\r');
                case 't' -> result.append('\t');
                case 'b' -> result.append('\b');
                case 'f' -> result.append('\f');
                case 'v' -> result.append('\u000B');
                case 'a' -> result.append('\u0007');
                case 'x' -> result.append((char) readHex(value, index, end, 2, literal));
                case 'u' -> result.append((char) readHex(value, index, end, 4, literal));
                case 'U' -> {
                    long codePoint = readHex(value, index, end, 8, literal);
                    if (codePoint > 0x10FFFFL || codePoint >= 0xD800L && codePoint <= 0xDFFFL) {
                        throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                                "String escape is not a Unicode scalar value.");
                    }
                    index += 8;
                    result.appendCodePoint((int) codePoint);
                }
                default -> throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                        "Unsupported string escape '\\" + escaped + "'.");
            }
            if (escaped == 'x' || escaped == 'u') {
                index += escaped == 'x' ? 2 : 4;
            }
        }
        String decoded = result.toString();
        if (!validUnicode(decoded)) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                    "String literal contains an unpaired surrogate.");
        }
        return decoded;
    }

    private long readHex(String value, int index, int end, int digits, Literal literal) throws CompilationException {
        if (index + digits > end) {
            throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                    "String escape has too few hexadecimal digits.");
        }
        long result = 0;
        for (int offset = 0; offset < digits; offset++) {
            int digit = Character.digit(value.charAt(index + offset), 16);
            if (digit < 0) {
                throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                        "String escape contains a non-hexadecimal digit.");
            }
            result = (result << 4) | digit;
        }
        return result;
    }

    private void createPlans() throws CompilationException {
        List<Scope> executableScopes = resolution.scopes().stream().filter(Scope::isExecutable).toList();
        if (executableScopes.size() + 1L > limits.maxFunctions()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                    "Function table exceeds the configured limit.");
        }
        modulePlan = new FunctionPlan(0, resolution.moduleScope(), null, 0xFFFF, limits);
        allPlans.add(modulePlan);
        plansByScope.put(modulePlan.scope.id(), modulePlan);
        int nextFunction = 1;
        for (Scope scope : executableScopes) {
            FunctionDefinition definition = scope.function().orElseThrow(
                    () -> new IllegalStateException("Executable scope has no definition"));
            FunctionPlan plan = new FunctionPlan(nextFunction++, scope, definition, 0, limits);
            allPlans.add(plan);
            plansByScope.put(scope.id(), plan);
            plansByDefinition.put(definition, plan);
            if (scope.isClass()) {
                ClassDefinition classDefinition = null;
                for (Map.Entry<ClassDefinition, Scope> entry : scopesByClass.entrySet()) {
                    if (entry.getValue() == scope) {
                        classDefinition = entry.getKey();
                        break;
                    }
                }
                if (classDefinition == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, scope.location(),
                            "Class scope has no class definition.");
                }
                plansByClass.put(classDefinition, plan);
                classPlans.add(new ClassPlan(classPlans.size(), classDefinition, plan));
            }
        }
        for (int index = 1; index < allPlans.size(); index++) {
            FunctionPlan plan = allPlans.get(index);
            if (plan.scope.parentId().isEmpty()) {
                throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                        "Function scope has no parent.");
            }
            Scope parent = resolution.scope(plan.scope.parentId().getAsInt());
            FunctionPlan parentPlan = plansByScope.get(parent.id());
            if (parentPlan == null) {
                if (parent.isClass() && parent.parentId().isPresent()) {
                    parent = resolution.scope(parent.parentId().getAsInt());
                    parentPlan = plansByScope.get(parent.id());
                }
                if (parentPlan == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                            "Function parent is not a module, function, or class scope.");
                }
            }
            plan.parentFunctionId = parentPlan.functionId;
            int depth = 0;
            FunctionPlan current = plan;
            while (current.functionId > 0) {
                FunctionPlan next = allPlans.get(current.parentFunctionId);
                if (next == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                            "Function parent chain is incomplete.");
                }
                if (classPlan(next) == null) {
                    depth++;
                }
                if (depth > limits.maxFunctionParentDepth()) {
                    throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition.location(),
                            "Function parent depth exceeds the configured limit.");
                }
                current = next;
            }
        }
        int nextMember = 0;
        for (ClassPlan classPlan : classPlans) {
            classPlan.firstMemberIndex = nextMember;
            int fields = 0;
            int attributes = 0;
            for (ClassItem item : classPlan.definition.items()) {
                switch (item) {
                    case FieldDeclaration field -> {
                        fieldMemberIds.put(field, nextMember);
                        nextMember++;
                        fields++;
                    }
                    case ClassAttribute attribute -> {
                        attributeMemberIds.put(attribute, nextMember);
                        nextMember++;
                        attributes++;
                    }
                    case MethodDefinition method -> {
                        methodMemberIds.put(method, nextMember);
                        nextMember++;
                    }
                    case ClassPass ignored -> {
                    }
                }
            }
            classPlan.memberCount = nextMember - classPlan.firstMemberIndex;
            classPlan.fieldCount = fields;
            classPlan.classAttributeCount = attributes;
        }
    }

    private void buildLocalMetadata() throws CompilationException {
        for (int index = 1; index < allPlans.size(); index++) {
            FunctionPlan plan = allPlans.get(index);
            List<Symbol> symbols = plan.scope.isClass() ? List.of() : plan.scope.localSymbols();
            int parameterCount = plan.definition.parameters().size();
            if (parameterCount > symbols.size() || parameterCount > limits.maxParameters()
                    || symbols.size() > limits.maxSlots()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition.location(),
                        "Function parameter or local-slot limit exceeded.");
            }
            Set<Integer> captured = new HashSet<>();
            for (Symbol symbol : plan.scope.capturedSymbols()) {
                captured.add(symbol.id());
            }
            for (int slot = 0; slot < symbols.size(); slot++) {
                Symbol symbol = symbols.get(slot);
                boolean parameter = slot < parameterCount;
                if (parameter && symbol.kind() != SymbolKind.PARAMETER) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                            "Parameter slots are not in declaration order.");
                }
                plan.localSymbols.add(symbol);
                plan.localBySymbol.put(symbol.id(), slot);
                if (captured.contains(symbol.id())) {
                    plan.cellBySymbol.put(symbol.id(), plan.cellSymbols.size());
                    plan.cellSymbols.add(symbol);
                }
            }
            if (plan.cellSymbols.size() > limits.maxSlots()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition.location(),
                        "Cell-slot limit exceeded.");
            }
        }
    }

    private void buildFreeMetadata() throws CompilationException {
        for (int index = 1; index < allPlans.size(); index++) {
            FunctionPlan plan = allPlans.get(index);
            Set<String> names = new HashSet<>();
            for (Symbol symbol : plan.scope.freeVariables()) {
                Scope declaringScope = resolution.scope(symbol.scopeId());
                FunctionPlan declaring = plansByScope.get(declaringScope.id());
                if (declaring == null || declaring.functionId == 0) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                            "Free variable does not have a declaring function.");
                }
                int depth = 0;
                FunctionPlan current = plan;
                while (current.functionId != declaring.functionId) {
                    if (current.parentFunctionId < 0 || current.parentFunctionId >= allPlans.size()) {
                        throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                                "Free-variable parent chain is incomplete.");
                    }
                    FunctionPlan next = allPlans.get(current.parentFunctionId);
                    if (classPlan(next) == null) {
                        depth++;
                    }
                    current = next;
                    if (depth > limits.maxFunctionParentDepth()) {
                        throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition.location(),
                                "Free-variable depth exceeds the configured limit.");
                    }
                }
                Integer cell = declaring.cellBySymbol.get(symbol.id());
                if (cell == null || !names.add(symbol.name())) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, plan.definition.location(),
                            "Free-variable capture metadata is inconsistent.");
                }
                plan.freeBySymbol.put(symbol.id(), plan.freeBindings.size());
                plan.freeBindings.add(new FreeBinding(symbol, depth, cell));
            }
            if (plan.freeBindings.size() > limits.maxSlots()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition.location(),
                        "Free-slot limit exceeded.");
            }
        }
    }

    private void buildModuleMetadata() throws CompilationException {
        List<Symbol> globals = new ArrayList<>();
        for (Symbol symbol : resolution.symbols()) {
            if (symbol.scopeId() == resolution.moduleScope().id()) {
                globals.add(symbol);
            }
        }
        globals.sort((left, right) -> compareUtf8(left.name(), right.name()));
        for (Symbol symbol : globals) {
            if (modulePlan.globalBySymbol.size() >= limits.maxSlots()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                        "Global-slot limit exceeded.");
            }
            modulePlan.globalBySymbol.put(symbol.id(), modulePlan.globalSymbols.size());
            modulePlan.globalSymbols.add(symbol);
        }
        Map<Integer, Symbol> builtins = new HashMap<>();
        for (BindingReference reference : resolution.references()) {
            if (reference.category() == AccessCategory.BUILTIN) {
                Symbol symbol = resolution.symbol(reference.symbolId());
                builtins.put(symbol.id(), symbol);
            }
        }
        List<Symbol> builtinSymbols = new ArrayList<>(builtins.values());
        builtinSymbols.sort((left, right) -> compareUtf8(left.name(), right.name()));
        for (Symbol symbol : builtinSymbols) {
            if (modulePlan.builtinBySymbol.size() >= limits.maxSlots()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                        "Built-in slot limit exceeded.");
            }
            modulePlan.builtinBySymbol.put(symbol.id(), modulePlan.builtinSymbols.size());
            modulePlan.builtinSymbols.add(symbol);
        }
    }

    private void checkOptions() throws CompilationException {
        int requiredSections = hasGeneratorFunctions() || hasExtendedFunctions() || keywordCalls
                || !classPlans.isEmpty() ? 8 : 6;
        if (limits.maxSections() < requiredSections || options.recursionLimit() > limits.maxRecursionDeclaration()
                || options.recursionLimit() > limits.maxCallDepth()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                    "Compiler options exceed the active PBC verification profile.");
        }
        for (String name : options.builtinRegistry().names()) {
            if (!options.verificationProfile().builtinNames().contains(name)) {
                throw error(CompilationDiagnosticCodes.INVALID_NAME, program.location(),
                        "Built-in registry and verification profile disagree about '" + name + "'.");
            }
        }
    }

    private void compileFunctions() throws CompilationException {
        for (FunctionPlan plan : allPlans) {
            ArrayDeque<LoopContext> loops = new ArrayDeque<>();
            if (plan.functionId == 0) {
                emitStatements(program.statements(), plan, loops);
                plan.emitter.emitSynthetic(PbcOpcode.HALT, program.location());
            } else {
                ClassPlan classPlan = classPlan(plan);
                if (classPlan != null) {
                    emitClassBody(classPlan, plan);
                } else {
                    emitStatements(plan.definition.body(), plan, loops);
                    plan.emitter.emitSynthetic(PbcOpcode.LOAD_NONE, plan.definition.location());
                    plan.emitter.emitSynthetic(PbcOpcode.RETURN, plan.definition.location());
                }
            }
            plan.relocated = plan.emitter.relocate();
            if (plan.functionId > 0 && plan.definition.generator() && !plan.definition.async()) {
                if (!containsGeneratorYield(plan)) {
                    plan.emitter.prependGeneratorAnchor(plan.definition.location());
                    plan.relocated = plan.emitter.relocate();
                }
                if (!containsGeneratorYield(plan)) {
                    throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                            plan.definition.location(), "Generator function has no yield instruction after relocation.");
                }
            }
        }
    }

    private int defaultCount(FunctionDefinition function) {
        int count = 0;
        for (Optional<Expression> defaultValue : function.defaults()) {
            if (defaultValue.isPresent()) {
                count++;
            }
        }
        return count;
    }

    private void emitDefaults(FunctionDefinition function, FunctionPlan plan) throws CompilationException {
        for (Optional<Expression> defaultValue : function.defaults()) {
            if (defaultValue.isPresent()) {
                emitExpression(defaultValue.orElseThrow(), plan);
            }
        }
    }

    private ClassPlan classPlan(FunctionPlan plan) {
        for (ClassPlan candidate : classPlans) {
            if (candidate.function == plan) {
                return candidate;
            }
        }
        return null;
    }

    private ClassPlan classPlan(ClassDefinition definition) {
        if (definition == null) {
            return null;
        }
        for (ClassPlan candidate : classPlans) {
            if (candidate.definition == definition) {
                return candidate;
            }
        }
        return null;
    }

    private void emitClassBody(ClassPlan classPlan, FunctionPlan plan) throws CompilationException {
        plan.emitter.entryStackHeight(1);
        plan.emitter.emitSynthetic(PbcOpcode.BUILD_CLASS, classPlan.classId, classPlan.definition.location());
        for (ClassItem item : classPlan.definition.items()) {
            switch (item) {
                case ClassAttribute attribute -> {
                    emitExpression(attribute.value(), plan);
                    plan.emitter.emitSynthetic(PbcOpcode.STORE_CLASS_MEMBER, attributeMemberIds.get(attribute),
                            attribute.location());
                }
                case MethodDefinition method -> {
                    emitDefaults(method.function(), plan);
                    plan.emitter.emitMakeMethod(methodMemberIds.get(method), defaultCount(method.function()),
                            method.location());
                    plan.emitter.emitSynthetic(PbcOpcode.STORE_CLASS_MEMBER, methodMemberIds.get(method), method.location());
                }
                case FieldDeclaration field -> {
                }
                case ClassPass pass -> {
                }
            }
        }
        plan.emitter.emitSynthetic(PbcOpcode.LOAD_CLASS, classPlan.definition.location());
        plan.emitter.emitSynthetic(PbcOpcode.RETURN, classPlan.definition.location());
    }

    private boolean containsGeneratorYield(FunctionPlan plan) {
        for (InstructionEmitter.Instruction instruction : plan.relocated.instructions()) {
            if (instruction.opcode() == PbcOpcode.YIELD_VALUE) {
                return true;
            }
        }
        return false;
    }

    private int forLoopDepth(ArrayDeque<LoopContext> loops) {
        int depth = 0;
        for (LoopContext loop : loops) {
            if (loop.forLoop()) {
                depth++;
            }
        }
        return depth;
    }

    private void emitStatements(List<Statement> statements, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        for (Statement statement : statements) {
            emitStatement(statement, plan, loops);
        }
    }

    private void emitStatement(Statement statement, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        boolean previous = emitter.synthetic();
        emitter.synthetic(program.isSynthetic(statement));
        try {
            emitStatementInternal(statement, plan, loops);
        } finally {
            emitter.synthetic(previous);
        }
    }

    private void emitStatementInternal(Statement statement, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        switch (statement) {
            case Assignment assignment -> {
                emitExpression(assignment.value(), plan);
                BindingReference ref = referencesByNode.get(assignment.target());
                dev.powerup.language.types.TypeDescriptor storeType = null;
                if (ref != null && ref.category() == AccessCategory.LOCAL) {
                    Map<String, dev.powerup.language.types.TypeDescriptor> typedLocals =
                            typedLocalsByPlan.computeIfAbsent(plan, k -> new HashMap<>());
                    if (assignment.annotation().isPresent()) {
                        var resolved = dev.powerup.language.types.TypeResolver.resolve(
                                assignment.annotation().orElseThrow());
                        dev.powerup.language.types.TypeDescriptor descriptor = resolveTypeWithImports(
                                resolved.descriptor());
                        if (!descriptor.isUnknown()) {
                            typedLocals.put(assignment.target().name(), descriptor);
                            storeType = descriptor;
                        }
                    } else {
                        storeType = typedLocals.get(assignment.target().name());
                    }
                }
                emitStore(assignment.target(), plan);
                if (storeType != null) {
                    localStoreTypes.put(emitter.lastInstruction(), storeType);
                }
            }
            case SubscriptAssignment subscriptAssignment -> {
                Subscript target = subscriptAssignment.target();
                emitExpression(target.object(), plan);
                emitExpression(target.index(), plan);
                emitExpression(subscriptAssignment.value(), plan);
                emitter.emit(PbcOpcode.SET_ITEM, subscriptAssignment.location());
            }
            case UnpackAssignment unpack -> {
                emitExpression(unpack.value(), plan);
                if (hasNestedUnpackTargets(unpack.targets())) {
                    int patternIndex = addUnpackPattern(unpack.targets());
                    int leafCount = unpackLeafCount(unpack.targets());
                    emitter.emitUnpackSequenceNested(patternIndex, leafCount, unpack.location());
                    emitUnpackStores(unpack.targets(), plan);
                } else {
                    int count = unpack.targets().size();
                    int starPos = 0xFFFF;
                    for (int i = 0; i < unpack.targets().size(); i++) {
                        if (unpack.targets().get(i).starred()) {
                            starPos = i;
                            break;
                        }
                    }
                    long operand = ((long) starPos << 16) | (count & 0xFFFF);
                    emitter.emit(PbcOpcode.UNPACK_SEQUENCE, operand, unpack.location());
                    for (UnpackTarget target : unpack.targets()) {
                        emitStore(target.name(), plan);
                    }
                }
            }
            case ListAppendStatement append -> {
                emitLoad(append.target(), plan);
                emitExpression(append.value(), plan);
                emitter.emit(PbcOpcode.APPEND_LIST, append.location());
            }
            case ExpressionStatement expressionStatement -> {
                emitExpression(expressionStatement.expression(), plan);
                emitter.emit(PbcOpcode.POP, expressionStatement.location());
            }
            case FunctionDefinition function -> {
                FunctionPlan nested = plansByDefinition.get(function);
                if (nested == null || nested.functionId > 0xFFFF) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, function.location(),
                            "Function has no valid PBC function identifier.");
                }
                emitDefaults(function, plan);
                emitter.emitMakeFunction(nested.functionId, defaultCount(function), function.location());
                emitStore(function.name(), plan);
            }
            case ClassDefinition classDefinition -> {
                FunctionPlan classFunction = plansByClass.get(classDefinition);
                if (classFunction == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, classDefinition.location(),
                            "Class has no synthetic class-body function.");
                }
                emitter.emitSynthetic(PbcOpcode.MAKE_FUNCTION, classFunction.functionId,
                        classDefinition.location());
                if (classDefinition.base().isPresent()) {
                    emitExpression(classDefinition.base().orElseThrow(), plan);
                } else {
                    emitter.emitSynthetic(PbcOpcode.LOAD_NONE, classDefinition.location());
                }
                emitter.emitSynthetic(PbcOpcode.CALL, 1, classDefinition.location());
                emitStore(classDefinition.name(), plan);
            }
            case AttributeAssignment assignment -> {
                if (classPlans.isEmpty()) {
                    throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, assignment.location(),
                            "Attribute assignment requires an OOP language module.");
                }
                emitExpression(assignment.target().object(), plan);
                emitExpression(assignment.value(), plan);
                emitter.emit(PbcOpcode.STORE_OBJECT_ATTR, tables.nameIndex(assignment.target().attribute().name()),
                        assignment.location());
            }
            case IfStatement ifStatement -> emitIf(ifStatement, plan, loops);
            case WhileStatement whileStatement -> emitWhile(whileStatement, plan, loops);
            case ForStatement forStatement -> emitFor(forStatement, plan, loops);
            case TryStatement tryStatement -> emitTry(tryStatement, plan, loops);
            case RaiseStatement raiseStatement -> {
                emitExpression(raiseStatement.value(), plan);
                emitter.emit(PbcOpcode.RAISE, raiseStatement.location());
            }
            case ReturnStatement returnStatement -> {
                if (returnStatement.value().isPresent()) {
                    emitExpression(returnStatement.value().orElseThrow(), plan);
                } else {
                    emitter.emit(PbcOpcode.LOAD_NONE, returnStatement.location());
                }
                int forDepth = forLoopDepth(loops);
                if (forDepth > 0) {
                    emitter.emit(PbcOpcode.ROT, forDepth + 1L, returnStatement.location());
                    for (int index = 0; index < forDepth; index++) {
                        emitter.emit(PbcOpcode.POP, returnStatement.location());
                    }
                }
                emitter.emit(PbcOpcode.RETURN, returnStatement.location());
            }
            case YieldStatement yieldStatement -> {
                if (plan.functionId == 0 || plan.definition == null || !plan.definition.generator()) {
                    throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW,
                            yieldStatement.location(), "Yield is only valid inside a generator function.");
                }
                if (yieldStatement.value().isPresent()) {
                    emitExpression(yieldStatement.value().orElseThrow(), plan);
                } else {
                    emitter.emit(PbcOpcode.LOAD_NONE, yieldStatement.location());
                }
                emitter.emit(PbcOpcode.YIELD_VALUE, yieldStatement.location());
            }
            case BreakStatement breakStatement -> {
                LoopContext loop = loops.peek();
                if (loop == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, breakStatement.location(),
                            "Break has no enclosing loop.");
                }
                if (loop.forLoop()) {
                    emitter.emit(PbcOpcode.POP, breakStatement.location());
                }
                emitter.jump(PbcOpcode.JUMP, loop.breakLabel(), breakStatement.location());
            }
            case ContinueStatement continueStatement -> {
                LoopContext loop = loops.peek();
                if (loop == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, continueStatement.location(),
                            "Continue has no enclosing loop.");
                }
                emitter.jump(PbcOpcode.JUMP, loop.continueLabel(), continueStatement.location());
            }
            case PassStatement ignored -> {
            }
            case ImportStatement importStatement -> {
                for (ImportStatement.ModuleAlias module : importStatement.modules()) {
                    int requirementIndex = moduleRequirementIndexes.get(module.moduleName());
                    emitter.emit(PbcOpcode.IMPORT_MODULE, requirementIndex, importStatement.location());
                    emitStoreGlobalByName(module.bindingName(), importStatement.location(), plan);
                }
            }
            case FromImportStatement fromImportStatement -> {
                if (fromImportStatement.wildcard()) {
                    throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, fromImportStatement.location(),
                            "Wildcard imports are not yet supported.");
                }
                int requirementIndex = moduleRequirementIndexes.get(fromImportStatement.moduleName());
                emitter.emit(PbcOpcode.IMPORT_MODULE, requirementIndex, fromImportStatement.location());
                for (FromImportStatement.ImportName imported : fromImportStatement.names()) {
                    emitter.emit(PbcOpcode.DUP, fromImportStatement.location());
                    emitter.emit(PbcOpcode.LOAD_ATTR, tables.nameIndex(imported.name().name()),
                            imported.location());
                    emitStoreGlobalByName(imported.bindingName(), imported.location(), plan);
                }
                emitter.emit(PbcOpcode.POP, fromImportStatement.location());
            }
            case ExportStatement ignored -> {
            }
            default -> throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, statement.location(),
                    "Unsupported statement for compilation: " + statement.getClass().getSimpleName() + ".");
        }
    }

    private boolean hasNestedUnpackTargets(List<UnpackTarget> targets) {
        for (UnpackTarget target : targets) {
            if (target.nested() || hasNestedUnpackTargets(target.children())) {
                return true;
            }
        }
        return false;
    }

    private int addUnpackPattern(List<UnpackTarget> targets) throws CompilationException {
        List<UnpackPattern.Element> elements = new ArrayList<>();
        for (UnpackTarget target : targets) {
            if (target.nested()) {
                elements.add(UnpackPattern.Element.nested(addUnpackPattern(target.children())));
            } else {
                elements.add(UnpackPattern.Element.name(tables.nameIndex(target.name().name()), target.starred()));
            }
        }
        if (unpackPatterns.size() >= limits.maxInstructions()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, targets.get(0).location(),
                    "Unpack pattern table exceeds the configured limit.");
        }
        unpackPatterns.add(new UnpackPattern(elements));
        return unpackPatterns.size() - 1;
    }

    private int unpackLeafCount(List<UnpackTarget> targets) throws CompilationException {
        long count = 0;
        for (UnpackTarget target : targets) {
            count += target.nested() ? unpackLeafCount(target.children()) : 1;
            if (count > limits.maxStack() || count > Integer.MAX_VALUE) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, targets.get(0).location(),
                        "Unpacking pattern exceeds the operand-stack limit.");
            }
        }
        return (int) count;
    }

    private void emitUnpackStores(List<UnpackTarget> targets, FunctionPlan plan) throws CompilationException {
        for (UnpackTarget target : targets) {
            if (target.nested()) {
                emitUnpackStores(target.children(), plan);
            } else {
                emitStore(target.name(), plan);
            }
        }
    }

    private void emitStoreGlobalByName(String name, SourceLocation location, FunctionPlan plan)
            throws CompilationException {
        for (Symbol symbol : resolution.symbols()) {
            if (symbol.scopeId() == resolution.moduleScope().id() && symbol.name().equals(name)) {
                Integer slot = modulePlan.globalBySymbol.get(symbol.id());
                if (slot == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, location,
                            "Global slot is missing for '" + name + "'.");
                }
                plan.emitter.emit(PbcOpcode.STORE_GLOBAL, slot.longValue(), location);
                return;
            }
        }
        throw error(CompilationDiagnosticCodes.INVALID_BINDING, location,
                "No module binding found for '" + name + "'.");
    }

    private void emitIf(IfStatement statement, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        Label end = emitter.label();
        Label next = emitter.label();
        emitExpression(statement.condition(), plan);
        emitter.jumpSynthetic(PbcOpcode.JUMP_IF_FALSE, next, statement.location());
        emitStatements(statement.thenBody(), plan, loops);
        emitter.jumpSynthetic(PbcOpcode.JUMP, end, statement.location());
        emitter.mark(next);
        for (ElifBranch branch : statement.elifBranches()) {
            Label following = emitter.label();
            emitExpression(branch.condition(), plan);
            emitter.jumpSynthetic(PbcOpcode.JUMP_IF_FALSE, following, branch.location());
            emitStatements(branch.body(), plan, loops);
            emitter.jumpSynthetic(PbcOpcode.JUMP, end, branch.location());
            emitter.mark(following);
        }
        emitStatements(statement.elseBody(), plan, loops);
        emitter.mark(end);
    }

    private void emitWhile(WhileStatement statement, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        Label condition = emitter.label();
        Label exit = emitter.label();
        emitter.mark(condition);
        emitExpression(statement.condition(), plan);
        emitter.jumpSynthetic(PbcOpcode.JUMP_IF_FALSE, exit, statement.location());
        loops.push(new LoopContext(exit, condition, false));
        emitStatements(statement.body(), plan, loops);
        loops.pop();
        emitter.jumpSynthetic(PbcOpcode.JUMP, condition, statement.location());
        emitter.mark(exit);
    }

    private void emitFor(ForStatement statement, FunctionPlan plan,
            ArrayDeque<LoopContext> loops) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        Label iterator = emitter.label();
        Label exit = emitter.label();
        emitExpression(statement.iterable(), plan);
        emitter.emitSynthetic(PbcOpcode.GET_ITER, statement.iterable().location());
        emitter.mark(iterator);
        emitter.jumpSynthetic(PbcOpcode.FOR_ITER, exit, statement.location());
        loops.push(new LoopContext(exit, iterator, true));
        emitStore(statement.target(), plan);
        emitStatements(statement.body(), plan, loops);
        loops.pop();
        emitter.jumpSynthetic(PbcOpcode.JUMP, iterator, statement.location());
        emitter.mark(exit);
    }

    private void emitTry(TryStatement statement, FunctionPlan plan, ArrayDeque<LoopContext> loops)
            throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        boolean hasFinally = !statement.finallyBody().isEmpty();
        if (statement.handlers().isEmpty() && !hasFinally) {
            throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, statement.location(),
                    "Try statement requires except or finally.");
        }
        Label continuation = emitter.label();
        Label finallyHandler = hasFinally ? emitter.label() : null;
        Label finallyCleanup = hasFinally ? emitter.label() : null;
        Label elseLabel = statement.elseBody().isEmpty() ? null : emitter.label();
        Label outerStart = hasFinally ? emitter.label() : null;
        if (hasFinally) {
            InstructionEmitter.ExceptionRegion outer = emitter.exceptionRegion(PbcOpcode.SETUP_FINALLY,
                    outerStart, finallyHandler, finallyHandler, finallyCleanup, null, statement.location());
            emitter.mark(outerStart);
            emitter.emitSetup(outer, true);
        }

        int handlerCount = statement.handlers().size();
        List<Label> setupLabels = new ArrayList<>();
        List<Label> endLabels = new ArrayList<>();
        List<Label> handlerLabels = new ArrayList<>();
        List<InstructionEmitter.ExceptionRegion> regions = new ArrayList<>();
        for (int index = 0; index < handlerCount; index++) {
            setupLabels.add(emitter.label());
            endLabels.add(emitter.label());
            handlerLabels.add(emitter.label());
        }
        for (int index = 0; index < handlerCount; index++) {
            ExceptClause handler = statement.handlers().get(index);
            String exceptionName = handler.exceptionType().map(Name::name).orElse(null);
            regions.add(emitter.exceptionRegion(PbcOpcode.SETUP_EXCEPT, setupLabels.get(index), endLabels.get(index),
                    handlerLabels.get(index), null, exceptionName, handler.location()));
        }
        for (int index = handlerCount - 1; index >= 0; index--) {
            emitter.mark(setupLabels.get(index));
            emitter.emitSetup(regions.get(index), true);
        }

        emitAnchoredSuite(statement.body(), plan, loops, statement.location());
        for (int index = 0; index < handlerCount; index++) {
            emitter.mark(endLabels.get(index));
            emitter.emitSynthetic(PbcOpcode.LOAD_NONE, statement.location());
            emitter.emitSynthetic(PbcOpcode.POP, statement.location());
        }
        Label normalTarget = elseLabel != null ? elseLabel : hasFinally ? finallyHandler : continuation;
        emitter.jumpSynthetic(PbcOpcode.JUMP, normalTarget, statement.location());

        for (int index = 0; index < handlerCount; index++) {
            ExceptClause handler = statement.handlers().get(index);
            emitter.mark(handlerLabels.get(index));
            if (handler.binding().isPresent()) {
                emitStore(handler.binding().orElseThrow(), plan);
            } else {
                emitter.emitSynthetic(PbcOpcode.POP, handler.location());
            }
            emitAnchoredSuite(handler.body(), plan, loops, handler.location());
            emitter.jumpSynthetic(PbcOpcode.JUMP, hasFinally ? finallyHandler : continuation, handler.location());
        }

        if (elseLabel != null) {
            emitter.mark(elseLabel);
            emitAnchoredSuite(statement.elseBody(), plan, loops, statement.location());
            if (hasFinally) {
                emitter.jumpSynthetic(PbcOpcode.JUMP, finallyHandler, statement.location());
            }
        }
        if (hasFinally) {
            emitter.mark(finallyHandler);
            emitAnchoredSuite(statement.finallyBody(), plan, loops, statement.location());
            emitter.emitSynthetic(PbcOpcode.END_FINALLY, statement.location());
            emitter.mark(finallyCleanup);
        }
        emitter.mark(continuation);
    }

    private void emitAnchoredSuite(List<Statement> statements, FunctionPlan plan, ArrayDeque<LoopContext> loops,
            SourceLocation location) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        Label anchor = emitter.label();
        emitter.emitSynthetic(PbcOpcode.LOAD_NONE, location);
        emitter.emitSynthetic(PbcOpcode.NOT, location);
        emitter.jumpSynthetic(PbcOpcode.JUMP_IF_FALSE, anchor, location);
        emitStatements(statements, plan, loops);
        emitter.mark(anchor);
    }

    private void emitExpression(Expression expression, FunctionPlan plan) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        boolean previous = emitter.synthetic();
        emitter.synthetic(program.isSynthetic(expression));
        try {
            emitExpressionInternal(expression, plan);
        } finally {
            emitter.synthetic(previous);
        }
    }

    private void emitExpressionInternal(Expression expression, FunctionPlan plan)
            throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        switch (expression) {
            case Literal literal -> {
                if (noneLiterals.contains(literal)) {
                    emitter.emit(PbcOpcode.LOAD_NONE, literal.location());
                } else {
                    PbcModule.Constant constant = literalConstants.get(literal);
                    if (constant == null) {
                        throw error(CompilationDiagnosticCodes.INVALID_LITERAL, literal.location(),
                                "Literal was not collected.");
                    }
                    emitter.emit(PbcOpcode.LOAD_CONST, tables.constantIndex(constant), literal.location());
                }
            }
            case Name name -> emitLoad(name, plan);
            case UnaryExpression unary -> {
                if (unary.operator() == UnaryOperator.PLUS) {
                    throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, unary.location(),
                            "Unary plus cannot be represented faithfully by the PBC v1.0 instruction set.");
                }
                emitExpression(unary.operand(), plan);
                emitter.emit(unary.operator() == UnaryOperator.MINUS ? PbcOpcode.NEGATE : PbcOpcode.NOT,
                        unary.location());
            }
            case AwaitExpression await -> {
                emitExpression(await.operand(), plan);
                emitter.emit(PbcOpcode.AWAIT, await.location());
            }
            case BinaryExpression binary -> emitBinary(binary, plan);
            case ComparisonExpression comparison -> {
                emitExpression(comparison.left(), plan);
                emitExpression(comparison.right(), plan);
                emitter.emit(switch (comparison.operator()) {
                    case EQUAL_EQUAL -> PbcOpcode.COMPARE_EQ;
                    case NOT_EQUAL -> PbcOpcode.COMPARE_NE;
                    case LESS -> PbcOpcode.COMPARE_LT;
                    case LESS_EQUAL -> PbcOpcode.COMPARE_LE;
                    case GREATER -> PbcOpcode.COMPARE_GT;
                    case GREATER_EQUAL -> PbcOpcode.COMPARE_GE;
                }, comparison.location());
            }
            case ConditionalExpression conditional -> {
                Label elseLabel = emitter.label();
                Label endLabel = emitter.label();
                emitExpression(conditional.condition(), plan);
                emitter.jumpSynthetic(PbcOpcode.JUMP_IF_FALSE, elseLabel, conditional.location());
                emitExpression(conditional.ifTrue(), plan);
                emitter.jumpSynthetic(PbcOpcode.JUMP, endLabel, conditional.location());
                emitter.mark(elseLabel);
                emitExpression(conditional.ifFalse(), plan);
                emitter.mark(endLabel);
            }
            case FunctionCall call -> emitCall(call, plan);
            case AttributeAccess access -> {
                emitExpression(access.object(), plan);
                emitter.emit((!classPlans.isEmpty() || hasImports) && !isDeviceAttribute(access)
                        ? PbcOpcode.LOAD_OBJECT_ATTR : PbcOpcode.LOAD_ATTR,
                        tables.nameIndex(access.attribute().name()), access.location());
            }
            case ListLiteral list -> {
                int count = list.elements().size();
                if (count > limits.maxCollectionItems() || count > 0xFFFF) {
                    throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, list.location(),
                            "List literal exceeds the collection item limit.");
                }
                for (Expression element : list.elements()) {
                    emitExpression(element, plan);
                }
                emitter.emit(PbcOpcode.BUILD_LIST, count, list.location());
            }
            case DictLiteral dict -> {
                int count = dict.entries().size();
                if (count > limits.maxCollectionItems() || count > 0xFFFF) {
                    throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, dict.location(),
                            "Dictionary literal exceeds the collection item limit.");
                }
                for (DictEntry entry : dict.entries()) {
                    emitExpression(entry.key(), plan);
                    emitExpression(entry.value(), plan);
                }
                emitter.emit(PbcOpcode.BUILD_DICT, count, dict.location());
            }
            case ListComprehension comprehension -> emitExpression(comprehension.loweredCall(), plan);
            case DictComprehension comprehension -> emitExpression(comprehension.loweredCall(), plan);
            case Subscript subscript -> {
                emitExpression(subscript.object(), plan);
                emitExpression(subscript.index(), plan);
                emitter.emit(PbcOpcode.GET_ITEM, subscript.location());
            }
            case Slice slice -> {
                emitExpression(slice.object(), plan);
                if (slice.start().isPresent()) {
                    emitExpression(slice.start().orElseThrow(), plan);
                } else {
                    emitter.emitSynthetic(PbcOpcode.LOAD_NONE, slice.location());
                }
                if (slice.stop().isPresent()) {
                    emitExpression(slice.stop().orElseThrow(), plan);
                } else {
                    emitter.emitSynthetic(PbcOpcode.LOAD_NONE, slice.location());
                }
                if (slice.step().isPresent()) {
                    emitExpression(slice.step().orElseThrow(), plan);
                } else {
                    emitter.emitSynthetic(PbcOpcode.LOAD_NONE, slice.location());
                }
                emitter.emit(PbcOpcode.GET_SLICE, slice.location());
            }
            case LambdaExpression lambda -> {
                FunctionPlan lambdaPlan = plansByDefinition.get(lambda.definition());
                if (lambdaPlan == null || lambdaPlan.functionId > 0xFFFF) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, lambda.location(),
                            "Lambda has no valid PBC function identifier.");
                }
                emitDefaults(lambda.definition(), plan);
                emitter.emitMakeFunction(lambdaPlan.functionId, defaultCount(lambda.definition()), lambda.location());
            }
            case SuperExpression superExpression -> emitter.emit(PbcOpcode.LOAD_SUPER, superExpression.location());
            default -> throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, expression.location(),
                    "Unsupported expression for compilation: " + expression.getClass().getSimpleName() + ".");
        }
    }

    private void emitCall(FunctionCall call, FunctionPlan plan) throws CompilationException {
        int total = call.arguments().size() + call.keywords().size()
                + (call.positionalExpansion().isPresent() ? 1 : 0)
                + (call.keywordExpansion().isPresent() ? 1 : 0);
        if (total > limits.maxCallArguments() || total > 0xFFFF) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, call.location(),
                    "Call argument limit exceeded.");
        }
        InstructionEmitter emitter = plan.emitter;
        emitExpression(call.callee(), plan);
        for (Expression argument : call.arguments()) {
            emitExpression(argument, plan);
        }
        if (call.positionalExpansion().isPresent()) {
            emitExpression(call.positionalExpansion().orElseThrow(), plan);
        }
        for (KeywordArgument keyword : call.keywords()) {
            emitExpression(keyword.value(), plan);
        }
        if (call.keywordExpansion().isPresent()) {
            emitExpression(call.keywordExpansion().orElseThrow(), plan);
        }
        if (call.keywords().isEmpty() && call.positionalExpansion().isEmpty()
                && call.keywordExpansion().isEmpty()) {
            emitter.emit(PbcOpcode.CALL, call.arguments().size(), call.location());
            return;
        }
        List<Long> names = new ArrayList<>();
        for (KeywordArgument keyword : call.keywords()) {
            names.add((long) tables.nameIndex(keyword.name().name()));
        }
        int flags = (call.positionalExpansion().isPresent() ? PbcModule.CALL_EXPAND_POSITIONAL : 0)
                | (call.keywordExpansion().isPresent() ? PbcModule.CALL_EXPAND_KEYWORD : 0);
        int descriptor = callDescriptors.size();
        callDescriptors.add(new PbcModule.CallDescriptor(flags, call.arguments().size(), call.keywords().size(), 0,
                names));
        emitter.emitCallV2(descriptor, total, call.location());
    }

    private boolean isDeviceAttribute(AttributeAccess access) {
        Expression current = access.object();
        while (current instanceof AttributeAccess nested) {
            current = nested.object();
        }
        return current instanceof Name name && name.name().equals("powerup");
    }

    private void emitBinary(BinaryExpression binary, FunctionPlan plan) throws CompilationException {
        InstructionEmitter emitter = plan.emitter;
        if (binary.operator() == BinaryOperator.AND || binary.operator() == BinaryOperator.OR) {
            Label end = emitter.label();
            emitExpression(binary.left(), plan);
            emitter.emitSynthetic(PbcOpcode.DUP, binary.location());
            emitter.jumpSynthetic(binary.operator() == BinaryOperator.AND ? PbcOpcode.JUMP_IF_FALSE : PbcOpcode.JUMP_IF_TRUE,
                    end, binary.location());
            emitter.emitSynthetic(PbcOpcode.POP, binary.location());
            emitExpression(binary.right(), plan);
            emitter.mark(end);
            return;
        }
        emitExpression(binary.left(), plan);
        emitExpression(binary.right(), plan);
        emitter.emit(switch (binary.operator()) {
            case PLUS -> PbcOpcode.ADD;
            case MINUS -> PbcOpcode.SUB;
            case STAR -> PbcOpcode.MUL;
            case SLASH -> PbcOpcode.DIV;
            case SLASH_SLASH -> PbcOpcode.FLOOR_DIV;
            case PERCENT -> PbcOpcode.MOD;
            case STAR_STAR -> PbcOpcode.POW;
            case AND, OR -> throw new IllegalStateException("Boolean operators are handled separately");
        }, binary.location());
    }

    private void emitLoad(Name name, FunctionPlan plan) throws CompilationException {
        BindingReference reference = reference(name);
        if (reference.role() != BindingRole.READ) {
            throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                    "Name is not used as a read reference.");
        }
        if (reference.category() == AccessCategory.CLASS_MEMBER) {
            plan.emitter.emit(PbcOpcode.LOAD_CLASS, name.location());
            plan.emitter.emit(PbcOpcode.LOAD_OBJECT_ATTR, tables.nameIndex(name.name()), name.location());
            return;
        }
        long slot = switch (reference.category()) {
            case LOCAL -> required(plan.localBySymbol.get(reference.symbolId()), name,
                    "Local slot is missing");
            case CELL -> required(plan.cellBySymbol.get(reference.symbolId()), name,
                    "Cell slot is missing");
            case FREE -> required(plan.freeBySymbol.get(reference.symbolId()), name,
                    "Free-variable slot is missing");
            case GLOBAL -> required(modulePlan.globalBySymbol.get(reference.symbolId()), name,
                    "Global slot is missing");
            case BUILTIN -> required(modulePlan.builtinBySymbol.get(reference.symbolId()), name,
                    "Built-in slot is missing");
            case CLASS_MEMBER -> 0;
        };
        PbcOpcode opcode = switch (reference.category()) {
            case LOCAL -> PbcOpcode.LOAD_LOCAL;
            case CELL -> PbcOpcode.LOAD_CELL;
            case FREE -> PbcOpcode.LOAD_FREE;
            case GLOBAL -> PbcOpcode.LOAD_GLOBAL;
            case BUILTIN -> PbcOpcode.LOAD_BUILTIN;
            case CLASS_MEMBER -> PbcOpcode.LOAD_CLASS;
        };
        plan.emitter.emit(opcode, slot, name.location());
    }

    private void emitStore(Name name, FunctionPlan plan) throws CompilationException {
        BindingReference reference = reference(name);
        if (reference.role() == BindingRole.READ) {
            throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                    "Name is not used as a write or declaration reference.");
        }
        long slot;
        PbcOpcode opcode;
        switch (reference.category()) {
            case LOCAL -> {
                slot = required(plan.localBySymbol.get(reference.symbolId()), name, "Local slot is missing");
                opcode = PbcOpcode.STORE_LOCAL;
            }
            case CELL -> {
                slot = required(plan.cellBySymbol.get(reference.symbolId()), name, "Cell slot is missing");
                opcode = PbcOpcode.STORE_CELL;
            }
            case GLOBAL -> {
                Symbol symbol = resolution.symbol(reference.symbolId());
                if (!symbol.declared()) {
                    throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                            "STORE_GLOBAL requires a declared module binding.");
                }
                slot = required(modulePlan.globalBySymbol.get(reference.symbolId()), name,
                        "Global slot is missing");
                opcode = PbcOpcode.STORE_GLOBAL;
            }
            default -> throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, name.location(),
                    "Binding category does not support assignment in language version 1.");
        }
        plan.emitter.emit(opcode, slot, name.location());
    }

    private BindingReference reference(Name name) throws CompilationException {
        BindingReference reference = referencesByNode.get(name);
        if (reference == null) {
            throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                    "Name has no resolved binding reference.");
        }
        return reference;
    }

    private long required(Integer value, Name name, String message) throws CompilationException {
        if (value == null) {
            throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(), message + ".");
        }
        return value;
    }

    private PbcModule buildModule() throws CompilationException {
        List<EncodedFunction> encoded = new ArrayList<>();
        long totalCodeSize = 0;
        long totalInstructions = 0;
        long totalExceptions = 0;
        int exceptionBase = 0;
        for (FunctionPlan plan : allPlans) {
            EncodedFunction function = encode(plan, exceptionBase);
            encoded.add(function);
            exceptionBase += function.exceptions().size();
            totalExceptions += function.exceptions().size();
            totalCodeSize += function.code().length;
            totalInstructions += function.instructionCount();
            if (totalCodeSize > limits.maxSectionSize() || totalInstructions > limits.maxInstructions()
                    || totalExceptions > limits.maxExceptionRecords()) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                        "Instruction stream or exception table exceeds the configured limits.");
            }
        }
        List<PbcModule.Function> functions = new ArrayList<>();
        List<PbcModule.ExceptionRecord> exceptionRecords = new ArrayList<>();
        List<dev.powerup.runtime.pbc.SourceMapEntry> sourceMapEntries = new ArrayList<>();
        long codeOffset = 0;
        long featureFlags = 0;
        for (int index = 0; index < allPlans.size(); index++) {
            FunctionPlan plan = allPlans.get(index);
            EncodedFunction function = encoded.get(index);
            functions.add(functionRecord(plan, function, codeOffset));
            if (options.sourceMaps()) {
                int sourceRelativeOffset = 0;
                for (InstructionEmitter.Instruction instr : plan.relocated.instructions()) {
                    int instructionLength = 1 + instr.opcode().operandBytes();
                    long start = codeOffset + sourceRelativeOffset;
                    dev.powerup.language.SourceSpan span = instr.synthetic()
                            ? dev.powerup.language.SourceSpan.synthetic(options.sourceId(),
                                    plan.functionId, instr.location())
                            : dev.powerup.language.SourceSpan.fromLocation(options.sourceId(),
                                    plan.functionId, instr.location());
                    sourceMapEntries.add(new dev.powerup.runtime.pbc.SourceMapEntry(plan.functionId,
                            start, start + instructionLength, span));
                    sourceRelativeOffset += instructionLength;
                }
            }
            if (!localStoreTypes.isEmpty()) {
                List<InstructionEmitter.Instruction> instrs = plan.relocated.instructions();
                int relativeOffset = 0;
                for (InstructionEmitter.Instruction instr : instrs) {
                    dev.powerup.language.types.TypeDescriptor type = localStoreTypes.get(instr);
                    if (type != null) {
                        localTypeRecords.put(
                                new dev.powerup.runtime.pbc.LocalTypeMetadata.Key(
                                        plan.functionId, (int) (codeOffset + relativeOffset)),
                                type);
                    }
                    relativeOffset += 1 + instr.opcode().operandBytes();
                }
            }
            for (EncodedException exception : function.exceptions()) {
                exceptionRecords.add(new PbcModule.ExceptionRecord(index, exception.kind(),
                        exception.protectedStart() + codeOffset, exception.protectedLength(),
                        exception.handlerOffset() + codeOffset,
                        exception.cleanupOffset() == NO_OFFSET ? NO_OFFSET : exception.cleanupOffset() + codeOffset,
                        exception.exceptionNameIndex, 0));
            }
            featureFlags |= function.resourceFlags();
            codeOffset += function.code().length;
        }

        byte[] sourceMapBytes = null;
        if (options.sourceMaps()) {
            try {
                sourceMapBytes = dev.powerup.runtime.pbc.SourceMapCodec.encode(
                        new dev.powerup.runtime.pbc.SourceMap(options.sourceId(), sourceMapEntries));
            } catch (RuntimeException exception) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                        "Source-map encoding failed: " + exception.getMessage());
            }
        }

        boolean extended = hasExtendedFunctions();
        boolean v2 = hasGeneratorFunctions() || extended || keywordCalls || !classPlans.isEmpty() || hasImports;
        boolean oop = !classPlans.isEmpty() || hasImports;
        List<PbcModule.FunctionSignature> signatures = new ArrayList<>();
        if (v2) {
            for (FunctionPlan plan : allPlans) {
                signatures.add(signatureForPlan(plan));
            }
        }
        List<PbcModule.ClassRecord> classes = new ArrayList<>();
        List<PbcModule.MemberRecord> members = new ArrayList<>();
        if (oop) {
            for (ClassPlan classPlan : classPlans) {
                BaseClassRef baseRef = baseClassRef(classPlan);
                long encodedBaseId = baseRef.crossModule()
                        ? baseRef.moduleRequirementIndex()
                        : baseRef.localClassId();
                long encodedReserved = baseRef.crossModule()
                        ? baseRef.classNameIndex() + 1
                        : 0;
                classes.add(new PbcModule.ClassRecord(tables.nameIndex(classPlan.definition.name().name()),
                        encodedBaseId, classPlan.function.functionId, classPlan.firstMemberIndex,
                        classPlan.memberCount, classPlan.fieldCount, classPlan.classAttributeCount,
                        encodedReserved));
                int fieldSlot = 0;
                int attributeSlot = 0;
                for (ClassItem item : classPlan.definition.items()) {
                    switch (item) {
                        case FieldDeclaration field -> members.add(new PbcModule.MemberRecord(
                                tables.nameIndex(field.name().name()), visibility(field.visibility()),
                                PbcModule.MEMBER_FIELD, PbcModule.NO_FUNCTION, fieldSlot++, 0));
                        case ClassAttribute attribute -> members.add(new PbcModule.MemberRecord(
                                tables.nameIndex(attribute.name().name()), visibility(attribute.visibility()),
                                PbcModule.MEMBER_CLASS_ATTRIBUTE, PbcModule.NO_FUNCTION, attributeSlot++, 0));
                        case MethodDefinition method -> {
                            FunctionPlan methodPlan = plansByDefinition.get(method.function());
                            if (methodPlan == null) {
                                throw error(CompilationDiagnosticCodes.INVALID_BINDING, method.location(),
                                        "Method has no function plan.");
                            }
                            int kind = switch (method.kind()) {
                                case INSTANCE -> PbcModule.MEMBER_INSTANCE_METHOD;
                                case STATIC -> PbcModule.MEMBER_STATIC_METHOD;
                                case PROPERTY_GETTER -> PbcModule.MEMBER_PROPERTY_GETTER;
                                case PROPERTY_SETTER -> PbcModule.MEMBER_PROPERTY_SETTER;
                            };
                            members.add(new PbcModule.MemberRecord(tables.nameIndex(method.function().name().name()),
                                    visibility(method.visibility()), kind, methodPlan.functionId,
                                    PbcModule.NO_SLOT, 0));
                        }
                        case ClassPass ignored -> {
                        }
                    }
                }
            }
        }
        List<PbcModule.ModuleRequirement> requirements = new ArrayList<>();
        for (String moduleName : moduleRequirements) {
            requirements.add(new PbcModule.ModuleRequirement(tables.nameIndex(moduleName), 1, 0, 0,
                    PbcModule.REQUIREMENT_USER_MODULE, 0, List.of()));
        }
        long requirementsSize = 16L * requirements.size();
        long constantSize = tables.constantPayloadSize();
        long nameSize = tables.namePayloadSize();
        long functionSize = functionPayloadSize(functions);
        long exceptionSize = totalExceptions * 28;
        long signatureSize = v2 ? signaturePayloadSize(signatures) : 0;
        long callDescriptorSize = v2 ? callDescriptorPayloadSize(callDescriptors) : 0;
        byte[] typeMetadataBytes = null;
        if (!typeRecords.isEmpty()) {
            try {
                typeMetadataBytes = dev.powerup.runtime.pbc.TypeMetadata.encode(typeRecords, tables.names());
            } catch (IllegalArgumentException error) {
                throw error(CompilationDiagnosticCodes.INVALID_NAME, program.location(),
                        "Type metadata encoding failed: " + error.getMessage());
            }
        }
        byte[] globalTypeMetadataBytes = null;
        if (!globalTypeRecords.isEmpty()) {
            try {
                globalTypeMetadataBytes = dev.powerup.runtime.pbc.GlobalTypeMetadata.encode(
                        globalTypeRecords, tables.names());
            } catch (IllegalArgumentException error) {
                throw error(CompilationDiagnosticCodes.INVALID_NAME, program.location(),
                        "Global type metadata encoding failed: " + error.getMessage());
            }
        }
        byte[] fieldTypeMetadataBytes = null;
        if (!fieldTypeRecords.isEmpty()) {
            try {
                fieldTypeMetadataBytes = dev.powerup.runtime.pbc.FieldTypeMetadata.encode(
                        fieldTypeRecords, tables.names());
            } catch (IllegalArgumentException error) {
                throw error(CompilationDiagnosticCodes.INVALID_NAME, program.location(),
                        "Field type metadata encoding failed: " + error.getMessage());
            }
        }
        byte[] localTypeMetadataBytes = null;
        if (!localTypeRecords.isEmpty()) {
            try {
                localTypeMetadataBytes = dev.powerup.runtime.pbc.LocalTypeMetadata.encode(
                        localTypeRecords, tables.names());
            } catch (IllegalArgumentException error) {
                throw error(CompilationDiagnosticCodes.INVALID_NAME, program.location(),
                        "Local type metadata encoding failed: " + error.getMessage());
            }
        }
        byte[] unpackPatternBytes = null;
        if (!unpackPatterns.isEmpty()) {
            try {
                unpackPatternBytes = UnpackPattern.encode(unpackPatterns);
            } catch (IllegalArgumentException error) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                        "Unpack pattern encoding failed: " + error.getMessage());
            }
        }
        long typeMetadataSize = typeMetadataBytes == null ? 0 : typeMetadataBytes.length;
        long globalTypeMetadataSize = globalTypeMetadataBytes == null ? 0 : globalTypeMetadataBytes.length;
        long fieldTypeMetadataSize = fieldTypeMetadataBytes == null ? 0 : fieldTypeMetadataBytes.length;
        long localTypeMetadataSize = localTypeMetadataBytes == null ? 0 : localTypeMetadataBytes.length;
        long unpackPatternSize = unpackPatternBytes == null ? 0 : unpackPatternBytes.length;
        long sourceMapSize = sourceMapBytes == null ? 0 : sourceMapBytes.length;
        long oopSize = oop ? 12L + 32L * classes.size() + 24L * members.size() : 0;
        int sectionCount = 6 + (v2 ? 2 : 0) + (oop ? 1 : 0) + (typeMetadataBytes != null ? 1 : 0)
                + (globalTypeMetadataBytes != null ? 1 : 0) + (fieldTypeMetadataBytes != null ? 1 : 0)
                + (localTypeMetadataBytes != null ? 1 : 0) + (unpackPatternBytes != null ? 1 : 0)
                + (sourceMapBytes != null ? 1 : 0);
        long headerSize = 32L + 20L * sectionCount;
        long fileSize = headerSize + constantSize + nameSize + functionSize + requirementsSize + exceptionSize
                + totalCodeSize + signatureSize + callDescriptorSize + oopSize + typeMetadataSize
                + globalTypeMetadataSize + fieldTypeMetadataSize + localTypeMetadataSize + unpackPatternSize
                + sourceMapSize + 8;
        if (constantSize > limits.maxSectionSize() || nameSize > limits.maxSectionSize()
                || functionSize > limits.maxSectionSize() || requirementsSize > limits.maxSectionSize()
                || exceptionSize > limits.maxSectionSize()
                || signatureSize > limits.maxSectionSize() || callDescriptorSize > limits.maxSectionSize()
                || oopSize > limits.maxSectionSize() || unpackPatternSize > limits.maxSectionSize()
                || sourceMapSize > limits.maxSectionSize()
                || fileSize > limits.maxFileSize() || classes.size() > limits.maxFunctions()
                || members.size() > limits.maxInstructions()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, program.location(),
                    "PBC module exceeds a section or file-size limit.");
        }
        List<Long> lengths = new ArrayList<>();
        List<Long> counts = new ArrayList<>();
        List<Integer> ids = new ArrayList<>();
        lengths.add(constantSize); counts.add((long) tables.constants().size()); ids.add(1);
        lengths.add(nameSize); counts.add((long) tables.names().size()); ids.add(2);
        lengths.add(functionSize); counts.add((long) functions.size()); ids.add(3);
        lengths.add(requirementsSize); counts.add((long) requirements.size()); ids.add(4);
        lengths.add(exceptionSize); counts.add((long) exceptionRecords.size()); ids.add(5);
        lengths.add(totalCodeSize); counts.add(totalInstructions); ids.add(6);
        if (v2) {
            lengths.add(signatureSize); counts.add((long) signatures.size()); ids.add(PbcModule.SECTION_SIGNATURES);
            lengths.add(callDescriptorSize); counts.add((long) callDescriptors.size()); ids.add(PbcModule.SECTION_CALL_DESCRIPTORS);
        }
        if (oop) {
            lengths.add(oopSize); counts.add((long) classes.size()); ids.add(PbcModule.SECTION_OOP);
        }
        if (typeMetadataBytes != null) {
            lengths.add(typeMetadataSize); counts.add(0L); ids.add(PbcModule.SECTION_TYPES);
        }
        if (globalTypeMetadataBytes != null) {
            lengths.add(globalTypeMetadataSize); counts.add(0L); ids.add(PbcModule.SECTION_GLOBAL_TYPES);
        }
        if (fieldTypeMetadataBytes != null) {
            lengths.add(fieldTypeMetadataSize); counts.add(0L); ids.add(PbcModule.SECTION_FIELD_TYPES);
        }
        if (localTypeMetadataBytes != null) {
            lengths.add(localTypeMetadataSize); counts.add(0L); ids.add(PbcModule.SECTION_LOCAL_TYPES);
        }
        if (unpackPatternBytes != null) {
            lengths.add(unpackPatternSize); counts.add(0L); ids.add(PbcModule.SECTION_UNPACK_PATTERNS);
        }
        if (sourceMapBytes != null) {
            lengths.add(sourceMapSize); counts.add(0L); ids.add(PbcModule.SECTION_SOURCE_MAP);
        }
        List<PbcModule.Section> sections = new ArrayList<>();
        long offset = headerSize;
        for (int index = 0; index < sectionCount; index++) {
            boolean isOptionalSection = (typeMetadataBytes != null && ids.get(index) == PbcModule.SECTION_TYPES)
                    || (globalTypeMetadataBytes != null && ids.get(index) == PbcModule.SECTION_GLOBAL_TYPES)
                    || (fieldTypeMetadataBytes != null && ids.get(index) == PbcModule.SECTION_FIELD_TYPES)
                    || (localTypeMetadataBytes != null && ids.get(index) == PbcModule.SECTION_LOCAL_TYPES)
                    || (unpackPatternBytes != null && ids.get(index) == PbcModule.SECTION_UNPACK_PATTERNS)
                    || (sourceMapBytes != null && ids.get(index) == PbcModule.SECTION_SOURCE_MAP);
            int flags = isOptionalSection ? 2 : 1;
            long elementCount = isOptionalSection ? 0 : counts.get(index);
            sections.add(new PbcModule.Section(ids.get(index), flags, offset, lengths.get(index), elementCount, 0));
            offset += lengths.get(index);
        }
        int formatVersion = v2 ? PbcModule.FORMAT_V2 : PbcModule.FORMAT_V1;
        int languageVersion = oop ? PbcModule.LANGUAGE_OOP : formatVersion;
        PbcModule.Header header = new PbcModule.Header(formatVersion, languageVersion, 0x0100, 0, featureFlags,
                headerSize, sectionCount, 20, 0, 0);
        byte[] stream = new byte[Math.toIntExact(totalCodeSize)];
        int streamOffset = 0;
        for (EncodedFunction function : encoded) {
            System.arraycopy(function.code(), 0, stream, streamOffset, function.code().length);
            streamOffset += function.code().length;
        }
        Map<Integer, byte[]> optionalPayloads = new HashMap<>();
        if (typeMetadataBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_TYPES, typeMetadataBytes);
        }
        if (globalTypeMetadataBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_GLOBAL_TYPES, globalTypeMetadataBytes);
        }
        if (fieldTypeMetadataBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_FIELD_TYPES, fieldTypeMetadataBytes);
        }
        if (localTypeMetadataBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_LOCAL_TYPES, localTypeMetadataBytes);
        }
        if (unpackPatternBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_UNPACK_PATTERNS, unpackPatternBytes);
        }
        if (sourceMapBytes != null) {
            optionalPayloads.put(PbcModule.SECTION_SOURCE_MAP, sourceMapBytes);
        }
        if (v2) {
            return new PbcModule(header, fileSize, sections, tables.constants(), tables.names(), functions,
                    requirements, exceptionRecords, stream, totalInstructions, optionalPayloads, signatures,
                    callDescriptors, classes, members);
        }
        return new PbcModule(header, fileSize, sections, tables.constants(), tables.names(), functions,
                requirements, exceptionRecords, stream, totalInstructions, optionalPayloads, List.of(), List.of(),
                List.of(), List.of());
    }

    private record BaseClassRef(boolean crossModule, long localClassId, int moduleRequirementIndex,
                                int classNameIndex) {
        static BaseClassRef none() {
            return new BaseClassRef(false, PbcModule.NO_CLASS, -1, -1);
        }

        static BaseClassRef local(long classId) {
            return new BaseClassRef(false, classId, -1, -1);
        }

        static BaseClassRef crossModule(int requirementIndex, int nameIndex) {
            return new BaseClassRef(true, PbcModule.NO_CLASS, requirementIndex, nameIndex);
        }
    }

    private BaseClassRef baseClassRef(ClassPlan classPlan) throws CompilationException {
        if (classPlan.definition.base().isEmpty()) {
            return BaseClassRef.none();
        }
        Expression base = classPlan.definition.base().orElseThrow();
        if (!(base instanceof Name name)) {
            throw error(CompilationDiagnosticCodes.UNSUPPORTED_AST, base.location(),
                    "Class base expressions must name a previously defined class.");
        }
        BindingReference reference = referencesByNode.get(name);
        ClassDefinition baseDefinition = reference == null ? null : classesBySymbolId.get(reference.symbolId());
        ClassPlan basePlan = classPlan(baseDefinition);
        if (basePlan != null) {
            if (basePlan.classId >= classPlan.classId) {
                throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                        "Class base must be an earlier class definition.");
            }
            return BaseClassRef.local(basePlan.classId);
        }
        String sourceModule = importedNameToModule.get(name.name());
        if (sourceModule != null) {
            Integer reqIndex = moduleRequirementIndexes.get(sourceModule);
            if (reqIndex == null) {
                throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                        "Imported base class module is not registered.");
            }
            return BaseClassRef.crossModule(reqIndex, tables.nameIndex(name.name()));
        }
        throw error(CompilationDiagnosticCodes.INVALID_BINDING, name.location(),
                "Class base must be a locally defined or imported class.");
    }

    private int visibility(Visibility visibility) {
        return switch (visibility) {
            case PUBLIC -> 0;
            case PROTECTED -> 1;
            case PRIVATE -> 2;
        };
    }

    private boolean hasExtendedFunctions() {
        for (FunctionPlan plan : allPlans) {
            if (plan.functionId > 0 && (defaultCount(plan.definition) > 0
                    || hasExtendedParameters(plan.definition))) {
                return true;
            }
        }
        return false;
    }

    private boolean hasExtendedParameters(FunctionDefinition function) {
        for (ParameterKind kind : function.parameterKinds()) {
            if (kind != ParameterKind.POSITIONAL_OR_KEYWORD) {
                return true;
            }
        }
        return false;
    }

    private int positionalParameterCount(FunctionDefinition function) {
        int count = 0;
        for (ParameterKind kind : function.parameterKinds()) {
            if (kind == ParameterKind.KEYWORD_ONLY || kind == ParameterKind.VARIADIC_KEYWORD) {
                break;
            }
            count++;
        }
        return count;
    }

    private int parameterFlag(ParameterKind kind) {
        return switch (kind) {
            case POSITIONAL_OR_KEYWORD -> 0;
            case POSITIONAL_ONLY -> PbcModule.PARAM_POSITIONAL_ONLY;
            case KEYWORD_ONLY -> PbcModule.PARAM_KEYWORD_ONLY;
            case VARIADIC_POSITIONAL -> PbcModule.PARAM_VARIADIC_POSITIONAL;
            case VARIADIC_KEYWORD -> PbcModule.PARAM_VARIADIC_KEYWORD;
        };
    }

    private PbcModule.FunctionSignature signatureForPlan(FunctionPlan plan) {
        int positional = plan.functionId == 0 ? 0 : positionalParameterCount(plan.definition);
        if (plan.functionId == 0 || defaultCount(plan.definition) == 0
                && !hasExtendedParameters(plan.definition) && !keywordCalls) {
            return PbcModule.FunctionSignature.legacy(positional);
        }
        List<Integer> flags = new ArrayList<>();
        for (int index = 0; index < plan.definition.parameters().size(); index++) {
            int flag = parameterFlag(plan.definition.parameterKinds().get(index));
            if (plan.definition.defaults().get(index).isPresent()) {
                flag |= PbcModule.PARAM_HAS_DEFAULT;
            }
            flags.add(flag);
        }
        int parameters = plan.definition.parameters().size();
        return new PbcModule.FunctionSignature(PbcModule.SIGNATURE_EXTENDED, parameters, positional, 0, flags);
    }

    private long callDescriptorPayloadSize(List<PbcModule.CallDescriptor> descriptors) {
        long size = 0;
        for (PbcModule.CallDescriptor descriptor : descriptors) {
            size += 8L + 4L * descriptor.keywordCount();
        }
        return size;
    }

    private long signaturePayloadSize(List<PbcModule.FunctionSignature> signatures) {
        long size = 0;
        for (PbcModule.FunctionSignature signature : signatures) {
            size += 8L + (signature.extended() ? 2L * signature.declaredParameterCount() : 0);
        }
        return size;
    }

    private boolean hasGeneratorFunctions() {
        for (FunctionPlan plan : allPlans) {
            if (plan.functionId > 0 && (plan.definition.generator() || plan.definition.async())) {
                return true;
            }
        }
        return false;
    }

    private EncodedFunction encode(FunctionPlan plan, int exceptionBase) throws CompilationException {
        List<InstructionEmitter.Instruction> instructions = plan.relocated.instructions();
        if (instructions.isEmpty() || instructions.size() > limits.maxInstructions()) {
            throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition == null
                    ? program.location() : plan.definition.location(), "Function instruction limit exceeded.");
        }
        int[] offsets = new int[instructions.size() + 1];
        long estimatedSize = 0;
        for (int index = 0; index < instructions.size(); index++) {
            offsets[index] = (int) estimatedSize;
            estimatedSize += 1 + instructions.get(index).opcode().operandBytes();
            if (estimatedSize > limits.maxFunctionCodeSize() || estimatedSize > UINT32_MAX) {
                throw error(CompilationDiagnosticCodes.COMPILATION_LIMIT, plan.definition == null
                        ? program.location() : plan.definition.location(), "Function code-size limit exceeded.");
            }
        }
        offsets[instructions.size()] = (int) estimatedSize;

        List<InstructionEmitter.RelocatedException> regions = new ArrayList<>(plan.relocated.exceptions());
        regions.sort((left, right) -> {
            int comparison = Integer.compare(left.protectedStart(), right.protectedStart());
            if (comparison != 0) {
                return comparison;
            }
            comparison = Integer.compare(left.opcode() == PbcOpcode.SETUP_EXCEPT ? 0 : 1,
                    right.opcode() == PbcOpcode.SETUP_EXCEPT ? 0 : 1);
            return comparison != 0 ? comparison : Integer.compare(left.handler(), right.handler());
        });
        Map<InstructionEmitter.Instruction, Integer> setupIndexes = new IdentityHashMap<>();
        for (int index = 0; index < regions.size(); index++) {
            InstructionEmitter.RelocatedException region = regions.get(index);
            if (region.protectedStart() < 0 || region.protectedStart() >= instructions.size()
                    || region.protectedEnd() <= region.protectedStart() || region.protectedEnd() > instructions.size()
                    || region.handler() < 0 || region.handler() >= instructions.size()
                    || instructions.get(region.protectedStart()) != region.setup()) {
                throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, region.setup().location(),
                        "Exception region has invalid instruction boundaries.");
            }
            if (region.opcode() == PbcOpcode.SETUP_EXCEPT && region.cleanup() >= 0
                    || region.opcode() == PbcOpcode.SETUP_FINALLY && (region.cleanup() < 0
                    || region.cleanup() >= instructions.size())) {
                throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, region.setup().location(),
                        "Exception region has an invalid cleanup boundary.");
            }
            setupIndexes.put(region.setup(), exceptionBase + index);
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream((int) estimatedSize);
        boolean[] setupSeen = new boolean[regions.size()];
        for (int index = 0; index < instructions.size(); index++) {
            InstructionEmitter.Instruction instruction = instructions.get(index);
            output.write(instruction.opcode().id());
            int operandBytes = instruction.opcode().operandBytes();
            if (instruction.isJump()) {
                int target = instruction.targetIndex();
                if (target < 0 || target >= instructions.size()) {
                    throw error(CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED, instruction.location(),
                            "Jump target is outside the relocated function.");
                }
                long next = offsets[index] + 1L + operandBytes;
                long displacement = offsets[target] - next;
                if (displacement < Integer.MIN_VALUE || displacement > Integer.MAX_VALUE) {
                    throw error(CompilationDiagnosticCodes.JUMP_RELOCATION_FAILED, instruction.location(),
                            "Jump displacement exceeds signed 32-bit range.");
                }
                writeOperand(output, displacement, operandBytes);
            } else if (instruction.opcode() == PbcOpcode.SETUP_EXCEPT
                    || instruction.opcode() == PbcOpcode.SETUP_FINALLY) {
                Integer recordIndex = setupIndexes.get(instruction);
                if (recordIndex == null) {
                    throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, instruction.location(),
                            "Exception setup has no corresponding exception record.");
                }
                setupSeen[recordIndex - exceptionBase] = true;
                writeOperand(output, recordIndex, operandBytes);
            } else if (operandBytes > 0) {
                writeOperand(output, instruction.operand(), operandBytes);
            }
        }
        for (int index = 0; index < setupSeen.length; index++) {
            if (!setupSeen[index]) {
                throw error(CompilationDiagnosticCodes.INVALID_CONTROL_FLOW, regions.get(index).setup().location(),
                        "Exception setup instruction was not emitted.");
            }
        }

        List<EncodedException> encodedExceptions = new ArrayList<>();
        for (InstructionEmitter.RelocatedException region : regions) {
            long cleanup = region.cleanup() < 0 ? NO_OFFSET : offsets[region.cleanup()];
            long exceptionName = region.exceptionName() == null ? NO_NAME : tables.nameIndex(region.exceptionName());
            encodedExceptions.add(new EncodedException(region.opcode() == PbcOpcode.SETUP_EXCEPT ? 0 : 1,
                    offsets[region.protectedStart()], offsets[region.protectedEnd()] - offsets[region.protectedStart()],
                    offsets[region.handler()], cleanup, exceptionName));
        }
        return new EncodedFunction(output.toByteArray(), instructions.size(), plan.relocated.maxStack(),
                resourceFlags(plan), List.copyOf(encodedExceptions), exceptionBase);
    }

    private void writeOperand(ByteArrayOutputStream output, long value, int bytes) {
        for (int index = bytes - 1; index >= 0; index--) {
            output.write((int) (value >>> (index * 8)) & 0xFF);
        }
    }

    private long resourceFlags(FunctionPlan plan) {
        long flags = 0;
        if (!plan.cellSymbols.isEmpty() || !plan.freeBindings.isEmpty()) {
            flags |= 4;
        }
        for (InstructionEmitter.Instruction instruction : plan.relocated.instructions()) {
            PbcOpcode opcode = instruction.opcode();
            if (opcode == PbcOpcode.SETUP_EXCEPT || opcode == PbcOpcode.SETUP_FINALLY
                    || opcode == PbcOpcode.RAISE || opcode == PbcOpcode.END_FINALLY) {
                flags |= 1;
            }
            if (opcode == PbcOpcode.IMPORT_MODULE || opcode == PbcOpcode.LOAD_ATTR) {
                flags |= 2;
            }
            if (opcode == PbcOpcode.MAKE_FUNCTION || opcode == PbcOpcode.LOAD_CELL
                    || opcode == PbcOpcode.STORE_CELL || opcode == PbcOpcode.LOAD_FREE) {
                flags |= 4;
            }
            if (opcode == PbcOpcode.YIELD) {
                flags |= 8;
            }
        }
        return flags;
    }

    private PbcModule.Function functionRecord(FunctionPlan plan, EncodedFunction encoded, long codeOffset)
            throws CompilationException {
        boolean module = plan.functionId == 0;
        int positionalParameters = module ? 0 : positionalParameterCount(plan.definition);
        List<PbcModule.LocalSlot> localSlots = new ArrayList<>();
        for (int index = 0; index < plan.localSymbols.size(); index++) {
            Symbol symbol = plan.localSymbols.get(index);
            int flags = (index < positionalParameters ? 1 : 0)
                    | (plan.cellBySymbol.containsKey(symbol.id()) ? 2 : 0);
            localSlots.add(new PbcModule.LocalSlot(tables.nameIndex(symbol.name()), flags));
        }
        List<PbcModule.CellSlot> cellSlots = new ArrayList<>();
        for (int index = 0; index < plan.cellSymbols.size(); index++) {
            Symbol symbol = plan.cellSymbols.get(index);
            cellSlots.add(new PbcModule.CellSlot(plan.localBySymbol.get(symbol.id()), 0));
        }
        List<PbcModule.FreeVariable> freeVariables = new ArrayList<>();
        for (FreeBinding binding : plan.freeBindings) {
            freeVariables.add(new PbcModule.FreeVariable(tables.nameIndex(binding.symbol().name()),
                    binding.depth(), binding.cellSlot()));
        }
        List<PbcModule.GlobalSlot> globalSlots = new ArrayList<>();
        List<PbcModule.BuiltinSlot> builtinSlots = new ArrayList<>();
        if (module) {
            for (Symbol symbol : plan.globalSymbols) {
                int flags = (symbol.declared() ? 1 : 0) | (exportedNames.contains(symbol.name()) ? 2 : 0);
                globalSlots.add(new PbcModule.GlobalSlot(tables.nameIndex(symbol.name()), flags));
            }
            for (Symbol symbol : plan.builtinSymbols) {
                builtinSlots.add(new PbcModule.BuiltinSlot(tables.nameIndex(symbol.name()), 0));
            }
        }
        long nameIndex = module ? NO_NAME : tables.nameIndex(plan.definition.name().name());
        return new PbcModule.Function(module ? 1 : plan.definition.async() ? 2 : 0, plan.parentFunctionId,
                positionalParameters, 0, nameIndex, codeOffset,
                encoded.code().length, localSlots.size(), cellSlots.size(), freeVariables.size(),
                globalSlots.size(), builtinSlots.size(), encoded.maxStack(),
                module ? 0 : options.recursionLimit(), encoded.resourceFlags(),
                encoded.exceptions().isEmpty() ? NO_NAME : encoded.exceptionStart(), encoded.exceptions().size(), 0,
                List.copyOf(localSlots), List.copyOf(cellSlots), List.copyOf(freeVariables),
                List.copyOf(globalSlots), List.copyOf(builtinSlots));
    }

    private long functionPayloadSize(List<PbcModule.Function> functions) {
        long size = 0;
        for (PbcModule.Function function : functions) {
            size += 60 + function.localCount() * 6 + function.cellCount() * 4 + function.freeCount() * 8;
            if (function.flags() == 1) {
                size += function.globalCount() * 6 + function.builtinCount() * 6;
            }
        }
        return size;
    }

    private SourceLocation firstLocation(Symbol symbol) {
        return symbol.declarationLocations().isEmpty() ? program.location()
                : symbol.declarationLocations().get(0);
    }

    private static int compareUtf8(String left, String right) {
        byte[] leftBytes = left.getBytes(StandardCharsets.UTF_8);
        byte[] rightBytes = right.getBytes(StandardCharsets.UTF_8);
        int common = Math.min(leftBytes.length, rightBytes.length);
        for (int index = 0; index < common; index++) {
            int comparison = Integer.compare(leftBytes[index] & 0xFF, rightBytes[index] & 0xFF);
            if (comparison != 0) {
                return comparison;
            }
        }
        return Integer.compare(leftBytes.length, rightBytes.length);
    }

    private static boolean validUnicode(String value) {
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            if (Character.isHighSurrogate(character)) {
                if (index + 1 >= value.length() || !Character.isLowSurrogate(value.charAt(index + 1))) {
                    return false;
                }
                index++;
            } else if (Character.isLowSurrogate(character)) {
                return false;
            }
        }
        return true;
    }

    private static CompilationException error(String code, SourceLocation location, String message) {
        return new CompilationException(new CompilationDiagnostic(location, code, message));
    }

    private record LoopContext(Label breakLabel, Label continueLabel, boolean forLoop) {
    }

    private record FreeBinding(Symbol symbol, int depth, int cellSlot) {
    }

    private record EncodedException(int kind, long protectedStart, long protectedLength, long handlerOffset,
                                    long cleanupOffset, long exceptionNameIndex) {
    }

    private record EncodedFunction(byte[] code, int instructionCount, long maxStack, long resourceFlags,
                                   List<EncodedException> exceptions, int exceptionStart) {
    }

    private static final class ClassPlan {
        private final int classId;
        private final ClassDefinition definition;
        private final FunctionPlan function;
        private int firstMemberIndex;
        private int memberCount;
        private int fieldCount;
        private int classAttributeCount;

        private ClassPlan(int classId, ClassDefinition definition, FunctionPlan function) {
            this.classId = classId;
            this.definition = definition;
            this.function = function;
        }
    }

    private static final class FunctionPlan {
        private final int functionId;
        private final Scope scope;
        private final FunctionDefinition definition;
        private final InstructionEmitter emitter;
        private int parentFunctionId;
        private final List<Symbol> localSymbols = new ArrayList<>();
        private final Map<Integer, Integer> localBySymbol = new HashMap<>();
        private final List<Symbol> cellSymbols = new ArrayList<>();
        private final Map<Integer, Integer> cellBySymbol = new HashMap<>();
        private final List<FreeBinding> freeBindings = new ArrayList<>();
        private final Map<Integer, Integer> freeBySymbol = new HashMap<>();
        private final List<Symbol> globalSymbols = new ArrayList<>();
        private final Map<Integer, Integer> globalBySymbol = new HashMap<>();
        private final List<Symbol> builtinSymbols = new ArrayList<>();
        private final Map<Integer, Integer> builtinBySymbol = new HashMap<>();
        private InstructionEmitter.RelocatedFunction relocated;

        private FunctionPlan(int functionId, Scope scope, FunctionDefinition definition, int parentFunctionId,
                PbcLimits limits) {
            this.functionId = functionId;
            this.scope = scope;
            this.definition = definition;
            this.parentFunctionId = parentFunctionId;
            this.emitter = new InstructionEmitter(limits);
        }
    }
}
