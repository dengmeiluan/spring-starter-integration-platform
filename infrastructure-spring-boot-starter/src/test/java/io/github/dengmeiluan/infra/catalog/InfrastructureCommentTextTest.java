package io.github.dengmeiluan.infra.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class InfrastructureCommentTextTest {

    @Test
    void sanitizeReturnsNullForBlankInput() {
        assertNull(InfrastructureCommentText.sanitize(
                null, InfrastructureCommentText.MAX_COMMENT_LENGTH));
        assertNull(InfrastructureCommentText.sanitize(
                "", InfrastructureCommentText.MAX_COMMENT_LENGTH));
        assertNull(InfrastructureCommentText.sanitize(
                "   ", InfrastructureCommentText.MAX_COMMENT_LENGTH));
    }

    @Test
    void sanitizeStripsIsoControlCharacters() {
        assertEquals("a b c d", InfrastructureCommentText.sanitize(
                "a\u0000b\tc\nd", InfrastructureCommentText.MAX_COMMENT_LENGTH));
        assertEquals("order table", InfrastructureCommentText.sanitize(
                "  order \r\n table  ", InfrastructureCommentText.MAX_COMMENT_LENGTH));
    }

    @Test
    void sanitizeRejectsCredentialShapedComment() {
        assertNull(InfrastructureCommentText.sanitize(
                "password=abc123", InfrastructureCommentText.MAX_COMMENT_LENGTH));
    }

    @Test
    void sanitizeTruncatesBeyondMaxLength() {
        StringBuilder raw = new StringBuilder();
        for (int index = 0; index < 600; index++) {
            raw.append('a');
        }

        String sanitized = InfrastructureCommentText.sanitize(
                raw.toString(), InfrastructureCommentText.MAX_COMMENT_LENGTH);

        assertEquals(InfrastructureCommentText.MAX_COMMENT_LENGTH, sanitized.length());
    }
}
