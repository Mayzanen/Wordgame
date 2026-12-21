import { expect, test } from '@playwright/test';
import type { Board } from '../src/game/api';
import { draftRow, emptyDraft, gameBoard, gameKeyboard, instructionsCookie, skipInstructions, typeLetters } from './game-input';
import { pendingSignal } from './pending-signal';

test.use({ hasTouch: true });

test.beforeEach(async ({ context, baseURL }) => {
  await skipInstructions(context, baseURL!);
});

function emptyBoard(id: string, puzzleDate: string): Board {
  return { id, puzzleDate, mode: 'DAILY', status: 'OPEN', revision: 0, guesses: [] };
}

test('shows instructions once and reopens them without losing the draft', async ({ page, context }) => {
  await context.clearCookies({ name: instructionsCookie });
  await page.setViewportSize({ width: 320, height: 568 });
  await page.addInitScript(() => {
    document.addEventListener('DOMContentLoaded', () => { document.documentElement.style.fontSize = '200%'; });
  });
  const daily = emptyBoard('welcome', '2099-12-17');
  const training: Board = { id: 'welcome-training', mode: 'TRAINING', status: 'OPEN', revision: 0, guesses: [] };
  await page.route('**/api/games', (route) =>
    route.fulfill({ json: route.request().postDataJSON().mode === 'TRAINING' ? training : daily }));
  await page.route('**/api/games/welcome', (route) => route.fulfill({ json: daily }));
  await page.route('**/api/games/welcome-training', (route) => route.fulfill({ json: training }));

  await page.goto('/');
  const instructions = page.getByRole('dialog', { name: 'Peliohjeet' });
  const help = page.getByRole('button', { name: 'Peliohjeet' });
  const heading = instructions.getByRole('heading');
  const play = instructions.getByRole('button', { name: 'Pelaa' });
  await expect(instructions).toBeVisible();
  await expect(heading).toBeFocused();
  await expect(heading).toHaveCSS('outline-style', 'none');
  await expect(instructions.getByRole('list')).toContainText('oikea kirjain oikeassa paikassa');
  expect(await instructions.evaluate((dialog) => dialog.scrollWidth - dialog.clientWidth)).toBe(0);
  await page.keyboard.press('Tab');
  await expect(play).toBeFocused();
  await expect(play).toHaveCSS('outline-style', 'solid');
  await page.keyboard.press('x');
  await expect(page.locator('.board')).toHaveAttribute('aria-keyshortcuts', 'Enter Backspace');
  await instructions.evaluate((dialog) => {
    dialog.addEventListener('cancel', () => queueMicrotask(() => {
      document.activeElement?.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', bubbles: true }));
    }), { once: true });
  });
  await page.keyboard.press('Escape');
  await expect(gameBoard(page)).toBeFocused();
  await expect(draftRow(page)).toHaveText('K');
  expect(await context.cookies()).toContainEqual(expect.objectContaining({ name: instructionsCookie, value: '1' }));

  await page.reload();
  await expect(gameBoard(page)).toBeFocused();
  await expect(instructions).toBeHidden();
  await page.keyboard.press('k');
  await expect(draftRow(page)).toHaveText('K');
  await help.click();
  await expect(instructions).toBeVisible();
  await page.keyboard.press('a');
  await page.keyboard.press('Escape');
  await expect(instructions).toBeHidden();
  await expect(help).toBeFocused();
  await expect(draftRow(page)).toHaveText('K');

  await page.getByRole('link', { name: 'Harjoittelu' }).click();
  await expect(gameBoard(page)).toBeFocused();
  await expect(instructions).toBeHidden();
  await expect(page.getByRole('main')).not.toContainText('Harjoittelu');
});

test('resumes a first-guess training win and passes its id when replaying', async ({ page }) => {
  let first: Board = { id: 'first-training', mode: 'TRAINING', status: 'OPEN', revision: 0, guesses: [] };
  const second: Board = { ...first, id: 'second-training' };
  await page.route('**/api/games', (route) => {
    const request = route.request().postDataJSON();
    expect(request).toEqual(first.status === 'WON'
      ? { mode: 'TRAINING', previousGameId: first.id } : { mode: 'TRAINING' });
    return route.fulfill({ json: first.status === 'WON' ? second : first });
  });
  await page.route('**/api/games/first-training', (route) => route.fulfill({ json: first }));
  await page.route('**/api/games/second-training', (route) => route.fulfill({ json: second }));
  await page.route('**/api/games/first-training/guesses', (route) => {
    expect(route.request().postDataJSON()).toEqual({ word: 'KISSA', expectedRevision: 0 });
    first = { ...first, status: 'WON', revision: 1, answer: 'KISSA',
      guesses: [{ word: 'KISSA', tiles: ['EXACT', 'EXACT', 'EXACT', 'EXACT', 'EXACT'] }] };
    return route.fulfill({ json: first });
  });
  await page.goto('/?mode=training');
  await expect(gameKeyboard(page)).toBeVisible();
  await typeLetters(page, 'KISSA');
  await page.keyboard.press('Enter');
  const status = page.getByRole('status');
  await expect(status).toBeFocused();
  await expect(status).toContainText('Ratkaisit sanan 1. arvauksella!');

  await page.reload();
  await expect(status).toContainText('Ratkaisit sanan 1. arvauksella!');
  await page.getByRole('button', { name: 'Uusi harjoitus' }).click();
  await expect(draftRow(page)).toHaveText('');
  await expect(page.getByRole('row', { name: 'Arvaus 1: KISSA' })).toHaveCount(0);
});

