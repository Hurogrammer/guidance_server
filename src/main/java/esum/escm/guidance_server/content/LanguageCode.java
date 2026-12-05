package esum.escm.guidance_server.content;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * The value of `CONTENT BLOCKS`.LANGUAGE_CODE. It uses the same judgment as ALLOW_AI:
 * text with only ASCII and emojis is "eng", and text with any other character is "not eng".
 */
public final class LanguageCode {
    public static final String ENGLISH = "eng";
    public static final String NOT_ENGLISH = "not eng";

    private LanguageCode() {}

    /** The website judged the text for allow_ai. 1 means only ASCII and emojis. */
    public static String of(int allowAi) {
        return allowAi == 1 ? ENGLISH : NOT_ENGLISH;
    }

    /** A request can send language_code itself, for example for the caption of an image. */
    static String validated(String value) {
        if (!ENGLISH.equals(value) && !NOT_ENGLISH.equals(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "language_code must be \"eng\" or \"not eng\"");
        }
        return value;
    }
}
