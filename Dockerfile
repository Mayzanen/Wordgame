FROM node:24-bookworm-slim AS frontend-build
WORKDIR /build/web
COPY web/package.json web/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci
COPY web/index.html web/tsconfig.json web/vite.config.ts web/playwright.config.ts ./
COPY web/src/ ./src/
COPY web/e2e/ ./e2e/
RUN npm run build

FROM eclipse-temurin:21-jdk-jammy AS backend-build
# The Maven wrapper verifies the checksum of its ZIP distribution.
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /build/server
COPY --chmod=755 server/mvnw ./
COPY server/.mvn/ ./.mvn/
COPY server/pom.xml ./
COPY server/src/ ./src/
COPY --from=frontend-build /build/web/dist/ /build/web/dist/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -ntp -Prelease verify

FROM eclipse-temurin:21-jre-jammy
RUN groupadd --system --gid 10001 sanahetki \
    && useradd --system --uid 10001 --gid sanahetki --no-create-home sanahetki \
    && install -d -o sanahetki -g sanahetki /data
WORKDIR /app
COPY --from=backend-build /build/server/target/word-game-server-*.jar /app/app.jar
ENV SANAHETKI_WORD_LIST=/data/words.txt
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