test('writes after background clicks, blocks paste, announces scoring, and reflows at 200% text', async ({ page }) => {
  const api = '**/api/games';
  let board = emptyBoard('known-answer', '2099-12-17');
  await page.route(api, (route) => route.fulfill({ json: board }));
  await page.route(`${api}/known-answer`, (route) => route.fulfill({ json: board }));
  await page.route(`${api}/known-answer/guesses`, (route) => {
    const submitted = route.request().postDataJSON();
    if (submitted.word === 'TAKKO' || submitted.word === 'ZZZZZ') return route.fulfill({ status: 422 });
    expect(submitted).toEqual({ word: ['KATTO', 'KISSA', 'TAKKA'][board.revision], expectedRevision: board.revision });
    if (board.revision === 0) {
      board = { ...board, revision: 1, guesses: [
        { word: 'KATTO', tiles: ['PRESENT', 'EXACT', 'PRESENT', 'ABSENT', 'ABSENT'] },
      ] };
    } else if (board.revision === 1) {
      board = { ...board, revision: 2, guesses: [
        ...board.guesses, { word: 'KISSA', tiles: ['PRESENT', 'ABSENT', 'ABSENT', 'ABSENT', 'EXACT'] },
      ] };
    } else {
      board = { ...board, revision: 3, status: 'WON', answer: 'TAKKA', guesses: [
        ...board.guesses, { word: 'TAKKA', tiles: ['EXACT', 'EXACT', 'EXACT', 'EXACT', 'EXACT'] },
      ] };
    }
    return route.fulfill({ json: board });
  });

  await page.goto('/');
  const grid = gameBoard(page);
  const draft = draftRow(page);
  const submit = page.getByRole('button', { name: 'Arvaa', exact: true });
  const scoreAnnouncement = page.locator('#latest-score');
  const draftAnnouncement = page.locator('#draft-announcement');
  for (const announcement of [scoreAnnouncement, draftAnnouncement]) {
    await expect(announcement).toHaveAttribute('aria-live', 'polite');
    await expect(announcement).toHaveAttribute('aria-atomic', 'true');
  }
  await expect(grid).toBeFocused();
  await expect(grid).toHaveAccessibleDescription('Kirjoita tai napauta kirjaimia. Lähetä Enterillä tai Arvaa-painikkeella.');
  await expect(page.getByRole('textbox')).toHaveCount(0);
  await page.keyboard.press('k');
  await expect(draft.getByRole('cell').first()).toHaveText('K');
  await expect(draftAnnouncement).toHaveText('K. 1 / 5 kirjainta.');
  const nextTile = draft.getByRole('cell').nth(1);
  await expect(nextTile).toHaveAttribute('data-next', 'true');
  await page.emulateMedia({ forcedColors: 'active' });
  await expect(nextTile).toHaveCSS('outline-style', 'solid');
  await expect(nextTile).toHaveCSS('outline-width', '2px');
  await page.emulateMedia({ forcedColors: 'none' });
  await page.keyboard.press('2');
  await page.keyboard.press('Enter');
  await page.keyboard.press('ControlOrMeta+V');
  const pasteWasCancelled = await grid.evaluate((element) => {
    const clipboardData = new DataTransfer();
    clipboardData.setData('text/plain', 'KATTO');
    return !element.dispatchEvent(new ClipboardEvent('paste', { clipboardData, bubbles: true, cancelable: true }));
  });
  expect(pasteWasCancelled).toBe(true);
  await page.keyboard.insertText('KATTO');
  await expect(draft).toHaveText('K');
  await expect(submit).toBeDisabled();

  const help = page.getByRole('button', { name: 'Peliohjeet' });
  await help.focus();
  await page.keyboard.press('a');
  await expect(draft).toHaveText('K');
  await page.getByText('0 / 6 arvattu').click();
  await expect(grid).toBeFocused();
  await page.keyboard.press('a');
  await expect(draft).toHaveText('KA');
  await help.focus();
  await page.mouse.click(2, 2);
  await expect(grid).toBeFocused();
  for (const letter of 'ttx') await page.keyboard.press(letter);
  await expect(draft).toHaveText('KATTX');
  await page.keyboard.press('z');
  await expect(draft).toHaveText('KATTX');
  await page.keyboard.press('Backspace');
  await gameKeyboard(page).getByRole('button', { name: 'O', exact: true }).click();
  await expect(draft).toHaveText('KATTO');
  await submit.focus();
  await page.keyboard.press('Space');
  await expect(grid).toBeFocused();
  await expect(draft).toBeInViewport({ ratio: 1 });
  const row = page.getByRole('row', { name: 'Arvaus 1: KATTO' });
  const cells = row.getByRole('cell');
  await expect(cells.nth(1)).toHaveAccessibleName('A, oikea kirjain oikeassa paikassa');
  await expect(cells.nth(3)).toHaveAccessibleName('T, ei sopivaa kirjainta');
  await expect(scoreAnnouncement).toContainText('Arvaus 1: KATTO.');
  await expect(scoreAnnouncement).toContainText('4. kirjain T: ei sopivaa kirjainta.');

  await page.setViewportSize({ width: 320, height: 568 });
  const letter = cells.nth(3).locator('.tile-letter');
  const symbol = cells.nth(3).locator('.tile-mark');
  const normalLetterSize = await letter.evaluate((node) => parseFloat(getComputedStyle(node).fontSize));
  const normalSymbolSize = await symbol.evaluate((node) => parseFloat(getComputedStyle(node).fontSize));
  await page.addStyleTag({ content: 'html { font-size: 200%; }' });
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  await expect(symbol).toBeVisible();
  await expect(symbol).toHaveCSS('opacity', '1');
  expect(await letter.evaluate((node) => parseFloat(getComputedStyle(node).fontSize))).toBeGreaterThanOrEqual(normalLetterSize);
  expect(await symbol.evaluate((node) => parseFloat(getComputedStyle(node).fontSize))).toBeGreaterThanOrEqual(normalSymbolSize);
  const scoredLetter = (await letter.boundingBox())!;
  const mark = (await symbol.boundingBox())!;
  expect(scoredLetter.y + scoredLetter.height).toBeLessThanOrEqual(mark.y);

  await page.setViewportSize({ width: 768, height: 568 });
  const heading = (await page.getByRole('heading', { level: 1 }).boundingBox())!;
  const panel = (await page.getByRole('region', { name: 'Päivän peli' }).boundingBox())!;
  expect(heading.y + heading.height).toBeLessThanOrEqual(panel.y);
  await page.setViewportSize({ width: 320, height: 568 });

  const keyboard = gameKeyboard(page);
  const tapWord = async (word: string) => {
    for (const key of word) await keyboard.getByRole('button', { name: new RegExp(`^${key}(,|$)`) }).tap();
  };
  const result = page.getByRole('status');
  await typeLetters(page, 'ZZZZZ');
  await page.keyboard.press('Enter');
  await expect(result).toContainText('Sanaa ei löydy sanalistasta.');
  await expect(result).toBeInViewport({ ratio: 1 });
  await expect(draft).toBeInViewport({ ratio: 1 });
  await emptyDraft(page);

  await tapWord('KISSA');
  await submit.tap();
  await expect(page.getByRole('row', { name: 'Arvaus 2: KISSA' })).toBeInViewport({ ratio: 1 });
  await expect(draft).toBeInViewport({ ratio: 1 });

  await tapWord('TAKKO');
  await expect(draft).toHaveText('TAKKO');
  await submit.tap();
  await expect(page.getByRole('status')).toContainText('Sanaa ei löydy sanalistasta.');
  await expect(result).toBeInViewport({ ratio: 1 });
  await expect(grid).toBeFocused();
  await expect(draft).toBeInViewport({ ratio: 1 });
  await keyboard.getByRole('button', { name: 'Poista viimeinen kirjain' }).tap();
  await tapWord('A');
  await page.keyboard.press('Enter');
  await expect(result).toBeFocused();
  await expect(result).toHaveCSS('outline-style', 'none');
  await expect(result).toContainText('Päivän sana oli TAKKA.');
  await page.reload();
  await expect(page.getByRole('status')).toContainText('Ratkaisit sanan 3. arvauksella!');
});

