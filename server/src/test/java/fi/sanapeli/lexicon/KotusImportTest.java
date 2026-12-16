package fi.sanapeli.lexicon;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class KotusImportTest {
    private static final String HEADER = "Hakusana\tHomonymia\tSanaluokka\tTaivutustiedot\n";
    private static final String SAMPLE = HEADER + "katto\t\tsubstantiivi\t1*C\n";

    @TempDir
    Path directory;

    @Test
    void importsSortedDistinctCanonicalHeadwordsAndSkipsWrongSpellings() throws IOException {
        String source = "\uFEFF" + HEADER
                + "takka\t1\tsubstantiivi\t9*A\n"
                + "takka\t2\tsubstantiivi\t9*A\n"
                + "po\u0308yta\u0308\t\tsubstantiivi\t10*F\n"
                + "åäöaa\t\tsubstantiivi\t\n"
                + "enään\t\tadverbi\t100\n"
                + "4H-kerho\t\tsubstantiivi\t\n"
                + "a bcd\t\tpartikkeli\t99\n"
                + "koti\t\tsubstantiivi\t5\n";

        assertEquals(List.of("PÖYTÄ", "TAKKA", "ÅÄÖAA"), List.copyOf(KotusImport.readWords(reader(source))));
    }

    @Test
    void rejectsTheWrongInputFormat() {
        assertThrows(IOException.class, () -> KotusImport.readWords(reader("<html>Unavailable</html>")));
        assertThrows(IOException.class, () -> KotusImport.readWords(reader(HEADER + "katto\n")));
        assertThrows(IOException.class, () -> KotusImport.readWords(reader(HEADER)));
    }

    @Test
    void rejectsReplacingTheSourceThroughTheSamePathOrAnAlias() throws IOException {
        Path source = Files.writeString(directory.resolve("kotus.txt"), SAMPLE);
        Path subdirectory = Files.createDirectory(directory.resolve("subdirectory"));
        Path alias = subdirectory.resolve("..").resolve("kotus.txt");

        assertThrows(IOException.class, () -> KotusImport.importWords(source, source));
        assertThrows(IOException.class, () -> KotusImport.importWords(source, alias));
        assertEquals(SAMPLE, Files.readString(source));
        assertEquals(SAMPLE, Files.readString(alias));
    }

    @Test
    void replacesAnExistingDestinationWithTheCompleteImport() throws IOException {
        Path source = Files.writeString(directory.resolve("kotus.txt"), SAMPLE);
        Path output = Files.writeString(directory.resolve("guesses.txt"), "previous output\n");

        assertEquals(1, KotusImport.importWords(source, output));
        assertEquals("KATTO\n", Files.readString(output));
        assertEquals(SAMPLE, Files.readString(source));
    }

    @Test
    void malformedSourceLeavesTheExistingDestinationIntact() throws IOException {
        Path source = Files.writeString(directory.resolve("kotus.txt"), SAMPLE + "truncated record\n");
        Path output = Files.writeString(directory.resolve("guesses.txt"), "previous output\n");

        assertThrows(IOException.class, () -> KotusImport.importWords(source, output));
        assertEquals("previous output\n", Files.readString(output));
    }

    private static BufferedReader reader(String source) {
        return new BufferedReader(new StringReader(source));
    }
}
