package fi.sanapeli.lexicon;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

@Component
public final class FinnishLexicon {
    private final List<String> words;
    private final Set<String> validGuesses;

    public FinnishLexicon(@Value("${SANAHETKI_WORD_LIST:${user.home}/.sanahetki/words.txt}") String filename)
            throws IOException {
        Path file = Path.of(filename).toAbsolutePath().normalize();
        initializeWordFile(file);
        List<String> entries = Files.readAllLines(file, UTF_8);
        List<String> normalized = new ArrayList<>(entries.size());
        for (int index = 0; index < entries.size(); index++) {
            String entry = entries.get(index);
            if (index == 0 && entry.startsWith("\uFEFF")) {
                entry = entry.substring(1);
            }
            var word = FinnishWord.normalize(entry);
            if (word.isEmpty()) {
                throw new IOException("Expected a five-letter word at " + file + ":" + (index + 1));
            }
            normalized.add(word.get());
        }
        words = List.copyOf(normalized);
        validGuesses = Set.copyOf(words);
        if (words.size() < 2 || validGuesses.size() != words.size()) {
            throw new IOException("Expected at least two words and no duplicates in " + file);
        }
    }

    private static synchronized void initializeWordFile(Path file) throws IOException {
        if (Files.exists(file)) return;
        Files.createDirectories(file.getParent());
        // Only one process can publish the shuffled file on first start.
        Path lockFile = file.resolveSibling(file.getFileName() + ".lock");
        try (var channel = FileChannel.open(lockFile, CREATE, WRITE); var lock = channel.lock()) {
            if (Files.exists(file)) return;
            var resource = new ClassPathResource("lexicon/valid-guesses.txt");
            var words = new ArrayList<>(resource.getContentAsString(UTF_8).lines().toList());
            Collections.shuffle(words, new SecureRandom());
            Path pending = Files.createTempFile(file.getParent(), "sanahetki-words-", ".tmp");
            try {
                Files.write(pending, words, UTF_8);
                Files.move(pending, file);
            } finally {
                Files.deleteIfExists(pending);
            }
        }
    }

    public boolean acceptsGuess(String guess) {
        return normalizeGuess(guess).isPresent();
    }

    public Optional<String> normalizeGuess(String guess) {
        return FinnishWord.normalize(guess).filter(validGuesses::contains);
    }

    public List<String> words() {
        return words;
    }
}
