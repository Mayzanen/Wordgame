# Sanahetki

Sanahetki is a Finnish five-letter guessing game inspired by [Sanuli](https://sanuli.fi/). The React and TypeScript frontend connects to a Java 21 / Spring Boot backend that serves a shared daily puzzle and unlimited training rounds, saves anonymous progress in MongoDB, and scores guesses using the bundled Finnish lexicon.

## Run with Docker

With Docker Desktop running, start the app and MongoDB from the repository root:

```sh
docker compose up --build
```

Open [http://localhost:8080](http://localhost:8080) once Spring has started. The image builds React and Java inside Docker. Compose keeps MongoDB and the editable word file in separate volumes. Use `docker compose down` to stop both containers while keeping their data. Set `SANAHETKI_PORT` to change the host port for the app. MongoDB is also available on loopback for local development and tests. Set `SANAHETKI_MONGO_PORT` if port 27017 is in use.

The app's word file lives at `/data/words.txt` inside the container. To edit it for a special day:

```sh
docker compose cp app:/data/words.txt ./words.txt
# Edit words.txt and save it as UTF-8.
docker compose cp ./words.txt app:/root/sanahetki-words.txt
docker compose exec -T --user 0 app sh -c 'install -o 10001 -g 10001 -m 600 /root/sanahetki-words.txt /data/.words.txt.next && mv /data/.words.txt.next /data/words.txt && rm /root/sanahetki-words.txt'
docker compose restart app
```

The import gives the file to the app user with owner-only permissions before replacing the active list. To keep the order from a previous local setup, use its `~/.sanahetki/words.txt` in the same import steps before opening the daily puzzle in Docker. See [Daily word order](#daily-word-order) for choosing the line for a particular date.

## Develop locally

Start MongoDB with `docker compose up -d mongo` from the project root. Start the API with `./mvnw spring-boot:run` from `server/` (`.\mvnw.cmd spring-boot:run` in PowerShell). In another terminal, with Node.js 24 or newer:

```text
cd web
npm ci
npm run dev
```

Open `http://localhost:5173`. Vite proxies `/api` and `/daily-session.js` to Spring on port 8080, so the browser uses the same origin for both. Set `SANAHETKI_API_ORIGIN` before starting Vite to use a different local API URL.

Type on the board or tap the on-screen keys to fill one tile at a time. Clicking blank space returns focus to the board. Backspace removes the last letter, and Enter or **Arvaa** submits five letters. The board does not accept pasted guesses. The rules open automatically on the first visit and can be reopened from **Peliohjeet** in the header.

Choose **Harjoittelu** to practice with any of the 3,358 imported words. The current training round resumes in the same tab for up to 24 hours. After a round ends, choose **Uusi harjoitus** for another puzzle with a different word. Switch back to **Päivän sana** to resume the daily board.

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

If the test app uses a customized word list, set `SANAHETKI_E2E_WORD_LIST` to the path of a local copy of its active list. For Docker, export it with `docker compose cp app:/data/words.txt ./words.txt` and use the absolute path to the exported file.

## Game API

The Docker app and the local Spring server both serve the API on port 8080 by default. Set `SANAHETKI_MONGODB_URI` to use another database.

| Request | Result |
| --- | --- |
| `POST /api/games` with `{"mode":"DAILY"}` | `201` starts a board. Repeating the request with the same cookie returns the saved board with `200`. |
| `POST /api/games` with `{"mode":"TRAINING"}` | `201` starts a fresh training board. Include an owned `previousGameId` to avoid its answer. |
| `GET /api/games/{id}` | `200` reads the saved board. Missing or inaccessible games return `404`. |
| `POST /api/games/{id}/guesses` with `{"word":"KATTO","expectedRevision":0}` | `200` returns the updated board. Invalid words return `422`. A stale revision or closed game returns `409`. |

Use `Content-Type: application/json` for POST requests and accept `application/json` responses. A board contains `id`, `mode`, `status`, `revision`, and `guesses`. Daily boards also include `puzzleDate`. Submitted rows contain `word` and five `tiles`. Only won or lost boards include `answer`. Send the revision from the last board response as a JSON integer. After a conflict or timeout, read the saved board before retrying.

Browser clients should open boards through the same-origin session helper. Both modes use the same [Web Lock](https://developer.mozilla.org/en-US/docs/Web/API/Web_Locks_API) on HTTPS or localhost so the first tab establishes the anonymous cookie before other tabs open their boards. API clients that call the endpoint directly should complete the first start request and retain its cookie before sending additional starts.

```js
import { startDailyGame, startGame } from "/daily-session.js";

const daily = await startDailyGame();
const training = await startGame("TRAINING");
```

The daily date changes at midnight in `Europe/Helsinki`. An unfinished daily board from an earlier date is read-only and reports `EXPIRED`. MongoDB retains daily game records for 180 days and training records for 24 hours. Helsinki midnight does not affect training boards. The browser cookie is scoped to the site and marked `Secure`, `HttpOnly`, and `SameSite=Lax`. Serve the API over HTTPS away from localhost.

When upgrading an installation with saved games, set `SANAHETKI_MONGODB_URI` to the previous database URI, including its database name, and `SANAHETKI_PREVIOUS_COOKIE_NAME` to the previous `__Host-` cookie name. On the same origin, starting or resuming a game migrates its existing token to the Sanahetki cookie. Fresh installations can leave the previous cookie setting unset.

With MongoDB running, use `./mvnw -Pmongo-it verify` (or `.\mvnw.cmd -Pmongo-it verify`) from `server/` to run the HTTP and MongoDB integration tests. They use a temporary database. Set `SANAHETKI_TEST_MONGODB_URI` to point them at a different test instance.

## Daily word order

On first startup the app creates a private, shuffled word file at `/data/words.txt` in Docker or `~/.sanahetki/words.txt` when running Java locally. For local Java, set `SANAHETKI_WORD_LIST` to use an existing ordered file or to initialize one at a different path. Keep the file on persistent storage alongside MongoDB. The app reads one UTF-8 word per line on startup and uses that file for daily answers, training answers, and guess validation.

MongoDB keeps one cursor in `daily_cursor` with `wordIndex` and the Helsinki `puzzleDate` it describes. The first date that needs an answer starts at index zero. The first request for a later date advances the cursor by the number of calendar days elapsed. The answer uses `wordIndex % numberOfWords`. Days with already saved answers keep those answers.

To schedule a special date, read the current cursor in `mongosh`:

```javascript
db.daily_cursor.findOne({ _id: "current" }, { puzzleDate: 1, wordIndex: 1 })
```

Add the number of Helsinki calendar days from `puzzleDate` to the target date to `wordIndex` and take the result modulo the word count. Add one to get the line number in the file. Swap the word on that line with another entry, or replace it with a new five-letter word, then restart the app. A swap or replacement keeps the remaining dates in place. Inserting a line shifts later entries. The file accepts distinct five-letter words using the Finnish alphabet supported by the game.

## Finnish word data

`server/src/main/resources/lexicon/valid-guesses.txt` is the generated list of 3,358 distinct five-letter headwords used to initialize the private word file. Regenerating the bundled import leaves an existing private file in place.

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
