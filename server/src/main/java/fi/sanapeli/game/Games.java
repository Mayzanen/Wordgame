package fi.sanapeli.game;

import com.fasterxml.jackson.annotation.JsonInclude;
import fi.sanapeli.lexicon.FinnishLexicon;
import fi.sanapeli.lexicon.FinnishWord;
import fi.sanapeli.scoring.GuessScorer;
import fi.sanapeli.scoring.Tile;
import jakarta.annotation.PostConstruct;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntUnaryOperator;

import static org.springframework.data.domain.Sort.Direction.ASC;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;

@Service
class Games {
    static final Duration RETENTION = Duration.ofDays(180);
    private static final Duration TRAINING_RETENTION = Duration.ofDays(1);
    private static final String DAILY_GAMES = "games";
    private static final String TRAINING_GAMES = "training_games";
    private static final String DAILY_CURSOR = "current";
    private static final ZoneId HELSINKI = ZoneId.of("Europe/Helsinki");
    private static final int MAX_GUESSES = 6;

    private final MongoTemplate mongo;
    private final FinnishLexicon lexicon;
    private final Clock clock;

    Games(MongoTemplate mongo, FinnishLexicon lexicon, Clock clock) {
        this.mongo = mongo;
        this.lexicon = lexicon;
        this.clock = clock;
    }

    @PostConstruct
    void createIndexes() {
        var indexes = mongo.indexOps(DAILY_GAMES);
        indexes.createIndex(new Index().on("ownerKey", ASC).on("puzzleDate", ASC).unique());
        indexes.createIndex(new Index().on("expiresAt", ASC).expire(Duration.ZERO));
        mongo.indexOps(TRAINING_GAMES).createIndex(new Index().on("expiresAt", ASC).expire(Duration.ZERO));
    }

    Started startDaily(String ownerKey) {
        Instant now = clock.instant();
        LocalDate today = LocalDate.ofInstant(now, HELSINKI);
        String date = today.toString();
        Puzzle puzzle = dailyPuzzle(today);

        String newId = UUID.randomUUID().toString();
        Game game = mongo.findAndModify(query(where("ownerKey").is(ownerKey).and("puzzleDate").is(date)),
                new Update().setOnInsert("id", newId)
                        .setOnInsert("status", Status.OPEN).setOnInsert("revision", 0)
                        .setOnInsert("guesses", List.of()).setOnInsert("expiresAt", now.plus(RETENTION)),
                insertOrReturn(), Game.class);
        return new Started(game.id().equals(newId), view(game, date, puzzle.answer()));
    }

    private Puzzle dailyPuzzle(LocalDate date) {
        String id = date.toString();
        Puzzle saved = mongo.findById(id, Puzzle.class);
        if (saved != null) {
            return saved;
        }

        List<String> words = lexicon.words();
        String answer = words.get(Math.floorMod(wordIndex(date), words.size()));
        return mongo.findAndModify(query(where("id").is(id)),
                new Update().setOnInsert("answer", answer), insertOrReturn(), Puzzle.class);
    }

    private long wordIndex(LocalDate date) {
        String today = date.toString();
        while (true) {
            DailyCursor cursor = mongo.findById(DAILY_CURSOR, DailyCursor.class);
            if (cursor == null) {
                cursor = mongo.findAndModify(query(where("id").is(DAILY_CURSOR)),
                        new Update().setOnInsert("puzzleDate", today).setOnInsert("wordIndex", 0L),
                        insertOrReturn(), DailyCursor.class);
            }
            long days = ChronoUnit.DAYS.between(LocalDate.parse(cursor.puzzleDate()), date);
            if (days <= 0) {
                // A request from before midnight can finish after the cursor has advanced.
                return cursor.wordIndex() + days;
            }
            DailyCursor advanced = mongo.findAndModify(
                    query(where("id").is(DAILY_CURSOR).and("puzzleDate").is(cursor.puzzleDate())),
                    new Update().set("puzzleDate", today).inc("wordIndex", days),
                    FindAndModifyOptions.options().returnNew(true), DailyCursor.class);
            if (advanced != null) {
                return advanced.wordIndex();
            }
        }
    }

    Started startTraining(String ownerKey, String previousGameId) {
        Instant now = clock.instant();
        Game previous = previousGameId == null ? null
                : mongo.findOne(ownedGame(ownerKey, previousGameId, now), Game.class, TRAINING_GAMES);
        String answer = chooseTrainingAnswer(lexicon.words(), previous == null ? null : previous.trainingAnswer(),
                ThreadLocalRandom.current()::nextInt);
        Game created = mongo.insert(new Game(UUID.randomUUID().toString(), ownerKey, null, Status.OPEN, 0,
                List.of(), now.plus(TRAINING_RETENTION), answer), TRAINING_GAMES);
        return new Started(true, view(created, helsinkiDate(now), null));
    }

