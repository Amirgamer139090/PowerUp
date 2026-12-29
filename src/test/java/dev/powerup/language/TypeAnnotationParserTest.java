package dev.powerup.language;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.ast.Ast.*;
import org.junit.jupiter.api.Test;

class TypeAnnotationParserTest {
    @Test
    void parameterAnnotationIsParsed() {
        ParseResult result = parse("def foo(x: int):\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        assertEquals(1, func.parameterAnnotations().size());
        assertTrue(func.parameterAnnotations().get(0).isPresent());
        TypeExpr ann = func.parameterAnnotations().get(0).orElseThrow();
        assertEquals("int", ann.name());
    }

    @Test
    void returnAnnotationIsParsed() {
        ParseResult result = parse("def foo() -> int:\n    return 42\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        assertTrue(func.returnAnnotation().isPresent());
        assertEquals("int", func.returnAnnotation().orElseThrow().name());
    }

    @Test
    void unionAnnotationIsParsed() {
        ParseResult result = parse("def foo(x: int | str):\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        TypeExpr ann = func.parameterAnnotations().get(0).orElseThrow();
        assertEquals(TypeExpr.TypeExprKind.UNION, ann.kind());
    }

    @Test
    void nullableAnnotationIsParsed() {
        ParseResult result = parse("def foo(x: int | None):\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        TypeExpr ann = func.parameterAnnotations().get(0).orElseThrow();
        assertEquals(TypeExpr.TypeExprKind.UNION, ann.kind());
    }

    @Test
    void collectionAnnotationIsParsed() {
        ParseResult result = parse("def foo(x: list[int]):\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        TypeExpr ann = func.parameterAnnotations().get(0).orElseThrow();
        assertEquals(TypeExpr.TypeExprKind.LIST, ann.kind());
        assertEquals(1, ann.arguments().size());
    }

    @Test
    void dictAnnotationIsParsed() {
        ParseResult result = parse("def foo(x: dict[str, int]):\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        TypeExpr ann = func.parameterAnnotations().get(0).orElseThrow();
        assertEquals(TypeExpr.TypeExprKind.DICT, ann.kind());
        assertEquals(2, ann.arguments().size());
    }

    @Test
    void variableAnnotationIsParsed() {
        ParseResult result = parse("value: int = 10\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        Assignment assign = assertInstanceOf(Assignment.class, result.program().statements().get(0));
        assertTrue(assign.annotation().isPresent());
        assertEquals("int", assign.annotation().orElseThrow().name());
    }

    @Test
    void annotatedFunctionWithDefaultIsParsed() {
        ParseResult result = parse("def foo(x: int = 5) -> int:\n    return x\n");
        assertFalse(result.hasErrors(), result.diagnostics().toString());
        FunctionDefinition func = assertInstanceOf(FunctionDefinition.class,
                result.program().statements().get(0));
        assertTrue(func.parameterAnnotations().get(0).isPresent());
        assertTrue(func.returnAnnotation().isPresent());
        assertTrue(func.defaults().get(0).isPresent());
    }

    @Test
    void unknownTypeConstructorIsRejected() {
        ParseResult result = parse("def foo(x: set[int]):\n    return x\n");
        assertTrue(result.hasErrors(), "Unknown type constructor should be rejected");
    }

    private static ParseResult parse(String source) {
        LexerResult lexed = Lexer.lex(source);
        assertFalse(lexed.hasErrors(), lexed.diagnostics().toString());
        return Parser.parse(lexed.tokens());
    }
}
