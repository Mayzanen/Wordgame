package fi.sanapeli.lexicon;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.SortedSet;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

/** Offline importer for the Kotus 2024 UTF-8 headword TSV. */
public final class KotusImport {
    private static final String HEADER = "Hakusana\tHomonymia\tSanaluokka\tTaivutustiedot";

    private KotusImport() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 2) {
            throw new IllegalArgumentException("Usage: KotusImport <kotus-source.txt> <valid-guesses.txt>");
        }

        int count = importWords(Path.of(args[0]), Path.of(args[1]));
        System.out.printf("Imported %d distinct five-letter guesses.%n", count);
    }

    static int importWords(Path input, Path output) throws IOException {
        Path destination = output.toAbsolutePath();
        if (Files.exists(destination) && Files.isSameFile(input, destination)) {
            throw new IOException("Kotus source and generated destination must be different files");
        }

        SortedSet<String> words;
        try (BufferedReader source = Files.newBufferedReader(input, UTF_8)) {
            words = readWords(source);
        }

        Path temp = Files.createTempFile(destination.getParent(), ".kotus-", ".tmp");
        try {
            Files.writeString(temp, String.join("\n", words) + "\n", UTF_8);
            try {
                Files.move(temp, destination, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, destination, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
        return words.size();
    }

    static SortedSet<String> readWords(BufferedReader source) throws IOException {
        String header = source.readLine();
        if (!HEADER.equals(header) && !("\uFEFF" + HEADER).equals(header)) {
            throw new IOException("Expected the Kotus headword TSV header");
        }

        SortedSet<String> words = new TreeSet<>();
        int lineNumber = 1;
        String line;
        while ((line = source.readLine()) != null) {
            lineNumber++;
            if (line.isBlank()) {
                continue;
            }

            String[] fields = line.split("\t", -1);
            if (fields.length != 4) {
                throw new IOException("Expected four columns on line " + lineNumber);
            }

            // Kotus uses code 100 for headwords listed as incorrect spellings.
            if (!fields[3].strip().equals("100")) {
                FinnishWord.normalize(fields[0]).ifPresent(words::add);
            }
        }

        if (words.isEmpty()) {
            throw new IOException("The Kotus source contained no eligible headwords");
        }
        return words;
    }
}
