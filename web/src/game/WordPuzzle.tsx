import { useEffect, useRef, useState } from 'react';
import type { KeyboardEvent, Ref } from 'react';
import type { Board, Guess, Mode, Tile } from './api';
import { useGame, wordLength } from './useGame';

const attempts = 6;
const instructionsCookie = 'sanahetki-ohjeet';
const keyboardRows = ['QWERTYUIOPÅ', 'ASDFGHJKLÖÄ', 'ZXCVBNM'];
const feedback: Record<Tile, { symbol: string; label: string; rank: number }> = {
  EXACT: { symbol: '✓', label: 'oikea kirjain oikeassa paikassa', rank: 3 },
  PRESENT: { symbol: '•', label: 'oikea kirjain väärässä paikassa', rank: 2 },
  ABSENT: { symbol: '−', label: 'ei sopivaa kirjainta', rank: 1 },
};
const dateFormat = new Intl.DateTimeFormat('fi-FI', {
  weekday: 'long', day: 'numeric', month: 'long', timeZone: 'Europe/Helsinki',
});

function scoringSummary(guess: Guess, number: number) {
  const tiles = guess.tiles.map((mark, index) => `${index + 1}. kirjain ${guess.word[index]}: ${feedback[mark].label}`);
  return `Arvaus ${number}: ${guess.word}. ${tiles.join('. ')}.`;
}

function reveal(primary: Element | null, companion?: Element | null) {
  if (!primary) return;
  if (companion) {
    const first = primary.getBoundingClientRect();
    const second = companion.getBoundingClientRect();
    const top = Math.min(first.top, second.top);
    const bottom = Math.max(first.bottom, second.bottom);
    const edge = 8;
    const viewportBottom = document.documentElement.clientHeight - edge;
    if (bottom - top <= viewportBottom - edge) {
      if (top < edge) window.scrollBy(0, top - edge);
      else if (bottom > viewportBottom) window.scrollBy(0, bottom - viewportBottom);
      return;
    }
  }
  primary.scrollIntoView({ block: 'nearest', inline: 'nearest' });
}

function showActiveRow(board: HTMLDivElement | null, feedback?: Element | null) {
  const active = board?.querySelector('[data-current-row]') ?? null;
  if (feedback) reveal(feedback, active);
  else reveal(active);
}

function focusActiveRow(board: HTMLDivElement | null, feedback?: Element | null) {
  board?.focus({ preventScroll: true });
  showActiveRow(board, feedback);
}

function GameBoard({ board, draft, acceptingKeys, boardRef, onKeyDown }: {
  board: Board | null; draft: string[]; acceptingKeys: boolean; boardRef: Ref<HTMLDivElement>;
  onKeyDown: (event: KeyboardEvent<HTMLDivElement>) => void;
}) {
  const activeRow = board?.status === 'OPEN' ? board.guesses.length : -1;

  return (
    <div className="board" ref={boardRef} role="table" aria-label="Pelilauta" tabIndex={0} onKeyDown={onKeyDown}
      aria-describedby={acceptingKeys ? 'guess-controls' : undefined}
      aria-keyshortcuts={acceptingKeys ? 'Enter Backspace' : undefined}>
      {Array.from({ length: attempts }, (_, row) => {
        const saved = board?.guesses[row];
        const active = row === activeRow;
        return (
          <div className="board-row" role="row" key={row} data-current-row={active || undefined}
            data-last-scored-row={(saved && row === (board?.guesses.length ?? 0) - 1) || undefined}
            aria-label={saved ? `Arvaus ${row + 1}: ${saved.word}` : active ? 'Nykyinen arvaus' : 'Tyhjä rivi'}>
            {Array.from({ length: wordLength }, (_, column) => {
              const letter = saved?.word[column] ?? (active ? draft[column] : undefined);
              const mark = saved?.tiles[column];
              return (
                <div className="tile" role="cell" key={column} data-mark={mark}
                  data-active={active || undefined} data-next={(acceptingKeys && active && column === draft.length) || undefined}
                  aria-label={mark ? `${letter}, ${feedback[mark].label}` : letter ?? 'Tyhjä'}>
                  <span className="tile-letter" aria-hidden="true">{letter}</span>
                  {mark && <span className="tile-mark" aria-hidden="true">{feedback[mark].symbol}</span>}
                </div>
              );
            })}
          </div>
        );
      })}
    </div>
  );
}

