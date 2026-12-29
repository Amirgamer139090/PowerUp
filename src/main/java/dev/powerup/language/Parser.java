package dev.powerup.language;

import dev.powerup.language.ast.Ast.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class Parser {
    private final List<Token> tokens;
    private final List<ParserDiagnostic> diagnostics = new ArrayList<>();
    private final Set<Node> syntheticNodes = Collections.newSetFromMap(new IdentityHashMap<>());
    private int current;
    private int lambdaCounter;

    private Parser(List<Token> tokens) {
        List<Token> copy = new ArrayList<>(List.copyOf(tokens));
        if (copy.isEmpty()) {
            copy.add(new Token(TokenType.EOF, "", new SourceLocation(0, 1, 1)));
        } else if (copy.get(copy.size() - 1).type() != TokenType.EOF) {
            copy.add(new Token(TokenType.EOF, "", copy.get(copy.size() - 1).location()));
        }
        this.tokens = copy;
    }

    public static ParseResult parse(List<Token> tokens) {
        Objects.requireNonNull(tokens, "tokens");
        return new Parser(tokens).parseProgram();
    }

    private ParseResult parseProgram() {
        List<Statement> statements = parseStatements(false);
        Token eof = peek();
        if (!check(TokenType.EOF)) {
            report(eof, "UNEXPECTED_TOKEN", "Expected end of file.");
            synchronize();
        }
        SourceLocation programLocation = statements.isEmpty() ? eof.location() : statements.get(0).location();
        return new ParseResult(new Program(List.copyOf(statements), programLocation, syntheticNodes),
                List.copyOf(diagnostics));
    }

    private <T extends Node> T synthetic(T node) {
        syntheticNodes.add(node);
        return node;
    }

    private List<Statement> parseStatements(boolean insideBlock) {
        List<Statement> statements = new ArrayList<>();
        while (!check(TokenType.EOF)) {
            if (match(TokenType.NEWLINE)) {
                continue;
            }
            if (check(TokenType.DEDENT)) {
                if (insideBlock) {
                    break;
                }
                report(peek(), "UNEXPECTED_DEDENT", "Unexpected dedentation.");
                advance();
                continue;
            }
            if (check(TokenType.INDENT)) {
                report(peek(), "UNEXPECTED_INDENT", "Unexpected indentation.");
                advance();
                synchronize();
                continue;
            }
            if (check(TokenType.ELIF) || check(TokenType.ELSE)) {
                report(peek(), "UNEXPECTED_TOKEN", "Unexpected '" + peek().lexeme() + "'.");
                advance();
                synchronize();
                continue;
            }

            int before = current;
            try {
                statements.add(parseStatement());
            } catch (ParseFailure ignored) {
                synchronize();
            }
            if (current == before) {
                report(peek(), "UNEXPECTED_TOKEN", "Parser could not make progress.");
                advance();
                synchronize();
            }
        }
        return statements;
    }

    private Statement parseStatement() {
        Token token = peek();
        return switch (token.type()) {
            case IDENTIFIER -> parseIdentifierStatement();
            case STAR -> parseUnpackAssignment();
            case LPAREN, LBRACKET -> isDelimitedUnpackAssignment() ? parseUnpackAssignment() : parseExpressionStatement();
            case INTEGER, FLOAT, STRING, TRUE, FALSE, NONE, LBRACE, LAMBDA, PLUS, MINUS, NOT, AWAIT ->
                    parseExpressionStatement();
            case RETURN -> parseReturn();
            case YIELD -> parseYield();
            case BREAK -> parseBreak();
            case CONTINUE -> parseContinue();
            case PASS -> parsePass();
            case IF -> parseIf();
            case WHILE -> parseWhile();
            case FOR -> parseFor();
            case DEF -> parseFunctionDefinition();
            case ASYNC -> parseAsyncFunctionDefinition();
            case CLASS -> parseClassDefinition();
            case TRY -> parseTry();
            case RAISE -> parseRaise();
            case IMPORT -> parseImport();
            case FROM -> parseFromImport();
            case EXPORT -> parseExport();
            case AS, EXCEPT, FINALLY, WITH, GLOBAL,
                    NONLOCAL, ASSERT, DEL, IN, IS, AT ->
                    throw unsupported(token, "Unsupported syntax '" + token.lexeme() + "'.");
            default -> throw unexpected(token);
        };
    }

    private Statement parseIdentifierStatement() {
        rejectUnsupportedSoftKeyword(peek());
        if (peek(1).type() == TokenType.COMMA || peek(1).type() == TokenType.STAR) {
            return parseUnpackAssignment();
        }
        if (peek(1).type() == TokenType.ASSIGN || peek(1).type() == TokenType.COLON) {
            Name target = parseName();
            Optional<TypeExpr> annotation = Optional.empty();
            if (match(TokenType.COLON)) {
                annotation = Optional.of(parseTypeExpr());
            }
            expect(TokenType.ASSIGN, "EXPECTED_ASSIGN", "Expected '=' after type annotation.");
            Expression value = parseExpression();
            expectStatementEnd();
            return new Assignment(target, value, annotation, target.location());
        }
        if (isAssignmentOperator(peek(1).type())) {
            throw unsupported(peek(1), "Only plain identifier assignment is supported.");
        }
        return parseExpressionStatement();
    }

    private Statement parseUnpackAssignment() {
        List<UnpackTarget> targets = null;
        Name groupedName = null;
        if (isDelimitedUnpackAssignment()) {
            Token open = advance();
            TokenType close = open.type() == TokenType.LPAREN ? TokenType.RPAREN : TokenType.RBRACKET;
            PatternSequence sequence = parsePatternSequence(close);
            expect(close, "EXPECTED_CLOSING_DELIMITER", "Expected closing delimiter in unpacking pattern.");
            if (open.type() == TokenType.LPAREN && !sequence.commaSeparated() && sequence.targets().size() == 1) {
                UnpackTarget only = sequence.targets().get(0);
                if (!only.nested() && !only.starred()) {
                    groupedName = only.name();
                } else if (only.nested()) {
                    targets = only.children();
                }
            }
            if (targets == null && groupedName == null) {
                targets = sequence.targets();
            }
        } else {
            targets = parsePatternSequence(TokenType.ASSIGN).targets();
        }
        if (groupedName != null) {
            expect(TokenType.ASSIGN, "EXPECTED_ASSIGN", "Expected '=' after assignment target.");
            Expression value = parseExpression();
            expectStatementEnd();
            return new Assignment(groupedName, value, groupedName.location());
        }
        if (targets.isEmpty()) {
            throw unsupported(peek(), "Unpacking assignment requires at least one target.");
        }
        expect(TokenType.ASSIGN, "EXPECTED_ASSIGN", "Expected '=' after unpacking targets.");
        Expression value = parseExpression();
        expectStatementEnd();
        return new UnpackAssignment(targets, value, targets.get(0).location());
    }

    private boolean isDelimitedUnpackAssignment() {
        if (!check(TokenType.LPAREN) && !check(TokenType.LBRACKET)) {
            return false;
        }
        TokenType expectedClose = check(TokenType.LPAREN) ? TokenType.RPAREN : TokenType.RBRACKET;
        int depth = 0;
        for (int index = current; index < tokens.size(); index++) {
            TokenType type = tokens.get(index).type();
            if (type == TokenType.LPAREN || type == TokenType.LBRACKET) {
                depth++;
            } else if (type == TokenType.RPAREN || type == TokenType.RBRACKET) {
                depth--;
                if (depth == 0) {
                    return type == expectedClose && index + 1 < tokens.size()
                            && tokens.get(index + 1).type() == TokenType.ASSIGN;
                }
            }
        }
        return false;
    }

    private PatternSequence parsePatternSequence(TokenType terminator) {
        List<UnpackTarget> targets = new ArrayList<>();
        boolean starSeen = false;
        boolean commaSeen = false;
        while (!check(terminator) && !(terminator == TokenType.ASSIGN && check(TokenType.ASSIGN))) {
            boolean starred = match(TokenType.STAR);
            if (starred) {
                if (starSeen) {
                    throw unsupported(peek(), "Multiple starred targets are not allowed in unpacking.");
                }
                starSeen = true;
            }
            UnpackTarget target;
            if (check(TokenType.IDENTIFIER)) {
                Token nameToken = advance();
                Name name = new Name(nameToken.lexeme(), nameToken.location());
                target = new UnpackTarget(name, starred, nameToken.location());
            } else if (check(TokenType.LPAREN) || check(TokenType.LBRACKET)) {
                if (starred) {
                    throw unsupported(peek(), "Starred nested unpacking targets are not supported.");
                }
                target = parseNestedUnpackTarget();
            } else {
                throw fail(peek(), "EXPECTED_TARGET", "Expected a target in unpacking assignment.");
            }
            targets.add(target);
            if (!match(TokenType.COMMA)) {
                break;
            }
            commaSeen = true;
            if (check(terminator) || terminator == TokenType.ASSIGN && check(TokenType.ASSIGN)) {
                break;
            }
        }
        return new PatternSequence(targets, commaSeen);
    }

    private UnpackTarget parseNestedUnpackTarget() {
        Token open = advance();
        TokenType close = open.type() == TokenType.LPAREN ? TokenType.RPAREN : TokenType.RBRACKET;
        PatternSequence sequence = parsePatternSequence(close);
        expect(close, "EXPECTED_CLOSING_DELIMITER", "Expected closing delimiter in nested unpacking pattern.");
        if (sequence.targets().isEmpty()) {
            throw fail(open, "EXPECTED_TARGET", "Nested unpacking pattern must not be empty.");
        }
        if (open.type() == TokenType.LPAREN && !sequence.commaSeparated() && sequence.targets().size() == 1) {
            return sequence.targets().get(0);
        }
        return new UnpackTarget(sequence.targets(), false, open.location());
    }

    private record PatternSequence(List<UnpackTarget> targets, boolean commaSeparated) {
    }

    private Statement parseExpressionStatement() {
        Expression expression = parseExpression();
        if (check(TokenType.ASSIGN)) {
            if (expression instanceof Subscript subscript) {
                advance();
                Expression value = parseExpression();
                expectStatementEnd();
                return new SubscriptAssignment(subscript, value, expression.location());
            }
            if (expression instanceof AttributeAccess attribute) {
                advance();
                Expression value = parseExpression();
                expectStatementEnd();
                return new AttributeAssignment(attribute, value, expression.location());
            }
            throw unsupported(peek(), "Assignment targets must be identifiers, subscripts, or attributes.");
        }
        if (isAssignmentOperator(peek().type())) {
            throw unsupported(peek(), "Assignment targets must be identifiers.");
        }
        expectStatementEnd();
        return new ExpressionStatement(expression, expression.location());
    }

    private Statement parseReturn() {
        Token returnToken = advance();
        Optional<Expression> value = Optional.empty();
        if (!check(TokenType.NEWLINE)) {
            value = Optional.of(parseExpression());
        }
        expectStatementEnd();
        return new ReturnStatement(value, returnToken.location());
    }

    private Statement parseYield() {
        Token yieldToken = advance();
        if (check(TokenType.FROM)) {
            throw unsupported(peek(), "yield from is not supported.");
        }
        if (check(TokenType.IDENTIFIER) && peek().lexeme().equals("send")
                && peek(1).type() == TokenType.LPAREN) {
            throw unsupported(peek(), "Generator send() is not supported.");
        }
        Optional<Expression> value = Optional.empty();
        if (!atStatementEnd()) {
            value = Optional.of(parseExpression());
        }
        expectYieldStatementEnd();
        return new YieldStatement(value, yieldToken.location());
    }

    private boolean atStatementEnd() {
        return check(TokenType.NEWLINE) || check(TokenType.DEDENT) || check(TokenType.EOF);
    }

    private void expectYieldStatementEnd() {
        if (match(TokenType.NEWLINE) || check(TokenType.DEDENT) || check(TokenType.EOF)) {
            return;
        }
        throw fail(peek(), "EXPECTED_NEWLINE", "Expected a newline after the yield statement.");
    }

    private Statement parseBreak() {
        Token token = advance();
        expectStatementEnd();
        return new BreakStatement(token.location());
    }

    private Statement parseContinue() {
        Token token = advance();
        expectStatementEnd();
        return new ContinueStatement(token.location());
    }

    private Statement parsePass() {
        Token token = advance();
        expectStatementEnd();
        return new PassStatement(token.location());
    }

    private Statement parseIf() {
        Token ifToken = advance();
        Expression condition = parseExpression();
        List<Statement> thenBody = parseSuite();
        List<ElifBranch> elifBranches = new ArrayList<>();
        while (check(TokenType.ELIF)) {
            Token elifToken = advance();
            Expression elifCondition = parseExpression();
            List<Statement> body = parseSuite();
            elifBranches.add(new ElifBranch(elifCondition, body, elifToken.location()));
        }
        List<Statement> elseBody = List.of();
        if (check(TokenType.ELSE)) {
            advance();
            elseBody = parseSuite();
        }
        return new IfStatement(condition, thenBody, elifBranches, elseBody, ifToken.location());
    }

    private Statement parseWhile() {
        Token whileToken = advance();
        Expression condition = parseExpression();
        List<Statement> body = parseSuite();
        return new WhileStatement(condition, body, whileToken.location());
    }

    private Statement parseFor() {
        Token forToken = advance();
        Name target = parseName();
        expect(TokenType.IN, "EXPECTED_IN", "Expected 'in' after the for-loop target.");
        Expression iterable = parseExpression();
        List<Statement> body = parseSuite();
        return new ForStatement(target, iterable, body, forToken.location());
    }

    private Statement parseTry() {
        Token tryToken = advance();
        List<Statement> body = parseSuite();
        List<ExceptClause> handlers = new ArrayList<>();
        while (check(TokenType.EXCEPT)) {
            Token exceptToken = advance();
            Optional<Name> exceptionType = Optional.empty();
            Optional<Name> binding = Optional.empty();
            if (!check(TokenType.COLON)) {
                if (!check(TokenType.IDENTIFIER)) {
                    throw fail(exceptToken, "INVALID_EXCEPT_CLAUSE", "Expected an exception type after 'except'.");
                }
                exceptionType = Optional.of(parseName());
                if (match(TokenType.AS)) {
                    if (!check(TokenType.IDENTIFIER)) {
                        throw fail(peek(), "INVALID_EXCEPT_CLAUSE", "Expected an identifier after 'as'.");
                    }
                    binding = Optional.of(parseName());
                }
            }
            handlers.add(new ExceptClause(exceptionType, binding, parseSuite(), exceptToken.location()));
        }
        List<Statement> elseBody = List.of();
        if (check(TokenType.ELSE)) {
            Token elseToken = advance();
            if (handlers.isEmpty()) {
                throw fail(elseToken, "ELSE_WITHOUT_EXCEPT", "An else suite requires an except clause.");
            }
            elseBody = parseSuite();
        }
        List<Statement> finallyBody = List.of();
        if (check(TokenType.FINALLY)) {
            advance();
            finallyBody = parseSuite();
        }
        if (handlers.isEmpty() && finallyBody.isEmpty()) {
            throw fail(tryToken, "INVALID_TRY_STATEMENT", "A try statement requires except or finally.");
        }
        return new TryStatement(body, handlers, elseBody, finallyBody, tryToken.location());
    }

    private Statement parseRaise() {
        Token raiseToken = advance();
        if (check(TokenType.NEWLINE) || check(TokenType.DEDENT) || check(TokenType.EOF)) {
            throw unsupported(raiseToken, "Bare raise is not supported without an active-exception context.");
        }
        Expression value = parseExpression();
        expectStatementEnd();
        return new RaiseStatement(value, raiseToken.location());
    }

    private Statement parseImport() {
        Token importToken = advance();
        List<ImportStatement.ModuleAlias> modules = new ArrayList<>();
        do {
            List<String> path = parseDottedName();
            Optional<String> alias = Optional.empty();
            if (match(TokenType.AS)) {
                Name aliasName = parseName();
                alias = Optional.of(aliasName.name());
            }
            modules.add(new ImportStatement.ModuleAlias(path, alias, importToken.location()));
        } while (match(TokenType.COMMA));
        expectStatementEnd();
        return new ImportStatement(modules, importToken.location());
    }

    private Statement parseFromImport() {
        Token fromToken = advance();
        List<String> modulePath = parseDottedName();
        expect(TokenType.IMPORT, "EXPECTED_IMPORT",
                "Expected 'import' after module name in from-import.");
        boolean wildcard = match(TokenType.STAR);
        List<FromImportStatement.ImportName> names = new ArrayList<>();
        if (!wildcard) {
            do {
                Name name = parseName();
                Optional<Name> alias = Optional.empty();
                if (match(TokenType.AS)) {
                    alias = Optional.of(parseName());
                }
                names.add(new FromImportStatement.ImportName(name, alias, name.location()));
            } while (match(TokenType.COMMA));
        }
        expectStatementEnd();
        return new FromImportStatement(modulePath, names, wildcard, fromToken.location());
    }

    private Statement parseExport() {
        Token exportToken = advance();
        List<Name> names = new ArrayList<>();
        do {
            names.add(parseName());
        } while (match(TokenType.COMMA));
        expectStatementEnd();
        return new ExportStatement(names, exportToken.location());
    }

    private List<String> parseDottedName() {
        List<String> parts = new ArrayList<>();
        Name first = parseName();
        parts.add(first.name());
        while (match(TokenType.DOT)) {
            parts.add(parseName().name());
        }
        return parts;
    }

    private TypeExpr parseTypeExpr() {
        return parseTypeUnion();
    }

    private TypeExpr parseTypeUnion() {
        TypeExpr left = parseTypePrimary();
        if (match(TokenType.PIPE)) {
            TypeExpr right = parseTypeUnion();
            return new TypeExpr(TypeExpr.TypeExprKind.UNION, "|", List.of(left, right), left.location());
        }
        return left;
    }

    private TypeExpr parseTypePrimary() {
        if (check(TokenType.NONE)) {
            Token noneToken = advance();
            return new TypeExpr("None", noneToken.location());
        }
        Token typeToken = expect(TokenType.IDENTIFIER, "EXPECTED_IDENTIFIER", "Expected a type name.");
        StringBuilder typeNameBuilder = new StringBuilder(typeToken.lexeme());
        while (match(TokenType.DOT)) {
            Token partToken = expect(TokenType.IDENTIFIER, "EXPECTED_IDENTIFIER",
                    "Expected identifier after '.' in type name.");
            typeNameBuilder.append('.').append(partToken.lexeme());
        }
        String typeName = typeNameBuilder.toString();
        if (match(TokenType.LBRACKET)) {
            List<TypeExpr> args = new ArrayList<>();
            do {
                args.add(parseTypeExpr());
            } while (match(TokenType.COMMA));
            expect(TokenType.RBRACKET, "EXPECTED_RBRACKET", "Expected ']' after type arguments.");
            return switch (typeName) {
                case "list" -> new TypeExpr(TypeExpr.TypeExprKind.LIST, "list", args, typeToken.location());
                case "dict" -> new TypeExpr(TypeExpr.TypeExprKind.DICT, "dict", args, typeToken.location());
                default -> throw fail(typeToken, "UNKNOWN_TYPE_CONSTRUCTOR",
                        "Unknown type constructor '" + typeName + "'.");
            };
        }
        return new TypeExpr(typeName, typeToken.location());
    }

    private ClassDefinition parseClassDefinition() {
        Token classToken = advance();
        Name name = parseName();
        Optional<Expression> base = Optional.empty();
        if (match(TokenType.LPAREN)) {
            if (check(TokenType.RPAREN)) {
                throw fail(peek(), "INVALID_BASE", "Class base expression must not be empty.");
            }
            base = Optional.of(parseExpression());
            if (match(TokenType.COMMA)) {
                throw unsupported(peek(), "Multiple inheritance is not supported.");
            }
            expect(TokenType.RPAREN, "EXPECTED_CLOSING_PARENTHESIS", "Expected ')' after the class base.");
        }
        expect(TokenType.COLON, "EXPECTED_COLON", "Expected ':' after the class header.");
        expect(TokenType.NEWLINE, "EXPECTED_NEWLINE", "Expected a newline after ':'.");
        if (!match(TokenType.INDENT)) {
            throw fail(peek(), "UNEXPECTED_INDENT", "Expected an indented class body.");
        }
        List<ClassItem> items = new ArrayList<>();
        while (!check(TokenType.DEDENT) && !check(TokenType.EOF)) {
            if (match(TokenType.NEWLINE)) {
                continue;
            }
            if (check(TokenType.INDENT)) {
                throw fail(peek(), "UNEXPECTED_INDENT", "Unexpected indentation in class body.");
            }
            items.add(parseClassItem());
        }
        if (items.isEmpty()) {
            report(peek(), "EXPECTED_STATEMENT", "Expected at least one class item.");
        }
        if (match(TokenType.DEDENT)) {
            return new ClassDefinition(name, base, items, classToken.location());
        }
        if (check(TokenType.EOF)) {
            report(peek(), "EXPECTED_DEDENT", "Expected the end of the class body.");
        } else {
            report(peek(), "EXPECTED_DEDENT", "Expected the end of the class body.");
            synchronize();
        }
        return new ClassDefinition(name, base, items, classToken.location());
    }

    private ClassItem parseClassItem() {
        Visibility visibility = Visibility.PUBLIC;
        if (check(TokenType.IDENTIFIER) && isVisibility(peek().lexeme())) {
            if (peek(1).type() == TokenType.ASSIGN) {
                throw unsupported(peek(), "Visibility modifier words are reserved as class member names.");
            }
            visibility = visibility(advance().lexeme());
        }
        if (check(TokenType.PASS)) {
            Token pass = advance();
            expectStatementEnd();
            return new ClassPass(pass.location());
        }
        if (check(TokenType.IDENTIFIER) && peek().lexeme().equals("field")) {
            Token field = advance();
            Name fieldName = parseName();
            Optional<TypeExpr> fieldAnnotation = Optional.empty();
            if (check(TokenType.COLON)) {
                advance();
                fieldAnnotation = Optional.of(parseTypeExpr());
            }
            if (!atStatementEnd()) {
                throw unsupported(peek(), "Instance fields do not have initializers.");
            }
            expectStatementEnd();
            return new FieldDeclaration(fieldName, visibility, fieldAnnotation, field.location());
        }
        if (check(TokenType.IDENTIFIER) && (peek().lexeme().equals("static")
                || peek().lexeme().equals("property"))) {
            Token modifier = advance();
            boolean property = modifier.lexeme().equals("property");
            if (!check(TokenType.DEF)) {
                throw fail(peek(), "EXPECTED_DEF", "Expected 'def' after '" + modifier.lexeme() + "'.");
            }
            FunctionDefinition function = parseFunctionDefinition();
            MethodKind kind = MethodKind.STATIC;
            if (property) {
                if (function.parameters().size() == 1) {
                    kind = MethodKind.PROPERTY_GETTER;
                } else if (function.parameters().size() == 2) {
                    kind = MethodKind.PROPERTY_SETTER;
                } else {
                    throw unsupported(modifier, "Property accessors require self or self and value parameters.");
                }
            }
            return new MethodDefinition(function, visibility, kind, modifier.location());
        }
        if (check(TokenType.DEF)) {
            FunctionDefinition function = parseFunctionDefinition();
            return new MethodDefinition(function, visibility, MethodKind.INSTANCE, function.location());
        }
        if (check(TokenType.ASYNC)) {
            advance();
            if (!check(TokenType.DEF)) {
                throw fail(peek(), "EXPECTED_DEF", "Expected 'def' after 'async'.");
            }
            FunctionDefinition function = parseFunctionDefinition(true);
            return new MethodDefinition(function, visibility, MethodKind.INSTANCE, function.location());
        }
        if (check(TokenType.IDENTIFIER)) {
            if (isReservedClassMemberName(peek().lexeme())) {
                throw unsupported(peek(), "Modifier words are reserved as class member names.");
            }
            Name attribute = parseName();
            Optional<TypeExpr> attrAnnotation = Optional.empty();
            if (check(TokenType.COLON)) {
                advance();
                attrAnnotation = Optional.of(parseTypeExpr());
            }
            expect(TokenType.ASSIGN, "EXPECTED_ASSIGN", "Expected '=' after the class attribute name.");
            Expression value = parseExpression();
            expectStatementEnd();
            return new ClassAttribute(attribute, visibility, value, attrAnnotation, attribute.location());
        }
        throw unsupported(peek(), "Unsupported statement in class body.");
    }

    private boolean isVisibility(String value) {
        return value.equals("public") || value.equals("protected") || value.equals("private");
    }

    private Visibility visibility(String value) {
        return switch (value) {
            case "public" -> Visibility.PUBLIC;
            case "protected" -> Visibility.PROTECTED;
            case "private" -> Visibility.PRIVATE;
            default -> throw new IllegalArgumentException("Unknown visibility");
        };
    }

    private boolean isReservedClassMemberName(String value) {
        return isVisibility(value) || value.equals("field") || value.equals("static") || value.equals("property");
    }

    private FunctionDefinition parseFunctionDefinition() {
        return parseFunctionDefinition(false);
    }

    private FunctionDefinition parseAsyncFunctionDefinition() {
        advance();
        if (!check(TokenType.DEF)) {
            throw fail(peek(), "EXPECTED_DEF", "Expected 'def' after 'async'.");
        }
        return parseFunctionDefinition(true);
    }

    private FunctionDefinition parseFunctionDefinition(boolean async) {
        Token defToken = advance();
        Name name = parseName();
        expect(TokenType.LPAREN, "EXPECTED_TOKEN", "Expected '(' after the function name.");
        List<Name> parameters = new ArrayList<>();
        List<Optional<Expression>> defaults = new ArrayList<>();
        List<ParameterKind> kinds = new ArrayList<>();
        List<Optional<TypeExpr>> parameterAnnotations = new ArrayList<>();
        Set<String> parameterNames = new HashSet<>();
        boolean defaultSeen = false;
        boolean anyDefault = false;
        boolean keywordOnly = false;
        boolean variadicPositionalSeen = false;
        boolean variadicKeywordSeen = false;
        if (!check(TokenType.RPAREN)) {
            while (true) {
                if (check(TokenType.EOF)) {
                    throw fail(peek(), "EXPECTED_CLOSING_PARENTHESIS", "Expected ')' after function parameters.");
                }
                if (match(TokenType.STAR_STAR)) {
                    if (variadicKeywordSeen) {
                        throw fail(peek(), "INVALID_PARAMETER", "Duplicate **kwargs parameter.");
                    }
                    Name parameter = parseName();
                    if (!parameterNames.add(parameter.name())) {
                        throw fail(peek(), "INVALID_PARAMETER",
                                "Duplicate function parameter '" + parameter.name() + "'.");
                    }
                    if (match(TokenType.ASSIGN)) {
                        throw fail(peek(), "INVALID_PARAMETER", "Variadic parameters cannot have defaults.");
                    }
                    parameters.add(parameter);
                    defaults.add(Optional.empty());
                    kinds.add(ParameterKind.VARIADIC_KEYWORD);
                    parameterAnnotations.add(Optional.empty());
                    variadicKeywordSeen = true;
                    keywordOnly = true;
                    if (!match(TokenType.COMMA)) {
                        break;
                    }
                    throw fail(peek(), "INVALID_PARAMETER", "No parameters may follow **kwargs.");
                }
                if (match(TokenType.STAR)) {
                    if (keywordOnly || variadicPositionalSeen || variadicKeywordSeen) {
                        throw fail(peek(), "INVALID_PARAMETER", "Invalid * parameter ordering.");
                    }
                    if (match(TokenType.COMMA)) {
                        keywordOnly = true;
                        if (check(TokenType.RPAREN)) {
                            throw fail(peek(), "INVALID_PARAMETER", "Bare * must be followed by a parameter.");
                        }
                        continue;
                    }
                    Name parameter = parseName();
                    if (!parameterNames.add(parameter.name())) {
                        throw fail(peek(), "INVALID_PARAMETER",
                                "Duplicate function parameter '" + parameter.name() + "'.");
                    }
                    if (match(TokenType.ASSIGN)) {
                        throw fail(peek(), "INVALID_PARAMETER", "Variadic parameters cannot have defaults.");
                    }
                    parameters.add(parameter);
                    defaults.add(Optional.empty());
                    kinds.add(ParameterKind.VARIADIC_POSITIONAL);
                    parameterAnnotations.add(Optional.empty());
                    variadicPositionalSeen = true;
                    keywordOnly = true;
                } else if (match(TokenType.SLASH)) {
                    if (keywordOnly || variadicPositionalSeen || variadicKeywordSeen || parameters.isEmpty()) {
                        throw fail(peek(), "INVALID_PARAMETER", "Invalid positional-only marker.");
                    }
                    boolean marked = false;
                    for (int index = 0; index < kinds.size(); index++) {
                        if (kinds.get(index) == ParameterKind.POSITIONAL_OR_KEYWORD) {
                            kinds.set(index, ParameterKind.POSITIONAL_ONLY);
                            marked = true;
                        }
                    }
                    if (!marked) {
                        throw fail(peek(), "INVALID_PARAMETER", "Invalid positional-only marker.");
                    }
                    if (check(TokenType.RPAREN)) {
                        break;
                    }
                    if (!match(TokenType.COMMA)) {
                        throw fail(peek(), "INVALID_PARAMETER", "Invalid positional-only marker.");
                    }
                    continue;
                } else {
                    if (variadicKeywordSeen) {
                        throw fail(peek(), "INVALID_PARAMETER", "No parameters may follow **kwargs.");
                    }
                    if (!check(TokenType.IDENTIFIER)) {
                        throw fail(peek(), "INVALID_PARAMETER", "Function parameters must be identifiers.");
                    }
                    Name parameter = parseName();
                    if (!parameterNames.add(parameter.name())) {
                        throw fail(peek(), "INVALID_PARAMETER",
                                "Duplicate function parameter '" + parameter.name() + "'.");
                    }
                    Optional<TypeExpr> paramAnnotation = Optional.empty();
                    if (match(TokenType.COLON)) {
                        paramAnnotation = Optional.of(parseTypeExpr());
                    }
                    ParameterKind kind = keywordOnly ? ParameterKind.KEYWORD_ONLY
                            : ParameterKind.POSITIONAL_OR_KEYWORD;
                    Optional<Expression> defaultValue = Optional.empty();
                    if (match(TokenType.ASSIGN)) {
                        defaultValue = Optional.of(parseExpression());
                        anyDefault = true;
                        if (!keywordOnly) {
                            defaultSeen = true;
                        }
                    } else if (!keywordOnly && defaultSeen) {
                        throw fail(peek(), "INVALID_PARAMETER",
                                "Required parameters cannot follow default parameters.");
                    }
                    parameters.add(parameter);
                    defaults.add(defaultValue);
                    kinds.add(kind);
                    parameterAnnotations.add(paramAnnotation);
                }
                if (!match(TokenType.COMMA)) {
                    break;
                }
                if (check(TokenType.RPAREN)) {
                    throw fail(peek(), "INVALID_PARAMETER", "Trailing commas in parameter lists are not supported.");
                }
            }
        }
        expect(TokenType.RPAREN, "EXPECTED_CLOSING_PARENTHESIS", "Expected ')' after function parameters.");
        Optional<TypeExpr> returnAnnotation = Optional.empty();
        if (match(TokenType.ARROW)) {
            returnAnnotation = Optional.of(parseTypeExpr());
        }
        List<Statement> body = parseSuite();
        return new FunctionDefinition(name, parameters, body, defToken.location(), anyDefault ? defaults : List.of(),
                kinds, parameterAnnotations, returnAnnotation, async);
    }

    private List<Statement> parseSuite() {
        if (!check(TokenType.COLON)) {
            report(peek(), "EXPECTED_COLON", "Expected ':' after the compound statement header.");
            synchronize();
            if (!match(TokenType.INDENT)) {
                return List.of();
            }
        } else {
            advance();
            if (!match(TokenType.NEWLINE)) {
                report(peek(), "EXPECTED_NEWLINE", "Expected a newline after ':'.");
                synchronize();
                return List.of();
            }
            if (!match(TokenType.INDENT)) {
                report(peek(), "UNEXPECTED_INDENT", "Expected an indented block.");
                return List.of();
            }
        }
        return parseIndentedBody();
    }

    private List<Statement> parseIndentedBody() {
        List<Statement> body = parseStatements(true);
        if (body.isEmpty()) {
            report(peek(), "EXPECTED_STATEMENT", "Expected at least one statement in the block.");
        }
        if (match(TokenType.DEDENT)) {
            return body;
        }
        if (check(TokenType.EOF)) {
            report(peek(), "EXPECTED_DEDENT", "Expected the end of the indented block.");
            return body;
        }
        report(peek(), "EXPECTED_DEDENT", "Expected the end of the indented block.");
        synchronize();
        return body;
    }

    private Expression parseExpression() {
        return parseConditional();
    }

    private Expression parseConditional() {
        Expression expression = parseOr();
        if (check(TokenType.IF)) {
            Token ifToken = advance();
            Expression condition = parseOr();
            expect(TokenType.ELSE, "EXPECTED_ELSE", "Expected 'else' in conditional expression.");
            Expression ifFalse = parseConditional();
            return new ConditionalExpression(condition, expression, ifFalse,
                    expression.location());
        }
        return expression;
    }

    private Expression parseOr() {
        Expression expression = parseAnd();
        while (check(TokenType.OR)) {
            Token operator = advance();
            Expression right = parseAnd();
            expression = new BinaryExpression(expression, BinaryOperator.OR, right, expression.location());
        }
        return expression;
    }

    private Expression parseAnd() {
        Expression expression = parseNot();
        while (check(TokenType.AND)) {
            Token operator = advance();
            Expression right = parseNot();
            expression = new BinaryExpression(expression, BinaryOperator.AND, right, expression.location());
        }
        return expression;
    }

    private Expression parseNot() {
        if (check(TokenType.NOT)) {
            Token operator = advance();
            return new UnaryExpression(UnaryOperator.NOT, parseNot(), operator.location());
        }
        return parseComparison();
    }

    private Expression parseComparison() {
        Expression expression = parseAdditive();
        if (isComparisonOperator(peek().type())) {
            Token operator = advance();
            Expression right = parseAdditive();
            expression = new ComparisonExpression(expression, comparisonOperator(operator.type()), right,
                    expression.location());
            if (isComparisonOperator(peek().type()) || check(TokenType.IS) || check(TokenType.IN)) {
                throw unsupported(peek(), "Chained or identity comparisons are not supported.");
            }
        } else if (check(TokenType.IS) || check(TokenType.IN)) {
            throw unsupported(peek(), "Identity and membership expressions are not supported.");
        }
        return expression;
    }

    private Expression parseAdditive() {
        Expression expression = parseMultiplicative();
        while (check(TokenType.PLUS) || check(TokenType.MINUS)) {
            Token operator = advance();
            Expression right = parseMultiplicative();
            BinaryOperator binaryOperator = operator.type() == TokenType.PLUS
                    ? BinaryOperator.PLUS : BinaryOperator.MINUS;
            expression = new BinaryExpression(expression, binaryOperator, right, expression.location());
        }
        return expression;
    }

    private Expression parseMultiplicative() {
        Expression expression = parseUnary();
        while (check(TokenType.STAR) || check(TokenType.SLASH) || check(TokenType.SLASH_SLASH)
                || check(TokenType.PERCENT)) {
            Token operator = advance();
            Expression right = parseUnary();
            BinaryOperator binaryOperator = switch (operator.type()) {
                case STAR -> BinaryOperator.STAR;
                case SLASH -> BinaryOperator.SLASH;
                case SLASH_SLASH -> BinaryOperator.SLASH_SLASH;
                case PERCENT -> BinaryOperator.PERCENT;
                default -> throw new IllegalStateException("Unexpected multiplicative operator");
            };
            expression = new BinaryExpression(expression, binaryOperator, right, expression.location());
        }
        return expression;
    }

    private Expression parseUnary() {
        if (check(TokenType.AWAIT)) {
            Token await = advance();
            return new AwaitExpression(parseUnary(), await.location());
        }
        if (check(TokenType.PLUS) || check(TokenType.MINUS)) {
            Token operator = advance();
            UnaryOperator unaryOperator = operator.type() == TokenType.PLUS
                    ? UnaryOperator.PLUS : UnaryOperator.MINUS;
            return new UnaryExpression(unaryOperator, parseUnary(), operator.location());
        }
        return parseExponentiation();
    }

    private Expression parseExponentiation() {
        Expression expression = parsePostfix();
        if (check(TokenType.STAR_STAR)) {
            Token operator = advance();
            Expression right = parseUnary();
            return new BinaryExpression(expression, BinaryOperator.STAR_STAR, right, expression.location());
        }
        return expression;
    }

    private Expression parsePostfix() {
        Expression expression = parsePrimary();
        if (expression instanceof Name name && name.name().equals("super")) {
            if (!check(TokenType.LPAREN)) {
                throw unsupported(peek(), "super must be called as super().");
            }
            Token superToken = advance();
            if (!check(TokenType.RPAREN)) {
                throw unsupported(peek(), "super() does not accept arguments.");
            }
            advance();
            expression = new SuperExpression(superToken.location());
        }
        while (true) {
            if (match(TokenType.DOT)) {
                Token attribute = expect(TokenType.IDENTIFIER, "EXPECTED_ATTRIBUTE",
                        "Expected an attribute name after '.'.");
                expression = new AttributeAccess(expression, new Name(attribute.lexeme(), attribute.location()),
                        expression.location());
            } else if (match(TokenType.LPAREN)) {
                ParsedArguments arguments = parseArguments();
                expression = new FunctionCall(expression, arguments.positional(), arguments.keywords(),
                        arguments.positionalExpansion(), arguments.keywordExpansion(), expression.location());
            } else if (match(TokenType.LBRACKET)) {
                // Check for slice syntax: [start:stop:step] where any part may be omitted
                Optional<Expression> sliceStart = Optional.empty();
                Optional<Expression> sliceStop = Optional.empty();
                Optional<Expression> sliceStep = Optional.empty();
                boolean isSlice = false;
                
                if (!check(TokenType.COLON)) {
                    sliceStart = Optional.of(parseExpression());
                }
                if (match(TokenType.COLON)) {
                    isSlice = true;
                    if (!check(TokenType.COLON) && !check(TokenType.RBRACKET)) {
                        sliceStop = Optional.of(parseExpression());
                    }
                    if (match(TokenType.COLON)) {
                        if (!check(TokenType.RBRACKET)) {
                            sliceStep = Optional.of(parseExpression());
                        }
                    }
                }
                expect(TokenType.RBRACKET, "EXPECTED_CLOSING_BRACKET", "Expected ']' after the index.");
                if (isSlice) {
                    expression = new Slice(expression, sliceStart, sliceStop, sliceStep, expression.location());
                } else {
                    expression = new Subscript(expression, sliceStart.orElseThrow(), expression.location());
                }
            } else {
                return expression;
            }
        }
    }

    private ParsedArguments parseArguments() {
        List<Expression> positional = new ArrayList<>();
        List<KeywordArgument> keywords = new ArrayList<>();
        Optional<Expression> positionalExpansion = Optional.empty();
        Optional<Expression> keywordExpansion = Optional.empty();
        Set<String> keywordNames = new HashSet<>();
        if (match(TokenType.RPAREN)) {
            return new ParsedArguments(positional, keywords, positionalExpansion, keywordExpansion);
        }
        boolean keywordSeen = false;
        while (true) {
            if (keywordExpansion.isPresent()) {
                throw fail(peek(), "INVALID_ARGUMENT_ORDER", "No arguments may follow **kwargs.");
            }
            if (check(TokenType.STAR_STAR)) {
                advance();
                keywordExpansion = Optional.of(parseExpression());
                keywordSeen = true;
            } else if (check(TokenType.STAR)) {
                if (keywordSeen || positionalExpansion.isPresent()) {
                    throw fail(peek(), "INVALID_ARGUMENT_ORDER", "Invalid * argument ordering.");
                }
                advance();
                positionalExpansion = Optional.of(parseExpression());
            } else if (check(TokenType.IDENTIFIER) && peek(1).type() == TokenType.ASSIGN) {
                Name name = parseName();
                advance();
                Expression value = parseExpression();
                if (!keywordNames.add(name.name())) {
                    throw fail(peek(), "DUPLICATE_KEYWORD", "Duplicate keyword argument '" + name.name() + "'.");
                }
                keywords.add(new KeywordArgument(name, value, name.location()));
                keywordSeen = true;
            } else {
                if (keywordSeen || positionalExpansion.isPresent()) {
                    throw fail(peek(), "INVALID_ARGUMENT_ORDER",
                            "Positional arguments cannot follow keyword or * arguments.");
                }
                positional.add(parseExpression());
            }
            if (match(TokenType.COMMA)) {
                if (check(TokenType.RPAREN)) {
                    throw fail(peek(), "EXPECTED_EXPRESSION", "Expected an argument after ','.");
                }
                continue;
            }
            expect(TokenType.RPAREN, "EXPECTED_CLOSING_PARENTHESIS", "Expected ')' after function arguments.");
            return new ParsedArguments(positional, keywords, positionalExpansion, keywordExpansion);
        }
    }

    private record ParsedArguments(List<Expression> positional, List<KeywordArgument> keywords,
                                   Optional<Expression> positionalExpansion,
                                   Optional<Expression> keywordExpansion) {
    }

    private Expression parsePrimary() {
        Token token = peek();
        return switch (token.type()) {
            case INTEGER -> new Literal(LiteralKind.INTEGER, advance().lexeme(), token.location());
            case FLOAT -> new Literal(LiteralKind.FLOAT, advance().lexeme(), token.location());
            case STRING -> new Literal(LiteralKind.STRING, advance().lexeme(), token.location());
            case TRUE -> new Literal(LiteralKind.TRUE, advance().lexeme(), token.location());
            case FALSE -> new Literal(LiteralKind.FALSE, advance().lexeme(), token.location());
            case NONE -> new Literal(LiteralKind.NONE, advance().lexeme(), token.location());
            case IDENTIFIER -> {
                rejectUnsupportedSoftKeyword(token);
                yield parseName();
            }
            case LPAREN -> parseParenthesizedExpression();
            case LBRACKET -> parseListLiteral();
            case LBRACE -> parseDictLiteral();
            case LAMBDA -> parseLambda();
            case CLASS, YIELD -> throw unsupported(token, "Unsupported expression '" + token.lexeme() + "'.");
            default -> throw fail(token, "EXPECTED_EXPRESSION", "Expected an expression.");
        };
    }

    private Expression parseParenthesizedExpression() {
        advance();
        if (check(TokenType.RPAREN)) {
            throw fail(peek(), "EXPECTED_EXPRESSION", "Expected an expression inside parentheses.");
        }
        Expression expression = parseExpression();
        expect(TokenType.RPAREN, "EXPECTED_CLOSING_PARENTHESIS", "Expected ')' after the expression.");
        return expression;
    }

    private Expression parseListLiteral() {
        Token bracket = advance();
        if (match(TokenType.RBRACKET)) {
            return new ListLiteral(List.of(), bracket.location());
        }
        Expression first = parseExpression();
        if (check(TokenType.FOR)) {
            List<ComprehensionClause> clauses = parseComprehensionClauses();
            expect(TokenType.RBRACKET, "EXPECTED_CLOSING_BRACKET", "Expected ']' after the list comprehension.");
            return new ListComprehension(first, clauses,
                    lowerComprehension(first, null, clauses, bracket.location(), false), bracket.location());
        }
        List<Expression> elements = new ArrayList<>();
        elements.add(first);
        while (match(TokenType.COMMA)) {
            if (check(TokenType.RBRACKET)) {
                break;
            }
            elements.add(parseExpression());
        }
        expect(TokenType.RBRACKET, "EXPECTED_CLOSING_BRACKET", "Expected ']' after the list literal.");
        return new ListLiteral(elements, bracket.location());
    }

    private Expression parseDictLiteral() {
        Token brace = advance();
        if (match(TokenType.RBRACE)) {
            return new DictLiteral(List.of(), brace.location());
        }
        Expression key = parseExpression();
        expect(TokenType.COLON, "EXPECTED_COLON", "Expected ':' after the dictionary key.");
        Expression value = parseExpression();
        if (check(TokenType.FOR)) {
            List<ComprehensionClause> clauses = parseComprehensionClauses();
            expect(TokenType.RBRACE, "EXPECTED_CLOSING_BRACE", "Expected '}' after the dictionary comprehension.");
            return new DictComprehension(key, value, clauses,
                    lowerComprehension(key, value, clauses, brace.location(), true), brace.location());
        }
        List<DictEntry> entries = new ArrayList<>();
        entries.add(new DictEntry(key, value));
        while (match(TokenType.COMMA)) {
            if (check(TokenType.RBRACE)) {
                break;
            }
            Expression nextKey = parseExpression();
            expect(TokenType.COLON, "EXPECTED_COLON", "Expected ':' after the dictionary key.");
            Expression nextValue = parseExpression();
            entries.add(new DictEntry(nextKey, nextValue));
        }
        expect(TokenType.RBRACE, "EXPECTED_CLOSING_BRACE", "Expected '}' after the dictionary literal.");
        return new DictLiteral(entries, brace.location());
    }

    private List<ComprehensionClause> parseComprehensionClauses() {
        List<ComprehensionClause> clauses = new ArrayList<>();
        while (check(TokenType.FOR)) {
            Token forToken = advance();
            PatternSequence target = parsePatternSequence(TokenType.IN);
            if (target.targets().isEmpty()) {
                throw fail(forToken, "EXPECTED_TARGET", "Expected a comprehension iteration target.");
            }
            List<UnpackTarget> targets = target.targets();
            boolean sequenceTarget = target.commaSeparated();
            if (!target.commaSeparated() && targets.size() == 1 && targets.get(0).nested()) {
                targets = targets.get(0).children();
                sequenceTarget = true;
            }
            expect(TokenType.IN, "EXPECTED_IN", "Expected 'in' after the comprehension target.");
            Expression iterable = parseOr();
            List<Expression> filters = new ArrayList<>();
            while (match(TokenType.IF)) {
                filters.add(parseOr());
            }
            clauses.add(new ComprehensionClause(targets, iterable, filters, forToken.location(), sequenceTarget));
        }
        if (clauses.isEmpty()) {
            throw fail(peek(), "EXPECTED_FOR", "Expected a 'for' clause in comprehension.");
        }
        return clauses;
    }

    private FunctionCall lowerComprehension(Expression first, Expression second,
            List<ComprehensionClause> clauses, SourceLocation location, boolean dictionary) {
        int id = lambdaCounter++;
        String resultName = "<comprehension-result:" + id + ">";
        Name iterableParameter = synthetic(new Name("<comprehension-iterable:" + id + ">", location));
        Expression empty = synthetic(dictionary ? new DictLiteral(List.of(), location)
                : new ListLiteral(List.of(), location));
        List<Statement> body = new ArrayList<>();
        body.add(synthetic(new Assignment(synthetic(new Name(resultName, location)), empty, location)));
        Statement nested = dictionary
                ? synthetic(new SubscriptAssignment(
                        synthetic(new Subscript(synthetic(new Name(resultName, location)), first, location)),
                        second, location))
                : synthetic(new ListAppendStatement(synthetic(new Name(resultName, location)), first,
                        location));
        for (int clauseIndex = clauses.size() - 1; clauseIndex >= 0; clauseIndex--) {
            ComprehensionClause clause = clauses.get(clauseIndex);
            for (int filterIndex = clause.filters().size() - 1; filterIndex >= 0; filterIndex--) {
                Expression filter = clause.filters().get(filterIndex);
                nested = synthetic(new IfStatement(filter, List.of(nested), List.of(), List.of(),
                        filter.location()));
            }
            boolean simpleTarget = !clause.sequenceTarget() && clause.targets().size() == 1
                    && !clause.targets().get(0).nested() && !clause.targets().get(0).starred();
            Name target = simpleTarget ? clause.targets().get(0).name()
                    : synthetic(new Name("<comprehension-target:" + id + ":" + clauseIndex + ">",
                            clause.location()));
            Expression iterable = clauseIndex == 0 ? iterableParameter : clause.iterable();
            if (simpleTarget) {
                nested = synthetic(new ForStatement(target, iterable, List.of(nested), clause.location()));
            } else {
                List<Statement> unpacked = new ArrayList<>();
                unpacked.add(synthetic(new UnpackAssignment(clause.targets(),
                        synthetic(new Name(target.name(), target.location())), clause.location())));
                unpacked.add(nested);
                nested = synthetic(new ForStatement(target, iterable, unpacked, clause.location()));
            }
        }
        body.add(nested);
        body.add(synthetic(new ReturnStatement(
                Optional.of(synthetic(new Name(resultName, location))), location)));
        FunctionDefinition definition = synthetic(new FunctionDefinition(
                synthetic(new Name("<comprehension:" + id + ">", location)),
                List.of(iterableParameter), body, location));
        LambdaExpression lambda = synthetic(new LambdaExpression(definition, location));
        return synthetic(new FunctionCall(lambda, List.of(clauses.get(0).iterable()), location));
    }

    private Expression parseLambda() {
        Token lambdaToken = advance();
        List<Name> parameters = new ArrayList<>();
        Set<String> parameterNames = new HashSet<>();
        if (!check(TokenType.COLON)) {
            while (true) {
                if (!check(TokenType.IDENTIFIER)) {
                    throw fail(peek(), "INVALID_PARAMETER", "Lambda parameters must be identifiers.");
                }
                Name parameter = parseName();
                if (!parameterNames.add(parameter.name())) {
                    throw fail(peek(), "INVALID_PARAMETER",
                            "Duplicate lambda parameter '" + parameter.name() + "'.");
                }
                parameters.add(parameter);
                if (!match(TokenType.COMMA)) {
                    break;
                }
            }
        }
        expect(TokenType.COLON, "EXPECTED_COLON", "Expected ':' after the lambda parameters.");
        Expression bodyExpression = parseExpression();
        Name syntheticName = synthetic(new Name("<lambda:" + (lambdaCounter++) + ">",
                lambdaToken.location()));
        List<Statement> syntheticBody = List.of(
                synthetic(new ReturnStatement(Optional.of(bodyExpression), lambdaToken.location())));
        FunctionDefinition definition = synthetic(new FunctionDefinition(syntheticName, parameters,
                syntheticBody, lambdaToken.location()));
        return synthetic(new LambdaExpression(definition, lambdaToken.location()));
    }

    private Name parseName() {
        Token token = expect(TokenType.IDENTIFIER, "EXPECTED_IDENTIFIER", "Expected an identifier.");
        return new Name(token.lexeme(), token.location());
    }

    private void expectStatementEnd() {
        if (!match(TokenType.NEWLINE)) {
            throw fail(peek(), "EXPECTED_NEWLINE", "Expected a newline after the statement.");
        }
    }

    private Token expect(TokenType type, String code, String message) {
        if (check(type)) {
            return advance();
        }
        throw fail(peek(), code, message);
    }

    private void synchronize() {
        while (!check(TokenType.EOF)) {
            if (match(TokenType.NEWLINE)) {
                return;
            }
            if (check(TokenType.DEDENT)) {
                return;
            }
            advance();
        }
    }

    private boolean match(TokenType type) {
        if (!check(type)) {
            return false;
        }
        advance();
        return true;
    }

    private boolean check(TokenType type) {
        return peek().type() == type;
    }

    private Token advance() {
        Token token = peek();
        if (!check(TokenType.EOF)) {
            current++;
        }
        return token;
    }

    private Token peek() {
        return tokens.get(current);
    }

    private Token peek(int distance) {
        return tokens.get(Math.min(current + distance, tokens.size() - 1));
    }

    private void rejectUnsupportedSoftKeyword(Token token) {
        if (token.lexeme().equals("async") || token.lexeme().equals("await")) {
            throw unsupported(token, "Async and await syntax are not supported.");
        }
    }

    private void report(Token token, String code, String message) {
        diagnostics.add(new ParserDiagnostic(token.location(), code, message));
    }

    private ParseFailure fail(Token token, String code, String message) {
        report(token, code, message);
        return new ParseFailure();
    }

    private ParseFailure unexpected(Token token) {
        return fail(token, "UNEXPECTED_TOKEN", "Unexpected token '" + token.lexeme() + "'.");
    }

    private ParseFailure unsupported(Token token, String message) {
        return fail(token, "UNSUPPORTED_SYNTAX", message);
    }

    private static boolean isComparisonOperator(TokenType type) {
        return switch (type) {
            case EQUAL_EQUAL, NOT_EQUAL, LESS, LESS_EQUAL, GREATER, GREATER_EQUAL -> true;
            default -> false;
        };
    }

    private static ComparisonOperator comparisonOperator(TokenType type) {
        return switch (type) {
            case EQUAL_EQUAL -> ComparisonOperator.EQUAL_EQUAL;
            case NOT_EQUAL -> ComparisonOperator.NOT_EQUAL;
            case LESS -> ComparisonOperator.LESS;
            case LESS_EQUAL -> ComparisonOperator.LESS_EQUAL;
            case GREATER -> ComparisonOperator.GREATER;
            case GREATER_EQUAL -> ComparisonOperator.GREATER_EQUAL;
            default -> throw new IllegalArgumentException("Not a comparison operator");
        };
    }

    private static boolean isAssignmentOperator(TokenType type) {
        return switch (type) {
            case PLUS_EQUAL, MINUS_EQUAL, STAR_EQUAL, SLASH_EQUAL, PERCENT_EQUAL, STAR_STAR_EQUAL,
                    SLASH_SLASH_EQUAL, AMPERSAND_EQUAL, PIPE_EQUAL, CARET_EQUAL, LEFT_SHIFT_EQUAL,
                    RIGHT_SHIFT_EQUAL, AT_EQUAL, WALRUS -> true;
            default -> false;
        };
    }

    private static final class ParseFailure extends RuntimeException {
        private ParseFailure() {
            super(null, null, false, false);
        }
    }
}
