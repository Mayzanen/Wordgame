# Finnish word game

An original Finnish five-letter guessing game. The Java 21 / Spring Boot backend currently contains the word lists and scoring engine. Run the tests from `server/` using the included Maven Wrapper and a Java 21 JDK.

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
