package fi.sanapeli.lexicon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FinnishLexiconTest {
    @Test
    void createsAPrivateOrderWithEveryImportedWordAndReusesIt(@TempDir Path temp)
            throws IOException, NoSuchAlgorithmException {
        Path file = temp.resolve("private/words.txt");
        FinnishLexicon lexicon = new FinnishLexicon(file.toString());
        byte[] guesses = new ClassPathResource("lexicon/valid-guesses.txt").getContentAsByteArray();
        assertEquals(Set.copyOf(new String(guesses, UTF_8).lines().toList()), Set.copyOf(lexicon.words()));
        assertEquals(3_358, lexicon.words().size());
        assertEquals(lexicon.words(), Files.readAllLines(file, UTF_8));
        assertEquals(lexicon.words(), new FinnishLexicon(file.toString()).words());
        assertEquals("7b9b50c849532d1251e790f91a82deb0707257ac1005233e1b891c266e8fb6dc",
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(guesses)));

        assertTrue(lexicon.acceptsGuess("po\u0308yta\u0308"));
        assertTrue(lexicon.acceptsGuess("  TÄHTI  "));
        assertFalse(lexicon.acceptsGuess("poyta"));
        assertFalse(lexicon.acceptsGuess("enään"));
        assertFalse(lexicon.acceptsGuess("zzzzz"));
    }

    @Test
    void loadsManualEditsInFileOrderAtStartup(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("words.txt");
        Files.writeString(file, "KISSA\nTAKKA\n", UTF_8);
        assertEquals(List.of("KISSA", "TAKKA"), new FinnishLexicon(file.toString()).words());

        Files.writeString(file, "\uFEFFKISSA\njoulu\nTAKKA\n", UTF_8);
        FinnishLexicon edited = new FinnishLexicon(file.toString());
        assertEquals(List.of("KISSA", "JOULU", "TAKKA"), edited.words());
        assertTrue(edited.acceptsGuess("JOULU"));
    }

    @Test
    void rejectsABomInsideTheFile(@TempDir Path temp) throws IOException {
        Path file = temp.resolve("words.txt");
        Files.writeString(file, "KISSA\n\uFEFFTAKKA\n", UTF_8);
        IOException error = assertThrows(IOException.class, () -> new FinnishLexicon(file.toString()));
        assertTrue(error.getMessage().endsWith(":2"));
    }
}
