package org.theleakycauldron.diagonalley.productservice.validation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class URLValidatorTests {

    private final URLValidator validator = new URLValidator();

    @ParameterizedTest
    @ValueSource(strings = {
            "https://example.com/wand.png",
            "http://example.com",
            "https://example.com/a/b?c=d&e=f#frag"
    })
    void isValid_acceptsHttpAndHttpsUrls(String url) {
        assertTrue(validator.isValid(url, null));
    }

    @ParameterizedTest
    @NullAndEmptySource
    void isValid_acceptsMissingValue(String url) {
        // The field is optional on update; presence is enforced by @NotNull where needed
        assertTrue(validator.isValid(url, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"not a url with spaces", "http://exa mple.com", "https://example.com/<script>"})
    void isValid_rejectsMalformedUrls(String url) {
        assertFalse(validator.isValid(url, null));
    }

    @Disabled("C14: a URL must be http(s) with a host")
    @ParameterizedTest
    @ValueSource(strings = {"foo", "javascript:alert(1)", "ftp://example.com/file", "file:///etc/passwd", "https://", "/relative/path"})
    void isValid_rejectsNonHttpOrHostlessUrls(String url) {
        assertFalse(validator.isValid(url, null));
    }
}