test('a late guess response preserves focus that moved away from the board', async ({ page }) => {
  const board = emptyBoard('delayed-guess', '2099-12-17');
  const reply = pendingSignal();
  await page.setViewportSize({ width: 320, height: 568 });
  await page.addInitScript(() => {
    document.addEventListener('DOMContentLoaded', () => { document.documentElement.style.fontSize = '200%'; });
  });
  await page.route('**/api/games', (route) => route.fulfill({ json: board }));
  await page.route('**/api/games/delayed-guess', (route) => route.fulfill({ json: board }));
  await page.route('**/api/games/delayed-guess/guesses', async (route) => {
    await reply.promise;
    await route.fulfill({ json: { ...board, revision: 1, guesses: [
      { word: 'KISSA', tiles: ['ABSENT', 'ABSENT', 'ABSENT', 'ABSENT', 'EXACT'] },
    ] } });
  });
  await page.goto('/');
  await expect(gameKeyboard(page)).toBeVisible();
  await expect(gameBoard(page)).toBeFocused();
  await expect(draftRow(page)).toBeInViewport({ ratio: 1 });
  try {
    await typeLetters(page, 'KISSA');
    const sent = page.waitForRequest('**/api/games/delayed-guess/guesses', { timeout: 5_000 });
    await page.keyboard.press('Enter');
    await sent;
    const help = page.getByRole('button', { name: 'Peliohjeet' });
    await page.keyboard.press('Shift+Tab');
    await expect(help).toBeFocused();
    reply.release();
    await expect(page.getByRole('row', { name: 'Arvaus 1: KISSA' })).toBeVisible();
    await expect(help).toBeFocused();
  } finally {
    reply.release();
  }
});

