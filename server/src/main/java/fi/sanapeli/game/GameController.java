package fi.sanapeli.game;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.WebUtils;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;
import static org.springframework.http.MediaType.APPLICATION_JSON_VALUE;

@RestController
@RequestMapping(path = "/api/games", produces = APPLICATION_JSON_VALUE)
class GameController {
    private static final String COOKIE = "__Host-sanahetki";
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Games games;
    private final String previousCookieName;

    GameController(Games games, @Value("${SANAHETKI_PREVIOUS_COOKIE_NAME:}") String previousCookieName) {
        if (!previousCookieName.isEmpty() && !previousCookieName.matches("__Host-[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("The previous session cookie must have a valid __Host- name");
        }
        this.games = games;
        this.previousCookieName = previousCookieName;
    }

    @ModelAttribute
    void disableCaching(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
    }

    @PostMapping(consumes = APPLICATION_JSON_VALUE)
    ResponseEntity<Games.GameView> start(HttpServletRequest http, @RequestBody StartRequest request) {
        String cookie = sessionToken(http);
        String token = validToken(cookie) ? cookie : newToken();
        String owner = ownerKey(token);
        Games.Started started = switch (request.mode()) {
            case "DAILY" -> games.startDaily(owner);
            case "TRAINING" -> games.startTraining(owner, request.previousGameId());
            case null, default -> throw new ResponseStatusException(BAD_REQUEST, "Mode must be DAILY or TRAINING");
        };
        ResponseCookie identity = ResponseCookie.from(COOKIE, token).path("/").httpOnly(true)
                .secure(true).sameSite("Lax").maxAge(Games.RETENTION).build();

        var response = started.created()
                ? ResponseEntity.created(URI.create("/api/games/" + started.game().id())) : ResponseEntity.ok();
        return response.header(HttpHeaders.SET_COOKIE, identity.toString()).body(started.game());
    }

    @GetMapping("/{id}")
    Games.GameView get(HttpServletRequest http, @PathVariable String id) {
        return games.get(ownerKey(sessionToken(http)), id);
    }

    @PostMapping(path = "/{id}/guesses", consumes = APPLICATION_JSON_VALUE)
    Games.GameView guess(HttpServletRequest http, @PathVariable String id,
                               @RequestBody GuessRequest request) {
        JsonNode revision = request.expectedRevision();
        if (revision == null || !revision.isInt() || revision.intValue() < 0) {
            throw new ResponseStatusException(BAD_REQUEST, "Expected a non-negative revision");
        }
        return games.submit(ownerKey(sessionToken(http)), id, request.word(), revision.intValue());
    }

    private String sessionToken(HttpServletRequest http) {
        var cookie = WebUtils.getCookie(http, COOKIE);
        if (cookie == null && !previousCookieName.isEmpty()) {
            cookie = WebUtils.getCookie(http, previousCookieName);
        }
        return cookie == null ? null : cookie.getValue();
    }

    private static String ownerKey(String token) {
        if (!validToken(token)) {
            throw new ResponseStatusException(NOT_FOUND, "Game not found");
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The Java runtime must support SHA-256", e);
        }
    }

    private static boolean validToken(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    record StartRequest(String mode, String previousGameId) {}

    record GuessRequest(String word, JsonNode expectedRevision) {}
}
