package fi.sanapeli.lexicon;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** The five-letter spelling policy shared by lexicon import and scoring. */
public final class FinnishWord {
    public static final int LENGTH = 5;

    private static final Pattern ALPHABET = Pattern.compile("[A-Za-zÅÄÖåäö]{" + LENGTH + "}");

    private FinnishWord() {
    }

    public static Optional<String> normalize(String input) {
        if (input == null) {
            return Optional.empty();
        }

        String normalized = Normalizer.normalize(input.strip(), Normalizer.Form.NFC);
        if (!ALPHABET.matcher(normalized).matches()) {
            return Optional.empty();
        }

        return Optional.of(normalized.toUpperCase(Locale.ROOT));
    }
}
