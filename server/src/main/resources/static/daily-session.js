export function startDailyGame() {
    return startGame("DAILY");
}

export async function startGame(mode, previousGameId) {
    const locks = navigator.locks;
    if (!locks) {
        throw new Error("Starting a game requires Web Locks on HTTPS or localhost.");
    }

    const signal = AbortSignal.timeout(10_000);
    // Keep the lock until the browser has processed the session cookie.
    return locks.request("sanahetki:daily-start", { signal }, async () => {
        const response = await fetch("/api/games", {
            method: "POST",
            credentials: "same-origin",
            headers: { Accept: "application/json", "Content-Type": "application/json" },
            body: JSON.stringify({ mode, previousGameId }),
            signal,
        });
        if (!response.ok) {
            throw new Error(`Could not start the game (HTTP ${response.status}).`);
        }
        return response.json();
    });
}
