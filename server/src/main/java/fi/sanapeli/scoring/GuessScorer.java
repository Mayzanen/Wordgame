package fi.sanapeli.scoring;

import fi.sanapeli.lexicon.FinnishWord;

import java.util.List;

public final class GuessScorer {
    private GuessScorer() {
    }

    /** Scores a guess against an answer. Dictionary membership is checked separately. */
    public static List<Tile> score(String answer, String guess) {
        String target = normalizedWord(answer, "Answer");
        String attempt = normalizedWord(guess, "Guess");
        Tile[] tiles = new Tile[FinnishWord.LENGTH];
        boolean[] consumed = new boolean[tiles.length];

        // Reserve exact matches before allocating any letters to misplaced matches.
        for (int i = 0; i < tiles.length; i++) {
            if (target.charAt(i) == attempt.charAt(i)) {
                tiles[i] = Tile.EXACT;
                consumed[i] = true;
            }
        }

        for (int i = 0; i < tiles.length; i++) {
            if (tiles[i] == Tile.EXACT) {
                continue;
            }

            char letter = attempt.charAt(i);
            tiles[i] = Tile.ABSENT;
            for (int j = 0; j < consumed.length; j++) {
                if (!consumed[j] && target.charAt(j) == letter) {
                    consumed[j] = true;
                    tiles[i] = Tile.PRESENT;
                    break;
                }
            }
        }

        return List.of(tiles);
    }

    private static String normalizedWord(String value, String label) {
        return FinnishWord.normalize(value)
                .orElseThrow(() -> new IllegalArgumentException(label + " must contain five supported letters"));
    }
}
