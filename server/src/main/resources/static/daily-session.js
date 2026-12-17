export async function startDailyGame() {
    const locks = navigator.locks;
    if (!locks) {
        throw new Error("Starting a daily game requires Web Locks on HTTPS or localhost.");
    }

    const signal = AbortSignal.timeout(10_000);
    // Keep the lock until the browser has processed the session cookie.
    return locks.request("sanahetki:daily-start", { signal }, async () => {
        const response = await fetch("/api/games", {
            method: "POST",
            credentials: "same-origin",
            headers: { Accept: "application/json", "Content-Type": "application/json" },
            body: JSON.stringify({ mode: "DAILY" }),
            signal,
        });
        if (!response.ok) {
            throw new Error(`Could not start the daily game (HTTP ${response.status}).`);
        }
        return response.json();
    });
}