function Keyboard({ guesses, disabled, canSubmit, onKey, onSubmit }: {
  guesses: Board['guesses']; disabled: boolean; canSubmit: boolean;
  onKey: (key: string, pointerClick: boolean) => void; onSubmit: () => void;
}) {
  const marks = new Map<string, Tile>();
  for (const { word, tiles } of guesses) {
    tiles.forEach((mark, index) => {
      const letter = word[index];
      const previous = marks.get(letter);
      if (!previous || feedback[mark].rank > feedback[previous].rank) marks.set(letter, mark);
    });
  }

  return (
    <div className="keyboard" role="group" aria-label="Pelin näppäimistö">
      {keyboardRows.map((row, index) => (
        <div className="keyboard-row" key={row}>
          {index === keyboardRows.length - 1 && (
            <button type="button" className="key key-submit" disabled={!canSubmit} onClick={onSubmit}>
              Arvaa <span aria-hidden="true">↵</span>
            </button>
          )}
          {Array.from(row, (letter) => {
            const mark = marks.get(letter);
            return (
              <button type="button" className="key" key={letter} data-mark={mark} disabled={disabled}
                aria-label={mark ? `${letter}, ${feedback[mark].label}` : letter}
                onClick={(event) => onKey(letter, event.detail > 0)}>
                {letter}
                {mark && <span className="key-mark" aria-hidden="true">{feedback[mark].symbol}</span>}
              </button>
            );
          })}
          {index === keyboardRows.length - 1 && (
            <button type="button" className="key key-delete" aria-label="Poista viimeinen kirjain"
              disabled={disabled} onClick={(event) => onKey('Backspace', event.detail > 0)}>⌫</button>
          )}
        </div>
      ))}
    </div>
  );
}

