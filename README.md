# Sanahetki

Sanahetki is a Finnish five-letter guessing game inspired by [Sanuli](https://sanuli.fi/). The React and TypeScript frontend connects to a Java 21 / Spring Boot backend that serves a shared daily puzzle, saves anonymous progress in MongoDB, and scores guesses using the bundled Finnish lexicon.

## Play locally

Start MongoDB with `docker compose up -d mongo` from the project root. Start the API with `./mvnw spring-boot:run` from `server/` (`.\mvnw.cmd spring-boot:run` in PowerShell). In another terminal, with Node.js 24 or newer:

```text
cd web
npm ci
npm run dev
```

Open `http://localhost:5173`. Vite proxies `/api` and `/daily-session.js` to Spring on port 8080, so the browser uses the same origin for both. Set `SANAHETKI_API_ORIGIN` before starting Vite to use a different local API URL.

Type on the focused board or tap the on-screen keys to fill one tile at a time. Backspace removes the last letter, and Enter or **Arvaa** submits five letters. The board does not accept pasted guesses.

For a single deployable artifact, run `npm run build` in `web/`, then `./mvnw -Prelease clean package` in `server/` (`.\mvnw.cmd -Prelease clean package` on Windows). The release profile requires the built frontend. The resulting JAR serves the UI and API together on port 8080. Use HTTPS for a deployed instance.

## Verification

Run the backend unit tests from `server/` using the Maven Wrapper and a Java 21 JDK.

```powershell
cd server
.\mvnw.cmd verify
```

If PowerShell cannot find Java and the workspace-local JDK and Maven cache are present in `.local/`, run these commands from `server/` to use them:

```powershell
$env:JAVA_HOME = (Resolve-Path '..\.local\jdk-21.0.13.1+2').Path
$env:MAVEN_USER_HOME = (Resolve-Path '..\.local').Path
.\mvnw.cmd -o "-Dmaven.repo.local=$env:MAVEN_USER_HOME\m2" verify
```

These settings apply to the current PowerShell session. On a fresh checkout, use an installed Java 21 JDK and the regular `verify` command above.

On Linux or macOS, run `sh ./mvnw verify` from `server/`. The build packages the application as `target/word-game-server-0.1.0-SNAPSHOT.jar`.

With MongoDB and the API running, run `npx playwright install chromium` once and `npm run test:e2e` from `web/`. Playwright starts its own Vite server, exercises the real API, and uses controlled browser fixtures for scoring announcements and midnight rollover. Set `SANAHETKI_E2E_URL` to test an already running packaged app instead. Each test uses a fresh browser session.

## Daily puzzle API

Start the local MongoDB service from the project root with `docker compose up -d mongo`. Then run `./mvnw spring-boot:run` from `server/` (`.\mvnw.cmd spring-boot:run` in PowerShell). This serves the API at `http://localhost:8080`. Set `SANAHETKI_MONGODB_URI` to use another database.

| Request | Result |
| --- | --- |
| `POST /api/games` with `{"mode":"DAILY"}` | `201` starts a board. Repeating the request with the same cookie returns the saved board with `200`. |
| `GET /api/games/{id}` | `200` reads the saved board. Missing or inaccessible games return `404`. |
| `POST /api/games/{id}/guesses` with `{"word":"KATTO","expectedRevision":0}` | `200` returns the updated board. Invalid words return `422`. A stale revision or closed game returns `409`. |

Use `Content-Type: application/json` for POST requests and accept `application/json` responses. A board contains `id`, `mode`, `puzzleDate`, `status`, `revision`, and `guesses`. Submitted rows contain `word` and five `tiles`. Only won or lost boards include `answer`. Send the revision from the last board response as a JSON integer. After a conflict or timeout, read the saved board before retrying.

Browser clients should start and resume through the same-origin `startDailyGame()` helper. It uses [Web Locks](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API) on HTTPS or localhost to let the first tab establish the anonymous cookie before other tabs open the board. API clients that call the endpoint directly should complete the first start request and retain its cookie before sending additional starts.

```js
import { startDailyGame } from "/daily-session.js";

const board = await startDailyGame();
```

The daily date changes at midnight in `Europe/Helsinki`. An unfinished board from an earlier date is read-only and reports `EXPIRED`. MongoDB retains game records for 180 days. The browser cookie is scoped to the site and marked `Secure`, `HttpOnly`, and `SameSite=Lax`. Serve the API over HTTPS away from localhost.

When upgrading an installation with saved games, set `SANAHETKI_MONGODB_URI` to the previous database URI, including its database name, and `SANAHETKI_PREVIOUS_COOKIE_NAME` to the previous `__Host-` cookie name. On the same origin, starting or resuming a game migrates its existing token to the Sanahetki cookie. Fresh installations can leave the previous cookie setting unset.

With MongoDB running, use `./mvnw -Pmongo-it verify` (or `.\mvnw.cmd -Pmongo-it verify`) from `server/` to run the HTTP and MongoDB integration tests. They use a temporary database. Set `SANAHETKI_TEST_MONGODB_URI` to point them at a different test instance.

## Finnish word lists

`server/src/main/resources/lexicon/valid-guesses.txt` is a generated list of 3,358 distinct five-letter headwords. `curated-answers.txt` is a handpicked subset of 41 familiar words. The backend loads both from its own resources and checks that every answer is a valid guess. Gameplay and tests use the bundled lists without downloading the source.

Source: *Nykysuomen sanalista 2024*, Kotimaisten kielten keskus (Kotus), UTF-8 release updated 11 April 2025, [dataset and attribution](https://kotus.fi/sanakirjat/kielitoimiston-sanakirja/nykysuomen-sana-aineistot/nykysuomen-sanalista/), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). The import keeps only headwords with five letters from `A–Z`, `Å`, `Ä`, and `Ö` after NFC normalization. It excludes entries with spelling code `100`, uppercases the remaining words, removes duplicates, and sorts by Unicode code point. It also discards the original metadata columns. The source contains no eligible five-letter `Å` entries after filtering. The engine still supports `Å` as a distinct letter, with synthetic fixtures covering it in the tests.

To regenerate the bundled guesses, download the [official Kotus TXT](https://kaino.kotus.fi/lataa/nykysuomensanalista2024.txt). The source used here has SHA-256 `bfa3d6a630fdff100d7765ee057f55f9b5b0c25045dbdfa809d3e4d1b4473cb3`. After running `verify`, run the importer from `server/` with the path to the downloaded file:

```text
java -cp target/classes fi.sanapeli.lexicon.KotusImport /path/to/nykysuomensanalista2024.txt src/main/resources/lexicon/valid-guesses.txt
```

If you set only `JAVA_HOME` in PowerShell, invoke the JDK's executable directly:

```powershell
& "$env:JAVA_HOME\bin\java.exe" -cp target/classes fi.sanapeli.lexicon.KotusImport ..\.local\nykysuomensanalista2024.txt src/main/resources/lexicon/valid-guesses.txt
```

Run `verify` again. The tests pin the expected list sizes and the SHA-256 of the bundled guesses. Update those expectations and the attribution when deliberately refreshing the dataset.
