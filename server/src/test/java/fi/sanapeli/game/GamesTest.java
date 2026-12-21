package fi.sanapeli.game;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GamesTest {
    @Test
    void redrawExcludesEitherPreviousAnswerWithTwoWords() {
        List<String> words = List.of("KATTO", "KISSA");
        for (String previous : words) {
            String answer = Games.chooseTrainingAnswer(words, previous, bound -> {
                assertEquals(1, bound);
                return 0;
            });
            assertEquals(words.get(1 - words.indexOf(previous)), answer);
        }
    }
}