export function WordPuzzle({ mode }: { mode: Mode }) {
  const { board, draft, activity, message, recovery, nextDay, open, refresh, enterKey, submit } = useGame(mode);
  const [instructions, setInstructions] = useState<'welcome' | 'help' | null>(() =>
    document.cookie.split(';').some((cookie) => cookie.trim() === `${instructionsCookie}=1`) ? null : 'welcome');
  const gameRef = useRef<HTMLElement>(null);
  const boardRef = useRef<HTMLDivElement>(null);
  const helpRef = useRef<HTMLButtonElement>(null);
  const dialogRef = useRef<HTMLDialogElement>(null);
  const instructionsTitle = useRef<HTMLHeadingElement>(null);
  const summaryRef = useRef<HTMLDivElement>(null);
  const recoveryRef = useRef<HTMLButtonElement>(null);
  const restoreFocus = useRef(false);
  const lastFocused = useRef<HTMLElement | null>(null);
  const firstPlayableBoard = useRef(true);
  const ready = board?.status === 'OPEN';
  const locked = activity !== null || recovery !== null;
  const acceptingKeys = ready && !locked;
  const canSubmit = acceptingKeys && draft.length === wordLength;
  const training = mode === 'TRAINING';
  const finished = board?.status === 'WON' || board?.status === 'LOST';
  const status = activity === 'opening' ? training ? 'Harjoitusta haetaan…' : 'Päivän sanaa haetaan…'
    : activity === 'submitting' ? 'Arvausta tarkistetaan…'
      : activity === 'checking' ? 'Pelilautaa päivitetään…' : message;
  const latestGuess = board?.guesses.at(-1);
  const rollover = nextDay || board?.status === 'EXPIRED';
  const recoveryLabel = recovery?.kind === 'session-lost' ? 'Aloita uusi peli'
    : recovery?.kind === 'refresh' ? 'Päivitä pelilauta'
      : rollover ? 'Avaa päivän peli'
        : !board ? 'Yritä uudelleen'
          : training && finished ? 'Uusi harjoitus' : null;

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!instructions || !dialog || dialog.open) return;
    dialog.showModal();
    instructionsTitle.current?.focus();
    if (instructions === 'welcome') {
      const secure = location.protocol === 'https:' ? '; Secure' : '';
      document.cookie = `${instructionsCookie}=1; Path=/; Max-Age=31536000; SameSite=Lax${secure}`;
    }
  }, [instructions]);

  useEffect(() => {
    if (!acceptingKeys || instructions) return;

    function focusBoardFromClick(event: MouseEvent) {
      const target = event.target;
      if (event.defaultPrevented || event.button !== 0 || !event.detail
        || !(target instanceof Element) || target.closest('a, button, input, textarea, select, label, [contenteditable], dialog')
        || window.getSelection()?.isCollapsed === false) return;
      boardRef.current?.focus({ preventScroll: true });
    }

    document.addEventListener('click', focusBoardFromClick);
    return () => document.removeEventListener('click', focusBoardFromClick);
  }, [acceptingKeys, instructions]);

  useEffect(() => {
    function trackFocus(event: FocusEvent) {
      const target = event.target;
      if (!(target instanceof HTMLElement) || target === document.body || target === document.documentElement) return;
      lastFocused.current = target;
      if (!gameRef.current?.contains(target)) restoreFocus.current = false;
    }
    document.addEventListener('focusin', trackFocus);
    return () => document.removeEventListener('focusin', trackFocus);
  }, []);

  useEffect(() => {
    if (activity || !restoreFocus.current) return;
    restoreFocus.current = false;
    const scored = boardRef.current?.querySelector('[data-last-scored-row]');
    if (acceptingKeys) focusActiveRow(boardRef.current, message ? summaryRef.current : scored);
    else if (recoveryRef.current && (!training || !finished || recovery)) recoveryRef.current.focus();
    else {
      summaryRef.current?.focus({ preventScroll: true });
      reveal(summaryRef.current, scored);
    }
  }, [activity, acceptingKeys, training, finished, recovery, message]);

  useEffect(() => {
    const previous = lastFocused.current;
    if (!activity && rollover && document.activeElement === document.body
      && previous && !previous.isConnected && previous.closest('.keyboard')) {
      recoveryRef.current?.focus();
    }
  }, [activity, rollover]);

  useEffect(() => {
    if (instructions || !acceptingKeys || !firstPlayableBoard.current) return;
    firstPlayableBoard.current = false;
    if (document.activeElement === document.body) focusActiveRow(boardRef.current);
  }, [acceptingKeys, instructions]);

  function closeInstructions() {
    dialogRef.current?.close();
    setInstructions(null);
    if (instructions === 'help') helpRef.current?.focus();
    else if (acceptingKeys) focusActiveRow(boardRef.current);
    else if (!activity) (recoveryRef.current ?? summaryRef.current)?.focus();
  }

  function submitDraft() {
    if (!canSubmit) return;
    restoreFocus.current = true;
    void submit();
  }

  function handleBoardKey(event: KeyboardEvent<HTMLDivElement>) {
    // Letter shortcuts are scoped to the board. The on-screen buttons keep native keyboard activation.
    if (!acceptingKeys || event.defaultPrevented || event.nativeEvent.isComposing || event.metaKey
      || ((event.ctrlKey || event.altKey) && !event.getModifierState('AltGraph'))
      || (event.repeat && event.key !== 'Backspace')) return;
    if (event.key === 'Enter') {
      event.preventDefault();
      submitDraft();
    } else if (enterKey(event.key)) {
      event.preventDefault();
      showActiveRow(boardRef.current);
    }
  }

  return (
    <>
      <header className="site-header">
        <h1 className="site-title">
          <a className="brand" href="/">
            <span className="brand-mark" aria-hidden="true"><i /><i /><i /><i /></span>
            Sanahetki
          </a>
        </h1>
        <nav className="mode-nav" aria-label="Pelimuoto">
          <a href="/" aria-current={training ? undefined : 'page'}>Päivän sana</a>
          <a href="/?mode=training" aria-current={training ? 'page' : undefined}>Harjoittelu</a>
        </nav>
        <button className="help-button" ref={helpRef} type="button" aria-haspopup="dialog"
          onClick={() => setInstructions('help')}>Peliohjeet</button>
      </header>

      <main className="layout">
        <section className="game" ref={gameRef} aria-label={training ? 'Harjoituspeli' : 'Päivän peli'} onPaste={(event) => event.preventDefault()}>
          <div className="game-header">
            {board?.mode === 'DAILY'
              && <time dateTime={board.puzzleDate}>{dateFormat.format(new Date(`${board.puzzleDate}T12:00:00Z`))}</time>}
            <span className="attempts">{board?.guesses.length ?? 0} / 6 arvattu</span>
          </div>

          <GameBoard board={board} draft={draft} acceptingKeys={acceptingKeys} boardRef={boardRef} onKeyDown={handleBoardKey} />

          <div className="game-status" id="game-status" role="status" aria-atomic="true" tabIndex={-1}
            ref={summaryRef} data-error={Boolean(message) && !activity}>
            {status}
            {!status && board?.status === 'WON' && <strong>Ratkaisit sanan {board.guesses.length}. arvauksella!</strong>}
            {!status && board?.status === 'LOST' && <strong>Arvaukset loppuivat.</strong>}
            {!status && rollover && <strong>Päivä vaihtui. Uusi sana odottaa.</strong>}
            {!status && board?.answer && <span className="answer">{training ? 'Sana oli' : 'Päivän sana oli'} <strong>{board.answer}</strong>.</span>}
          </div>
          <div className="sr-only" aria-live="polite" aria-atomic="true" id="latest-score">
            {latestGuess && board ? scoringSummary(latestGuess, board.guesses.length) : ''}
          </div>
          <div className="sr-only" aria-live="polite" aria-atomic="true" id="draft-announcement">
            {ready ? `${draft.length ? `${draft.join(', ')}. ` : ''}${draft.length} / ${wordLength} kirjainta.` : ''}
          </div>

          {ready && (
            <Keyboard guesses={board.guesses} disabled={locked} canSubmit={canSubmit} onSubmit={submitDraft}
              onKey={(key, pointerClick) => {
                if (enterKey(key) && pointerClick) boardRef.current?.focus({ preventScroll: true });
              }} />
          )}

          {!activity && recoveryLabel && (
            <button className="action retry" type="button" ref={recoveryRef} onClick={() => {
              restoreFocus.current = true;
              void (recovery?.kind === 'refresh' ? refresh() : open(!board && !recovery, board?.id));
            }}>
              {recoveryLabel}
            </button>
          )}
        </section>
      </main>
      <dialog className="instructions" ref={dialogRef} aria-labelledby="rules-title" onCancel={(event) => {
        event.preventDefault();
        closeInstructions();
      }}>
        <h2 id="rules-title" ref={instructionsTitle} tabIndex={-1}>Peliohjeet</h2>
        <p>Arvaa viisikirjaiminen sana. Sinulla on kuusi yritystä.</p>
        <p id="guess-controls">Kirjoita tai napauta kirjaimia. Lähetä Enterillä tai Arvaa-painikkeella.</p>
        <ul aria-label="Ruutujen merkinnät">
          {(Object.keys(feedback) as Tile[]).map((mark) => (
            <li key={mark}>
              <span className="legend-mark" data-mark={mark} aria-hidden="true">{feedback[mark].symbol}</span>
              {feedback[mark].label}
            </li>
          ))}
        </ul>
        <button type="button" className="action" onClick={closeInstructions}>{instructions === 'welcome' ? 'Pelaa' : 'Sulje'}</button>
      </dialog>
    </>
  );
}