for (const completed of [false, true]) {
  test(`both tabs open the same game at midnight after an ${completed ? 'already solved' : 'unfinished'} puzzle`, async ({ page, context }) => {
    const yesterday = emptyBoard('old-day', '2030-03-31');
    if (completed) {
      yesterday.status = 'WON';
      yesterday.revision = 1;
      yesterday.answer = 'TAKKA';
      yesterday.guesses = [{ word: 'TAKKA', tiles: ['EXACT', 'EXACT', 'EXACT', 'EXACT', 'EXACT'] }];
    }
    const today = emptyBoard('new-day', '2030-04-01');
    let rolledOver = false;
    let writesToOldGame = 0;
    await context.route('**/api/games', (route) => route.fulfill({ json: rolledOver ? today : yesterday }));
    await context.route('**/api/games/old-day', (route) => route.fulfill({
      json: rolledOver && !completed ? { ...yesterday, status: 'EXPIRED' } : yesterday,
    }));
    await context.route('**/api/games/new-day', (route) => route.fulfill({ json: today }));
    await context.route('**/api/games/old-day/guesses', (route) => {
      writesToOldGame++;
      return route.fulfill({ status: 409 });
    });

    const other = await context.newPage();
    const tabs = [page, other];
    await Promise.all(tabs.map(async (tab) => {
      await tab.clock.setFixedTime(new Date('2030-03-31T20:59:59Z'));
      await tab.goto('/');
      if (completed) await expect(tab.getByRole('status')).toContainText('Ratkaisit sanan');
      else await expect(gameKeyboard(tab)).toBeVisible();
    }));
    if (!completed) {
      await typeLetters(page, 'AHNAS');
      await gameKeyboard(page).getByRole('button', { name: 'Q', exact: true }).focus();
    }
    rolledOver = true;
    for (const tab of tabs) {
      await tab.clock.setFixedTime(new Date('2030-03-31T21:00:00Z'));
      await tab.bringToFront();
      await tab.evaluate(() => window.dispatchEvent(new Event('focus')));
      const newGame = tab.getByRole('button', { name: 'Avaa päivän peli' });
      await expect(newGame).toBeVisible();
      if (!completed && tab === page) await expect(newGame).toBeFocused();
      await expect(tab.getByRole('status')).toContainText('Päivä vaihtui. Uusi sana odottaa.');
      if (completed) await expect(tab.getByRole('status')).toContainText('Päivän sana oli TAKKA.');
      await expect(tab.getByRole('button', { name: 'Arvaa', exact: true })).toHaveCount(0);
    }
    await Promise.all(tabs.map(async (tab) => {
      const opened = tab.waitForResponse((response) => response.url().endsWith('/api/games'));
      await tab.getByRole('button', { name: 'Avaa päivän peli' }).click();
      expect(await (await opened).json()).toMatchObject({ id: 'new-day', revision: 0 });
      await expect(draftRow(tab)).toHaveText('');
    }));
    expect(writesToOldGame).toBe(0);
  });
}
