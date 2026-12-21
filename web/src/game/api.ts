export type Tile = 'EXACT' | 'PRESENT' | 'ABSENT';

export type Guess = { word: string; tiles: Tile[] };

export type Mode = 'DAILY' | 'TRAINING';

export type Board = {
  id: string;
  status: 'OPEN' | 'WON' | 'LOST' | 'EXPIRED';
  revision: number;
  guesses: Guess[];
  answer?: string;
} & ({ mode: 'DAILY'; puzzleDate: string } | { mode: 'TRAINING' });

export class ApiError extends Error {
  constructor(readonly status: number) {
    super(`Game API returned HTTP ${status}`);
  }
}

let helperAttempt = 0;

export async function startGame(mode: Mode, previousGameId?: string): Promise<Board> {
  // Spring serves the helper at this URL. Vite proxies it unchanged in development.
  const helperUrl = helperAttempt ? `/daily-session.js?retry=${helperAttempt}` : '/daily-session.js';
  const signal = AbortSignal.timeout(10_000);
  const session: { startGame(mode: Mode, previousGameId?: string): Promise<Board> } = await Promise.race([
    import(/* @vite-ignore */ helperUrl),
    new Promise<never>((_, reject) => {
      signal.addEventListener('abort', () => reject(signal.reason), { once: true });
    }),
  ]).catch((error: unknown) => {
    // A browser can cache a failed module load for the lifetime of the page.
    helperAttempt++;
    throw error;
  });
  return session.startGame(mode, previousGameId);
}

async function requestBoard(path: string, payload?: { word: string; expectedRevision: number }): Promise<Board> {
  const headers = new Headers({ Accept: 'application/json' });
  if (payload) headers.set('Content-Type', 'application/json');

  const response = await fetch(path, {
    method: payload ? 'POST' : 'GET',
    credentials: 'same-origin',
    headers,
    body: payload ? JSON.stringify(payload) : undefined,
    signal: AbortSignal.timeout(10_000),
  });
  if (!response.ok) throw new ApiError(response.status);
  return response.json();
}

export function readBoard(id: string) {
  return requestBoard(`/api/games/${encodeURIComponent(id)}`);
}

export function submitGuess(board: Board, word: string) {
  return requestBoard(`/api/games/${encodeURIComponent(board.id)}/guesses`, {
    word,
    expectedRevision: board.revision,
  });
}
