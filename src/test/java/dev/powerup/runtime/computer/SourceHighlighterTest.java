package dev.powerup.runtime.computer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.powerup.language.Lexer;
import dev.powerup.language.Token;
import java.util.List;
import org.junit.jupiter.api.Test;

class SourceHighlighterTest {
    @Test
    void highlightsUseLexerTokensAndPositions() {
        String source = "def main():\n    # comment\n    return 42 # tail\n";
        List<SourceHighlighter.Highlight> highlights = SourceHighlighter.highlight(source);
        assertTrue(highlights.stream().anyMatch(highlight -> highlight.category().equals("KEYWORD")));
        assertTrue(highlights.stream().anyMatch(highlight -> highlight.category().equals("NUMBER")));
        assertTrue(highlights.stream().anyMatch(highlight -> highlight.category().equals("COMMENT")
                && source.substring(highlight.start(), highlight.end()).equals("# comment")));
        assertTrue(highlights.stream().anyMatch(highlight -> highlight.category().equals("COMMENT")
                && source.substring(highlight.start(), highlight.end()).equals("# tail")));
        Token token = Lexer.lex(source).tokens().stream().filter(item -> item.lexeme().equals("return")).findFirst()
                .orElseThrow();
        assertEquals(3, token.location().line());
        assertEquals(5, token.location().column());
    }

    @Test
    void incompleteStringsAndHashesDoNotCrashOrBecomeComments() {
        String source = "def main():\n    return \"open # still string";
        List<SourceHighlighter.Highlight> highlights = SourceHighlighter.highlight(source);
        assertTrue(highlights.stream().anyMatch(highlight -> highlight.category().equals("STRING")));
        assertFalse(highlights.stream().anyMatch(highlight -> highlight.category().equals("COMMENT")));
        assertDoesNotThrow(() -> SourceHighlighter.highlight("def main(:\n"));
    }
}
