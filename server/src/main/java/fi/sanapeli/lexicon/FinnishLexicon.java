package fi.sanapeli.lexicon;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static java.nio.charset.StandardCharsets.UTF_8;

@Component
public final class FinnishLexicon {
    private final Set<String> validGuesses;
    private final List<String> answers;

    public FinnishLexicon() throws IOException {
        validGuesses = Set.copyOf(readWords("valid-guesses.txt"));
        answers = readWords("curated-answers.txt");

        if (Set.copyOf(answers).size() != answers.size() || !validGuesses.containsAll(answers)) {
            throw new IOException("Curated answers must be distinct and present in the guess list");
        }
    }

    public boolean acceptsGuess(String guess) {
        return normalizeGuess(guess).isPresent();
    }

    public Optional<String> normalizeGuess(String guess) {
        return FinnishWord.normalize(guess).filter(validGuesses::contains);
    }

    public List<String> answers() {
        return answers;
    }

    private static List<String> readWords(String filename) throws IOException {
        ClassPathResource resource = new ClassPathResource("lexicon/" + filename);
        List<String> words = resource.getContentAsString(UTF_8).lines().toList();
        if (words.isEmpty() || words.stream().anyMatch(word ->
                FinnishWord.normalize(word).filter(word::equals).isEmpty())) {
            throw new IOException("Expected canonical five-letter words in " + filename);
        }
        return words;
    }
}
