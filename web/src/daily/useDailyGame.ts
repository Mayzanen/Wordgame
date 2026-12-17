import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, openDailyGame, readBoard, submitGuess } from './api';
import type { Board } from './api';

type Activity = 'opening' | 'submitting' | 'checking' | null;
type Recovery = { kind: 'refresh'; attemptedWord?: string } | { kind: 'session-lost' };

export const wordLength = 5;
const letterKey = /^[A-Za-zÅÄÖåäö]$/;
const sessionUnavailable = 'Peli-istunto ei ole käytettävissä. Tarkista selaimen evästeasetukset ennen uuden pelin aloittamista.';
const helsinkiCalendar = new Intl.DateTimeFormat('sv-SE', {
  timeZone: 'Europe/Helsinki', year: 'numeric', month: '2-digit', day: '2-digit',
});

function missingSession(error: unknown) {
  return error instanceof ApiError && error.status === 404;
}

export function useDailyGame() {
  const [board, setBoard] = useState<Board | null>(null);
  const [{ draft, message }, setEntry] = useState<{ draft: string[]; message: string }>({ draft: [], message: '' });
  const [activity, setActivity] = useState<Activity>('opening');
  const [recovery, setRecovery] = useState<Recovery | null>(null);
  const [nextDay, setNextDay] = useState(false);
  const inFlight = useRef(false);

  const setMessage = useCallback((message: string) => {
    setEntry((entry) => ({ ...entry, message }));
  }, []);

  const clearDraft = useCallback(() => {
    setEntry((entry) => ({ ...entry, draft: [] }));
  }, []);

  const finish = useCallback(() => {
    inFlight.current = false;
    setActivity(null);
  }, []);

  const open = useCallback(async () => {
    if (inFlight.current) return;
    inFlight.current = true;
    setActivity('opening');
    setMessage('');
    try {
      const started = await openDailyGame();
      // Confirm the browser stored the cookie before treating the game as playable.
      setBoard(await readBoard(started.id));
      clearDraft();
      setRecovery(null);
      setNextDay(false);
    } catch (error) {
      if (missingSession(error)) {
        setRecovery({ kind: 'session-lost' });
        setMessage(sessionUnavailable);
      } else {
        setMessage(navigator.locks
          ? 'Päivän sanaa ei voitu avata. Yritä uudelleen.'
          : 'Avaa peli ajantasaisella selaimella HTTPS-osoitteessa tai localhostissa.');
      }
    } finally {
      finish();
    }
  }, [clearDraft, finish, setMessage]);

  useEffect(() => {
    void open();
  }, [open]);

  const reconcile = useCallback(async (snapshot: Board, attemptedWord?: string) => {
    setActivity('checking');
    try {
      const current = await readBoard(snapshot.id);
      const guessWasSaved = attemptedWord !== undefined && current.guesses
        .slice(snapshot.guesses.length).some(({ word }) => word === attemptedWord);
      setBoard(current);
      setRecovery(null);
      setNextDay(current.status !== 'OPEN' && current.puzzleDate < helsinkiCalendar.format(new Date()));
      if (guessWasSaved) clearDraft();
      setMessage(attemptedWord && !guessWasSaved && current.status === 'OPEN'
        ? current.revision === snapshot.revision
          ? 'Arvausta ei näy pelilaudalla. Voit yrittää uudelleen.'
          : 'Pelilauta päivitettiin.'
        : '');
    } catch (error) {
      if (missingSession(error)) {
        setRecovery({ kind: 'session-lost' });
        setMessage(sessionUnavailable);
      } else {
        setRecovery({ kind: 'refresh', attemptedWord });
        setMessage('Pelilautaa ei voitu tarkistaa. Päivitä pelilauta ennen uutta arvausta.');
      }
    }
  }, [clearDraft, setMessage]);

  useEffect(() => {
    if (!board || nextDay || recovery || board.status === 'EXPIRED') return;
    function checkDate() {
      if (!board || inFlight.current || document.visibilityState === 'hidden'
        || helsinkiCalendar.format(new Date()) <= board.puzzleDate) return;
      inFlight.current = true;
      void reconcile(board).finally(finish);
    }
    window.addEventListener('focus', checkDate);
    document.addEventListener('visibilitychange', checkDate);
    const timer = window.setInterval(checkDate, 30_000);
    return () => {
      window.removeEventListener('focus', checkDate);
      document.removeEventListener('visibilitychange', checkDate);
      window.clearInterval(timer);
    };
  }, [board, nextDay, recovery, reconcile, finish]);

  function enterKey(key: string): boolean {
    if (inFlight.current || recovery || board?.status !== 'OPEN') return false;
    const letter = key.normalize('NFC');
    if (key !== 'Backspace' && !letterKey.test(letter)) return false;
    setEntry((entry) => {
      if (key === 'Backspace') return entry.draft.length ? { draft: entry.draft.slice(0, -1), message: '' } : entry;
      return entry.draft.length < wordLength
        ? { draft: [...entry.draft, letter.toUpperCase()], message: '' } : entry;
    });
    return true;
  }

  async function refresh() {
    if (inFlight.current || !board || recovery?.kind !== 'refresh') return;
    inFlight.current = true;
    try {
      await reconcile(board, recovery.attemptedWord);
    } finally {
      finish();
    }
  }

  async function submit() {
    if (inFlight.current || recovery || board?.status !== 'OPEN' || draft.length !== wordLength) return;
    const word = draft.join('');
    inFlight.current = true;
    setActivity('submitting');
    setMessage('');
    try {
      setBoard(await submitGuess(board, word));
      clearDraft();
    } catch (error) {
      if (error instanceof ApiError && error.status === 422) {
        setMessage('Sanaa ei löydy sanalistasta. Kokeile toista sanaa.');
      } else if (missingSession(error)) {
        setRecovery({ kind: 'session-lost' });
        setMessage(sessionUnavailable);
      } else {
        await reconcile(board, word);
      }
    } finally {
      finish();
    }
  }

  return { board, draft, activity, message, recovery, nextDay, open, refresh, enterKey, submit };
}
