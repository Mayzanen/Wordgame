package fi.sanapeli.game;

import fi.sanapeli.WordGameApplication;
import fi.sanapeli.lexicon.FinnishLexicon;
import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameApiIT {
    private static final String DAILY = "{\"mode\":\"DAILY\"}";
    private static final String TRAINING = "{\"mode\":\"TRAINING\"}";
    private static final String TEST_DATABASE_PREFIX = "sanahetki_it_";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final MutableClock CLOCK = new MutableClock();
    private static ConfigurableApplicationContext app;
    private static MongoTemplate mongo;
    private static HttpClient http;
    private static URI server;
    @TempDir
    private static Path wordListDirectory;

    @BeforeAll
    static void startServer() {
        String uri = System.getenv().getOrDefault("SANAHETKI_TEST_MONGODB_URI",
                "mongodb://127.0.0.1:27017/?serverSelectionTimeoutMS=5000");
        String database = TEST_DATABASE_PREFIX + UUID.randomUUID().toString().replace("-", "");
        var application = new SpringApplication(WordGameApplication.class);
        application.addInitializers(context -> ((GenericApplicationContext) context)
                .registerBean("testClock", Clock.class, () -> CLOCK, definition -> definition.setPrimary(true)));
        app = application.run("--spring.mongodb.uri=" + uri, "--spring.mongodb.database=" + database,
                "--server.address=127.0.0.1", "--server.port=0",
                "--SANAHETKI_WORD_LIST=" + wordListDirectory.resolve("words.txt"),
                "--SANAHETKI_PREVIOUS_COOKIE_NAME=__Host-previous-game");
        mongo = app.getBean(MongoTemplate.class);
        assertEquals(database, mongo.getDb().getName());
        int port = ((WebServerApplicationContext) app).getWebServer().getPort();
        server = URI.create("http://127.0.0.1:" + port);
        http = HttpClient.newHttpClient();
    }

    @AfterAll
    static void stopServer() {
        if (app != null) {
            try {
                if (mongo != null && mongo.getDb().getName().startsWith(TEST_DATABASE_PREFIX)) {
                    mongo.getDb().drop();
                }
            } finally {
                app.close();
            }
        }
        if (http != null) {
            http.close();
        }
    }

    @BeforeEach
    void reset() {
        CLOCK.now = Instant.parse("2030-01-15T12:00:00Z");
        mongo.getCollection("games").deleteMany(new Document());
        mongo.getCollection("training_games").deleteMany(new Document());
        mongo.getCollection("puzzles").deleteMany(new Document());
        mongo.getCollection("daily_cursor").deleteMany(new Document());
        mongo.getCollection("puzzles").insertOne(new Document("_id", "2030-01-15").append("answer", "TAKKA")
                .append("_class", "fi.sanapeli.daily.DailyGames$Puzzle"));
    }

    @Test
    void previousCookieResumesSavedProgressAndIsReissuedUnderTheCurrentName() {
        Reply started = start();
        String oldCookie = started.cookie().replace("__Host-sanahetki=", "__Host-previous-game=");
        Reply scored = send(started.path() + "/guesses", oldCookie, guess("KATTO", 0));
        assertEquals(200, scored.code());
        assertEquals(1, scored.body().get("revision").asInt());
        assertEquals("KATTO", scored.body().get("guesses").get(0).get("word").asString());
        assertEquals(scored.body(), send(started.path(), oldCookie, null).body());

        Reply resumed = send("/api/games", oldCookie, DAILY);
        assertEquals(200, resumed.code());
        assertEquals(scored.body(), resumed.body());
        assertEquals(started.cookie(), resumed.cookie());
        assertEquals(scored.body(), send(started.path(), resumed.cookie(), null).body());

        Reply other = start();
        assertEquals(404, send(started.path(), oldCookie + "; " + other.cookie(), null).code());
    }

    @Test
    void resumesProgressAndKeepsItPrivateToTheCookie() {
        Reply started = start();
        String setCookie = started.header("set-cookie");
        assertTrue(setCookie.startsWith("__Host-sanahetki="));
        assertTrue(setCookie.contains("; Secure") && setCookie.contains("; HttpOnly")
                && setCookie.contains("; SameSite=Lax") && setCookie.contains("; Path=/"));
        assertEquals("no-store", started.header("cache-control"));
        assertFalse(started.body().has("answer"));
        assertFalse(started.body().has("ownerKey"));
        // Check a daily game carrying the type metadata written by the previous release.
        mongo.getCollection("games").updateOne(new Document("_id", started.body().get("id").asString()),
                new Document("$set", new Document("_class", "fi.sanapeli.daily.DailyGames$Game")));

        assertEquals(400, send(started.path() + "/guesses", started.cookie(), "{\"word\":\"KATTO\"}").code());
        assertEquals(422, send(started.path() + "/guesses", started.cookie(), guess("ZZZZZ", 0)).code());
        Reply scored = send(started.path() + "/guesses", started.cookie(), guess("KATTO", 0));
        assertEquals(200, scored.code());
        assertEquals("[\"PRESENT\",\"EXACT\",\"PRESENT\",\"ABSENT\",\"ABSENT\"]",
                scored.body().get("guesses").get(0).get("tiles").toString());
        assertFalse(scored.body().has("answer"));

        Reply resumed = send("/api/games", started.cookie(), DAILY);
        assertEquals(200, resumed.code());
        assertEquals(scored.body(), resumed.body());
        assertEquals(resumed.body(), send(started.path(), started.cookie(), null).body());
        Reply stranger = start();
        assertNotEquals(started.path(), stranger.path());
        assertEquals(404, send(started.path(), stranger.cookie(), null).code());
        assertEquals(404, send(started.path() + "/guesses", stranger.cookie(), guess("KATTO", 1)).code());
        assertEquals(404, send(started.path(), null, null).code());
    }

    @Test
    void trainingStartsIndependentlyAndReplaysWithADifferentAnswer() {
        Reply training = send("/api/games", null, TRAINING);
        assertEquals(201, training.code());
        assertEquals("TRAINING", training.body().get("mode").asString());
        assertFalse(training.body().has("puzzleDate"));
        assertFalse(training.body().has("answer"));
        assertEquals(0, mongo.getCollection("games").countDocuments());
        assertEquals(training.body(), send(training.path(), training.cookie(), null).body());
        assertEquals(404, send(training.path(), null, null).code());
        assertEquals(404, send(training.path(), start().cookie(), null).code());
        assertEquals(422, send(training.path() + "/guesses", training.cookie(), guess("ZZZZZ", 0)).code());

        Reply daily = send("/api/games", training.cookie(), DAILY);
        assertEquals(201, daily.code());
        String trainingId = training.body().get("id").asString();
        String answer = trainingAnswer(training);
        assertTrue(app.getBean(FinnishLexicon.class).words().contains(answer));
        Reply won = send(training.path() + "/guesses", training.cookie(), guess(answer, 0));
        assertEquals(200, won.code());
        assertEquals("WON", won.body().get("status").asString());
        assertEquals(answer, won.body().get("answer").asString());
        assertEquals(409, send(training.path() + "/guesses", training.cookie(), guess(answer, 0)).code());
        assertEquals(daily.body(), send("/api/games", training.cookie(), DAILY).body());

        Reply replay = send("/api/games", training.cookie(), """
                {"mode":"TRAINING","previousGameId":"%s"}
                """.formatted(trainingId));
        assertEquals(201, replay.code());
        assertNotEquals(training.path(), replay.path());
        assertEquals(0, replay.body().get("revision").asInt());
        assertFalse(replay.body().has("answer"));
        assertNotEquals(answer, trainingAnswer(replay));
        assertEquals(won.body(), send(training.path(), training.cookie(), null).body());
    }

    @Test
    void anOpenTrainingRoundCrossesHelsinkiMidnightAndExpiresAfterOneDay() {
        CLOCK.now = Instant.parse("2030-01-15T21:59:59Z");
        Reply daily = start();
        Reply training = send("/api/games", daily.cookie(), TRAINING);
        assertEquals(201, training.code());
        Instant startedAt = CLOCK.now;

        CLOCK.now = startedAt.plusSeconds(1);
        assertEquals("EXPIRED", send(daily.path(), daily.cookie(), null).body().get("status").asString());
        String word = "KATTO".equals(trainingAnswer(training)) ? "KISSA" : "KATTO";
        Reply scored = send(training.path() + "/guesses", daily.cookie(), guess(word, 0));
        assertEquals(200, scored.code());
        assertEquals("OPEN", scored.body().get("status").asString());
        assertEquals(1, scored.body().get("revision").asInt());
        assertFalse(scored.body().has("answer"));

        CLOCK.now = startedAt.plus(Duration.ofDays(1));
        assertEquals(404, send(training.path(), daily.cookie(), null).code());
    }

    @Test
    void dailyCursorUsesTheFileOrderAndAdvancesOnCalendarDays() {
        Reply existing = start();
        assertEquals(200, send(existing.path() + "/guesses", existing.cookie(), guess("TAKKA", 0)).code());
        assertEquals(0, mongo.getCollection("daily_cursor").countDocuments());

        CLOCK.now = Instant.parse("2030-01-15T22:00:00Z");
        Reply first = start();
        assertFalse(first.body().has("answer"));
        List<String> words = app.getBean(FinnishLexicon.class).words();
        assertEquals(words.getFirst(), puzzleAnswer("2030-01-16"));
        assertCursor("2030-01-16", 0L);

        CLOCK.now = CLOCK.now.plus(Duration.ofDays(2));
        CompletableFuture<Reply> firstStart = request("/api/games", null, DAILY);
        CompletableFuture<Reply> secondStart = request("/api/games", null, DAILY);
        for (Reply started : List.of(firstStart.join(), secondStart.join())) {
            assertEquals(201, started.code());
            assertEquals("2030-01-18", started.body().get("puzzleDate").asString());
        }
        assertEquals(words.get(2), puzzleAnswer("2030-01-18"));
        assertCursor("2030-01-18", 2L);

        LocalDate wrappedDate = LocalDate.parse("2030-01-16").plusDays(words.size());
        CLOCK.now = wrappedDate.atTime(12, 0).toInstant(ZoneOffset.UTC);
        assertEquals(wrappedDate.toString(), start().body().get("puzzleDate").asString());
        assertEquals(words.getFirst(), puzzleAnswer(wrappedDate.toString()));
        assertCursor(wrappedDate.toString(), words.size());
        assertEquals("TAKKA", puzzleAnswer("2030-01-15"));
    }

    private static void assertCursor(String date, long index) {
        assertEquals(1, mongo.getCollection("daily_cursor").countDocuments());
        Document cursor = mongo.getCollection("daily_cursor").find().first();
        assertEquals(date, cursor.getString("puzzleDate"));
        assertEquals(index, cursor.getLong("wordIndex"));
        assertFalse(cursor.containsKey("words"));
    }

    private static String puzzleAnswer(String date) {
        return mongo.getCollection("puzzles").find(new Document("_id", date)).first().getString("answer");
    }

    private static String trainingAnswer(Reply training) {
        String id = training.body().get("id").asString();
        return mongo.getCollection("training_games").find(new Document("_id", id)).first().getString("trainingAnswer");
    }

    @Test
    void simultaneousSubmissionsAndAReplayConsumeOnlyOneAttempt() {
        Reply started = start();
        String endpoint = started.path() + "/guesses";
        String submitted = guess("KATTO", 0);
        CompletableFuture<Reply> first = request(endpoint, started.cookie(), submitted);
        CompletableFuture<Reply> second = request(endpoint, started.cookie(), submitted);
        assertEquals(List.of(200, 409), Stream.of(first.join().code(), second.join().code()).sorted().toList());
        assertEquals(409, send(endpoint, started.cookie(), submitted).code());

        Reply stored = send(started.path(), started.cookie(), null);
        assertEquals(1, stored.body().get("revision").asInt());
        assertEquals(1, stored.body().get("guesses").size());
    }

    @Test
    void unsupportedResponseFormatDoesNotCreateAGameOrIssueACookie() {
        CLOCK.now = CLOCK.instant().plus(Duration.ofDays(1));
        Reply rejected = request("/api/games", null, DAILY, "application/xml").join();

        assertEquals(406, rejected.code());
        assertTrue(rejected.response().headers().firstValue("set-cookie").isEmpty());
        assertEquals(0, mongo.getCollection("games").countDocuments());
        assertEquals(0, mongo.getCollection("puzzles").countDocuments(new Document("_id", "2030-01-16")));
        assertEquals(201, start().code());
    }

    @Test
    void unsupportedResponseFormatDoesNotConsumeAGuess() {
        Reply started = start();
        String endpoint = started.path() + "/guesses";
        String submitted = guess("KATTO", 0);

        assertEquals(406, request(endpoint, started.cookie(), submitted, "application/xml").join().code());
        assertUnchanged(started);
        assertEquals(200, send(endpoint, started.cookie(), submitted).code());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"word\":\"KATTO\",\"expectedRevision\":\"0\"}",
            "{\"word\":\"KATTO\",\"expectedRevision\":1,\"expectedRevision\":0}",
            "{\"word\":\"KATTO\",\"expectedRevision\":0.0}",
            "{\"word\":\"KATTO\",\"expectedRevision\":2147483648}"
    })
    void ambiguousRevisionsDoNotConsumeAGuess(String malformed) {
        Reply started = start();
        String endpoint = started.path() + "/guesses";

        assertEquals(400, send(endpoint, started.cookie(), malformed).code());
        assertUnchanged(started);
        assertEquals(200, send(endpoint, started.cookie(), guess("KATTO", 0)).code());
    }

    @ParameterizedTest
    @CsvSource({"2030-01-15T21:59:59Z, 2030-01-15, 2030-01-16", "2030-03-31T20:59:59Z, 2030-03-31, 2030-04-01"})
    void helsinkiMidnightClosesOldGameAndConcurrentStartsShareOneNewBoard(Instant before, String oldDate, String nextDate) {
        CLOCK.now = before;
        Reply old = start();
        assertEquals(oldDate, old.body().get("puzzleDate").asString());
        CLOCK.now = before.plusSeconds(1);

        Reply expired = send(old.path(), old.cookie(), null);
        assertEquals("EXPIRED", expired.body().get("status").asString());
        assertFalse(expired.body().has("answer"));
        assertEquals(409, send(old.path() + "/guesses", old.cookie(), guess("KATTO", 0)).code());

        CompletableFuture<Reply> first = request("/api/games", old.cookie(), DAILY);
        CompletableFuture<Reply> second = request("/api/games", old.cookie(), DAILY);
        Reply next = first.join();
        Reply same = second.join();
        assertEquals(List.of(200, 201), Stream.of(next.code(), same.code()).sorted().toList());
        assertEquals(nextDate, next.body().get("puzzleDate").asString());
        assertNotEquals(old.path(), next.path());
        assertEquals(next.body(), same.body());
    }

    @Test
    void revealsAnswerAndClosesCompletedGames() {
        Reply winner = start();
        Reply won = send(winner.path() + "/guesses", winner.cookie(), guess("TAKKA", 0));
        assertEquals("WON", won.body().get("status").asString());
        assertEquals("TAKKA", won.body().get("answer").asString());
        assertEquals(409, send(winner.path() + "/guesses", winner.cookie(), guess("KATTO", 1)).code());

        Reply loser = start();
        String[] words = {"KATTO", "KISSA", "KOIRA", "PÖYTÄ", "SILTA", "HALLA"};
        Reply lost = loser;
        for (int i = 0; i < words.length; i++) {
            lost = send(loser.path() + "/guesses", loser.cookie(), guess(words[i], i));
            assertEquals(200, lost.code());
            assertEquals(i == 5, lost.body().has("answer"));
        }
        assertEquals("LOST", lost.body().get("status").asString());
        assertEquals("TAKKA", lost.body().get("answer").asString());
    }

    @Test
    void staticAssetsDoNotUseTheReproducibleBuildTimestampForRevalidation() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(server.resolve("/daily-session.js"))
                .header("If-Modified-Since", "Wed, 01 Jan 2042 00:00:00 GMT").build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Last-Modified").isEmpty());
        assertEquals("no-cache", response.headers().firstValue("Cache-Control").orElseThrow());
        assertTrue(response.body().contains("startDailyGame"));
    }

    @Test
    void fingerprintedAssetsUseLongLivedImmutableCaching() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(server.resolve("/assets/cache-probe-test-a1b2c3.js")).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        String cache = response.headers().firstValue("Cache-Control").orElseThrow();
        assertTrue(cache.contains("max-age=31536000") && cache.contains("public") && cache.contains("immutable"));
    }

    private static Reply start() {
        Reply reply = send("/api/games", null, DAILY);
        assertEquals(201, reply.code(), reply.body()::toString);
        return reply;
    }

    private static void assertUnchanged(Reply started) {
        Reply saved = send(started.path(), started.cookie(), null);
        assertEquals(200, saved.code());
        assertEquals(started.body(), saved.body());
    }

    private static String guess(String word, int revision) {
        return "{\"word\":\"%s\",\"expectedRevision\":%d}".formatted(word, revision);
    }

    private static Reply send(String path, String cookie, String json) {
        return request(path, cookie, json).join();
    }

    private static CompletableFuture<Reply> request(String path, String cookie, String json) {
        return request(path, cookie, json, "application/json");
    }

    private static CompletableFuture<Reply> request(String path, String cookie, String json, String accept) {
        var request = HttpRequest.newBuilder(server.resolve(path)).timeout(Duration.ofSeconds(10));
        request.header("Accept", accept);
        if (cookie != null) {
            request.header("Cookie", cookie);
        }
        if (json != null) {
            request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json));
        }
        return http.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).thenApply(Reply::new);
    }

    private record Reply(HttpResponse<String> response) {
        int code() { return response.statusCode(); }
        String header(String name) { return response.headers().firstValue(name).orElseThrow(); }
        JsonNode body() { return JSON.readTree(response.body()); }
        String cookie() { return header("set-cookie").split(";", 2)[0]; }
        String path() { return "/api/games/" + body().get("id").asString(); }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant now = Instant.EPOCH;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(instant(), zone); }
        @Override public Instant instant() { return now; }
    }
}
