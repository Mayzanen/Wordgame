package fi.sanapeli.daily;

import com.fasterxml.jackson.annotation.JsonInclude;
import fi.sanapeli.lexicon.FinnishLexicon;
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
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.springframework.data.domain.Sort.Direction.ASC;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_CONTENT;

@Service
class DailyGames {
    static final Duration RETENTION = Duration.ofDays(180);
    private static final ZoneId HELSINKI = ZoneId.of("Europe/Helsinki");
    private static final int MAX_GUESSES = 6;

    private final MongoTemplate mongo;
    private final FinnishLexicon lexicon;
    private final Clock clock;

    DailyGames(MongoTemplate mongo, FinnishLexicon lexicon, Clock clock) {
        this.mongo = mongo;
        this.lexicon = lexicon;
        this.clock = clock;
    }

    @PostConstruct
    void createIndexes() {
        var indexes = mongo.indexOps(Game.class);
        indexes.createIndex(new Index().on("ownerKey", ASC).on("puzzleDate", ASC).unique());
        indexes.createIndex(new Index().on("expiresAt", ASC).expire(Duration.ZERO));
    }

    Started start(String ownerKey) {
        Instant now = clock.instant();
        String date = helsinkiDate(now);
        List<String> answers = lexicon.answers();
        String candidate = answers.get(ThreadLocalRandom.current().nextInt(answers.size()));
        Puzzle puzzle = mongo.findAndModify(query(where("id").is(date)),
                new Update().setOnInsert("answer", candidate), insertOrReturn(), Puzzle.class);

        String newId = UUID.randomUUID().toString();
        Game game = mongo.findAndModify(query(where("ownerKey").is(ownerKey).and("puzzleDate").is(date)),
                new Update().setOnInsert("id", newId)
                        .setOnInsert("status", Status.OPEN).setOnInsert("revision", 0)
                        .setOnInsert("guesses", List.of()).setOnInsert("expiresAt", now.plus(RETENTION)),
                insertOrReturn(), Game.class);
        return new Started(game.id().equals(newId), view(game, date, puzzle.answer()));
    }

    GameView get(String ownerKey, String id) {
        Instant now = clock.instant();
        Game game = requireGame(ownedGame(ownerKey, id, now));
        String answer = game.status() == Status.OPEN ? null : puzzleAnswer(game.puzzleDate());
        return view(game, helsinkiDate(now), answer);
    }

    GameView submit(String ownerKey, String id, String input, int expectedRevision) {
        Instant now = clock.instant();
        String date = helsinkiDate(now);
        Game game = requireGame(ownedGame(ownerKey, id, now));
        if (game.status() != Status.OPEN || !game.puzzleDate().equals(date)) {
            throw new ResponseStatusException(CONFLICT, "This daily game is closed");
        }
        if (game.revision() != expectedRevision) {
            throw staleRevision();
        }

        String word = lexicon.normalizeGuess(input)
                .orElseThrow(() -> new ResponseStatusException(UNPROCESSABLE_CONTENT, "Word is not in the guess list"));
        String answer = puzzleAnswer(date);
        Guess guess = new Guess(word, GuessScorer.score(answer, word));
        Status status = word.equals(answer) ? Status.WON
                : expectedRevision + 1 == MAX_GUESSES ? Status.LOST : Status.OPEN;

        // The revision predicate makes this append safe even when two requests scored the same snapshot.
        Query available = ownedGame(ownerKey, id, now).addCriteria(where("status").is(Status.OPEN)
                .and("puzzleDate").is(date).and("revision").is(expectedRevision));
        Game saved = mongo.findAndModify(available,
                new Update().push("guesses", guess).set("status", status).inc("revision", 1),
                FindAndModifyOptions.options().returnNew(true), Game.class);
        if (saved == null) {
            throw staleRevision();
        }
        return view(saved, date, answer);
    }

    private Game requireGame(Query query) {
        Game game = mongo.findOne(query, Game.class);
        if (game == null) {
            throw new ResponseStatusException(NOT_FOUND, "Game not found");
        }
        return game;
    }

    private String puzzleAnswer(String date) {
        Puzzle puzzle = mongo.findById(date, Puzzle.class);
        return Objects.requireNonNull(puzzle, "Missing puzzle for " + date).answer();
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
        Status status = game.status() == Status.OPEN && !game.puzzleDate().equals(today)
                ? Status.EXPIRED : game.status();
        return new GameView(game.id(), "DAILY", game.puzzleDate(), status, game.revision(), game.guesses(),
                status == Status.WON || status == Status.LOST ? answer : null);
    }

    enum Status { OPEN, WON, LOST, EXPIRED }

    @Document("puzzles")
    record Puzzle(@Id String id, String answer) {}

    @Document("games")
    record Game(@Id String id, String ownerKey, String puzzleDate, Status status, int revision,
                List<Guess> guesses, Instant expiresAt) {}

    record Guess(String word, List<Tile> tiles) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record GameView(String id, String mode, String puzzleDate, Status status, int revision,
                    List<Guess> guesses, String answer) {}

    record Started(boolean created, GameView game) {}
}