    static String chooseTrainingAnswer(List<String> words, String previousAnswer, IntUnaryOperator nextIndex) {
        int excluded = previousAnswer == null ? -1 : words.indexOf(previousAnswer);
        int selected = nextIndex.applyAsInt(words.size() - (excluded < 0 ? 0 : 1));
        if (excluded >= 0 && selected >= excluded) {
            selected++;
        }
        return words.get(selected);
    }

    GameView get(String ownerKey, String id) {
        Instant now = clock.instant();
        Game game = requireGame(ownedGame(ownerKey, id, now));
        String answer = game.status() == Status.OPEN ? null : answerFor(game);
        return view(game, helsinkiDate(now), answer);
    }

    GameView submit(String ownerKey, String id, String input, int expectedRevision) {
        Instant now = clock.instant();
        String date = helsinkiDate(now);
        Game game = requireGame(ownedGame(ownerKey, id, now));
        if (game.status() != Status.OPEN || pastDailyPuzzle(game, date)) {
            throw new ResponseStatusException(CONFLICT, "This game is closed");
        }
        if (game.revision() != expectedRevision) {
            throw staleRevision();
        }

        String answer = answerFor(game);
        // A saved answer remains playable after a newer import removes it.
        String word = lexicon.normalizeGuess(input).or(() -> FinnishWord.normalize(input).filter(answer::equals))
                .orElseThrow(() -> new ResponseStatusException(UNPROCESSABLE_CONTENT, "Word is not in the guess list"));
        Guess guess = new Guess(word, GuessScorer.score(answer, word));
        Status status = word.equals(answer) ? Status.WON
                : expectedRevision + 1 == MAX_GUESSES ? Status.LOST : Status.OPEN;

        // The revision predicate makes this append safe even when two requests scored the same snapshot.
        Query available = ownedGame(ownerKey, id, now).addCriteria(where("status").is(Status.OPEN)
                .and("revision").is(expectedRevision));
        String collection = game.isTraining() ? TRAINING_GAMES : DAILY_GAMES;
        Game saved = mongo.findAndModify(available,
                new Update().push("guesses", guess).set("status", status).inc("revision", 1),
                FindAndModifyOptions.options().returnNew(true), Game.class, collection);
        if (saved == null) {
            throw staleRevision();
        }
        return view(saved, date, answer);
    }

    private Game requireGame(Query query) {
        Game game = mongo.findOne(query, Game.class);
        if (game == null) {
            game = mongo.findOne(query, Game.class, TRAINING_GAMES);
        }
        if (game == null) {
            throw new ResponseStatusException(NOT_FOUND, "Game not found");
        }
        return game;
    }

    private String answerFor(Game game) {
        if (game.isTraining()) {
            return game.trainingAnswer();
        }
        Puzzle puzzle = mongo.findById(game.puzzleDate(), Puzzle.class);
        return Objects.requireNonNull(puzzle, "Missing puzzle for " + game.puzzleDate()).answer();
    }

    private static Query ownedGame(String ownerKey, String id, Instant now) {
        return query(where("id").is(id).and("ownerKey").is(ownerKey).and("expiresAt").gt(now));
    }

    private static FindAndModifyOptions insertOrReturn() {
        return FindAndModifyOptions.options().upsert(true).returnNew(true);
    }

    private static ResponseStatusException staleRevision() {
        return new ResponseStatusException(CONFLICT, "Game changed. Reload it before retrying");
    }

    private static String helsinkiDate(Instant instant) {
        return LocalDate.ofInstant(instant, HELSINKI).toString();
    }

    private static GameView view(Game game, String today, String answer) {
        Status status = game.status() == Status.OPEN && pastDailyPuzzle(game, today)
                ? Status.EXPIRED : game.status();
        return new GameView(game.id(), game.isTraining() ? Mode.TRAINING : Mode.DAILY,
                game.puzzleDate(), status, game.revision(), game.guesses(),
                status == Status.WON || status == Status.LOST ? answer : null);
    }

    private static boolean pastDailyPuzzle(Game game, String today) {
        return !game.isTraining() && !game.puzzleDate().equals(today);
    }

    enum Mode { DAILY, TRAINING }

    enum Status { OPEN, WON, LOST, EXPIRED }

    @Document("puzzles")
    record Puzzle(@Id String id, String answer) {}

    @Document("daily_cursor")
    record DailyCursor(@Id String id, String puzzleDate, long wordIndex) {}

    @Document(DAILY_GAMES)
    record Game(@Id String id, String ownerKey, String puzzleDate, Status status, int revision,
                List<Guess> guesses, Instant expiresAt, String trainingAnswer) {
        boolean isTraining() { return trainingAnswer != null; }
    }

    record Guess(String word, List<Tile> tiles) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GameView(String id, Mode mode, String puzzleDate, Status status, int revision,
                    List<Guess> guesses, String answer) {}

    record Started(boolean created, GameView game) {}
}
