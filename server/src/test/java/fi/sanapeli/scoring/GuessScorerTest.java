package fi.sanapeli.scoring;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static fi.sanapeli.scoring.Tile.ABSENT;
import static fi.sanapeli.scoring.Tile.EXACT;
import static fi.sanapeli.scoring.Tile.PRESENT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GuessScorerTest {
    @Test
    void consumesMisplacedDuplicatesFromLeftToRight() {
        assertEquals(List.of(PRESENT, EXACT, PRESENT, ABSENT, ABSENT), GuessScorer.score("TAKKA", "KATTO"));
    }

    @Test
    void exactMatchReservesTheOnlyCopyEvenWhenItComesLater() {
        assertEquals(List.of(EXACT, ABSENT, EXACT, EXACT, EXACT), GuessScorer.score("KISSA", "KASSA"));
    }

    @Test
    void multipleAvailableCopiesCanAllBeMarkedPresent() {
        assertEquals(List.of(PRESENT, PRESENT, PRESENT, PRESENT, ABSENT), GuessScorer.score("AATTO", "TTAAS"));
    }

    @Test
    void scoresRepeatedLettersWithDiaereses() {
        assertEquals(List.of(PRESENT, EXACT, PRESENT, PRESENT, ABSENT), GuessScorer.score("ÄÄNET", "NÄÄTÄ"));
        assertEquals(List.of(EXACT, EXACT, ABSENT, ABSENT, ABSENT), GuessScorer.score("PÖYTÄ", "PÖLLÖ"));
    }

    @Test
    void ringAboveUsesTheSameDuplicateRules() {
        assertEquals(List.of(PRESENT, PRESENT, EXACT, PRESENT, ABSENT), GuessScorer.score("ÅÄÖAA", "AÅÖÄÅ"));
    }

    @Test
    void composedAndDecomposedFinnishLettersScoreIdentically() {
        assertEquals(List.of(EXACT, EXACT, EXACT, EXACT, EXACT),
                GuessScorer.score("ÅÄÖUS", " a\u030Aa\u0308o\u0308us "));
    }

    @Test
    void preservesDiacriticsWhenComparingLetters() {
        assertEquals(List.of(ABSENT, ABSENT, ABSENT, EXACT, EXACT), GuessScorer.score("ÅÄÖUS", "AAOUS"));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"aßaa", "KOIR", "KOIRAT", "K-OIR", "K0IRA", "ÉTANA"})
    void rejectsMalformedAnswersAndGuesses(String invalid) {
        assertThrows(IllegalArgumentException.class, () -> GuessScorer.score("KOIRA", invalid));
        assertThrows(IllegalArgumentException.class, () -> GuessScorer.score(invalid, "KOIRA"));
    }
}
