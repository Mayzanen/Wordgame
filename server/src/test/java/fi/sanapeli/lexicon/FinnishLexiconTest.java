package fi.sanapeli.lexicon;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinnishLexiconTest {
    @Test
    void loadsTheCompleteImportedDictionaryAndCuratedAnswers() throws IOException, NoSuchAlgorithmException {
        FinnishLexicon lexicon = new FinnishLexicon();
        byte[] guesses = new ClassPathResource("lexicon/valid-guesses.txt").getContentAsByteArray();
        assertEquals(3_358, new String(guesses, UTF_8).lines().distinct().count());
        assertEquals("7b9b50c849532d1251e790f91a82deb0707257ac1005233e1b891c266e8fb6dc",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(guesses)));

        assertTrue(lexicon.acceptsGuess("po\u0308yta\u0308"));
        assertTrue(lexicon.acceptsGuess("  TÄHTI  "));
        assertFalse(lexicon.acceptsGuess("poyta"));
        assertFalse(lexicon.acceptsGuess("enään"));
        assertFalse(lexicon.acceptsGuess("zzzzz"));
        assertEquals(41, lexicon.answers().size());
        assertTrue(lexicon.answers().stream().allMatch(lexicon::acceptsGuess));
    }
}
