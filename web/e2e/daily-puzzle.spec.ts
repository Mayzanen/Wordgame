import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';
import { setTimeout as delay } from 'node:timers/promises';
import { draftRow, emptyDraft, gameBoard, gameKeyboard, typeLetters } from './game-input';
import { pendingSignal } from './pending-signal';

function lexiconFile(name: string) {
  return readFileSync(new URL(`../../server/src/main/resources/lexicon/${name}.txt`, import.meta.url), 'utf8')
    .trim().split(/\r?\n/);
}

const curated = lexiconFile('curated-answers');
const nonAnswers = lexiconFile('valid-guesses').filter((word) => !curated.includes(word));
const firstWord = nonAnswers.find((word) => word.includes('Ä')) ?? nonAnswers[0];
const losingGuesses = [firstWord, ...nonAnswers.filter((word) => word !== firstWord).slice(0, 5)];

// Keep real-clock games on one puzzle. The controlled-clock suite exercises rollover itself.
test.beforeEach(async ({}, testInfo) => {
  const [hour, minute, second] = new Intl.DateTimeFormat('en-GB', {
    timeZone: 'Europe/Helsinki', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
  }).format(new Date()).split(':').map(Number);
  const msUntilMidnight = (86_400 - hour * 3600 - minute * 60 - second) * 1000;
  if (msUntilMidnight <= testInfo.timeout + 1000) {
    testInfo.setTimeout(testInfo.timeout + msUntilMidnight + 1000);
    await delay(msUntilMidnight + 1000);
  }
});

function expectedMarks(word: string, answer: string) {
  const unused = Array.from(answer).filter((letter, index) => letter !== word[index]);
  return Array.from(word, (letter, index) => {
    if (letter === answer[index]) return 'EXACT';
    const match = unused.indexOf(letter);
    if (match < 0) return 'ABSENT';
    unused.splice(match, 1);
    return 'PRESENT';
  });
}

test('plays the daily puzzle, reconciles two tabs and resumes after reload', async ({ page, context }) => {
  const secondTab = await context.newPage();
  await Promise.all([page.goto('/'), secondTab.goto('/')]);

  await expect(gameKeyboard(page)).toBeVisible();
  await expect(gameKeyboard(secondTab)).toBeVisible();

  const keyboard = gameKeyboard(page);
  await keyboard.getByRole('button', { name: 'Å', exact: true }).click();
  await expect(draftRow(page).getByRole('cell').first()).toHaveText('Å');
  await keyboard.getByRole('button', { name: 'Ö', exact: true }).click();
  await keyboard.getByRole('button', { name: 'Ä', exact: true }).click();
  await expect(draftRow(page)).toHaveText('ÅÖÄ');
  await keyboard.getByRole('button', { name: 'Poista viimeinen kirjain' }).click();
  await expect(draftRow(page)).toHaveText('ÅÖ');
  await page.keyboard.press('Backspace');
  await expect(draftRow(page)).toHaveText('Å');
  await emptyDraft(page);

  await typeLetters(page, 'zzzzz');
  await page.getByRole('button', { name: 'Arvaa', exact: true }).click();
  await expect(page.getByRole('status')).toContainText('Sanaa ei löydy sanalistasta.');
  await expect(gameBoard(page)).toBeFocused();
  await expect(draftRow(page)).toHaveText('ZZZZZ');
  await expect(page.getByText('0 / 6 arvattu')).toBeVisible();
  await page.keyboard.press('x');
  await expect(page.getByRole('status')).toContainText('Sanaa ei löydy sanalistasta.');
  await expect(draftRow(page)).toHaveText('ZZZZZ');
  await page.keyboard.press('Backspace');
  await expect(page.getByRole('status')).not.toContainText('Sanaa ei löydy sanalistasta.');
  await emptyDraft(page);

  await typeLetters(page, firstWord.toLowerCase());
  await expect(draftRow(page)).toHaveText(firstWord);
  await page.keyboard.press('Enter');
  const firstRow = `Arvaus 1: ${firstWord}`;
  await expect(page.getByRole('row', { name: firstRow })).toBeVisible();

  await typeLetters(secondTab, losingGuesses[1]);
  await secondTab.keyboard.press('Enter');
  await expect(secondTab.getByRole('status')).toContainText('Pelilauta päivitettiin.');
  await expect(secondTab.getByText('1 / 6 arvattu')).toBeVisible();
  await expect(secondTab.getByRole('row', { name: firstRow })).toBeVisible();
  await expect(draftRow(secondTab)).toHaveText(losingGuesses[1]);

  await page.reload();
  await expect(page.getByRole('row', { name: firstRow })).toBeVisible();
  await expect(draftRow(page)).toHaveText('');

  for (const [index, guess] of losingGuesses.slice(1).entries()) {
    await typeLetters(page, guess);
    await page.keyboard.press('Enter');
    await expect(page.getByRole('row', { name: `Arvaus ${index + 2}: ${guess}` })).toBeVisible();
  }
  await expect(page.getByRole('status')).toContainText('Arvaukset loppuivat.');
  await expect(page.getByRole('status')).toHaveText(/Päivän sana oli [A-ZÅÄÖ]{5}\./);
  await expect(keyboard).toHaveCount(0);
  const answer = await page.locator('.answer strong').textContent();
  expect(curated).toContain(answer);
  for (const [index, guess] of losingGuesses.entries()) {
    const cells = page.getByRole('row', { name: `Arvaus ${index + 1}: ${guess}` }).getByRole('cell');
    expect(await cells.evaluateAll((elements) => elements.map((element) => element.getAttribute('data-mark'))))
      .toEqual(expectedMarks(guess, answer!));
  }
});

for (const committed of [false, true]) {
  test(`recovers an interrupted guess${committed ? ' that MongoDB saved' : ' without losing its draft'}`, async ({ page }) => {
    await page.goto('/');
    await expect(gameKeyboard(page)).toBeVisible();

    let posts = 0;
    const reply = pendingSignal();
    await page.route('**/api/games/*/guesses', async (route) => {
      posts++;
      if (committed) {
        expect((await route.fetch()).ok()).toBe(true);
        // Only the app can interrupt this request while the recovery assertions run.
        await reply.promise;
      }
      await route.abort().catch(() => undefined);
    });
    await page.route('**/api/games/*', (route) => route.abort(), { times: 1 });
    try {
      await typeLetters(page, firstWord);
      await page.keyboard.press('Enter');
      if (committed) {
        await page.keyboard.press('Enter');
        await page.keyboard.press('Enter');
      }

      const refresh = page.getByRole('button', { name: 'Päivitä pelilauta' });
      await expect(refresh).toBeFocused({ timeout: 14_000 });
      await refresh.click();
      await expect(gameBoard(page)).toBeFocused();
      await expect(draftRow(page)).toBeInViewport({ ratio: 1 });
      await expect(draftRow(page)).toHaveText(committed ? '' : firstWord);
      await expect(page.getByText(`${committed ? 1 : 0} / 6 arvattu`)).toBeVisible();
      if (committed) {
        const row = page.getByRole('row', { name: `Arvaus 1: ${firstWord}` });
        await expect(row).toBeVisible();
        const resumed = page.waitForResponse((response) =>
          response.request().method() === 'GET' && /\/api\/games\/[^/]+$/.test(response.url()));
        await page.reload();
        expect(await (await resumed).json()).toMatchObject({ revision: 1, guesses: [{ word: firstWord }] });
        await expect(row).toBeVisible();
      }
      expect(posts).toBe(1);
    } finally {
      reply.release();
    }
  });
}

test('requires a choice before replacing a board after cookie loss', async ({ page, context }) => {
  await page.goto('/');
  await expect(gameKeyboard(page)).toBeVisible();
  await typeLetters(page, firstWord);
  await page.keyboard.press('Enter');
  await expect(page.getByRole('row', { name: `Arvaus 1: ${firstWord}` })).toBeVisible();

  await context.clearCookies({ name: '__Host-sanahetki' });
  await typeLetters(page, 'KOTVA');
  await page.keyboard.press('Enter');
  await expect(page.getByRole('status')).toContainText('Tarkista selaimen evästeasetukset');
  await expect(page.getByText('1 / 6 arvattu')).toBeVisible();
  await expect(draftRow(page)).toHaveText('KOTVA');
  await page.getByRole('button', { name: 'Aloita uusi peli' }).click();
  await expect(page.getByText('0 / 6 arvattu')).toBeVisible();
  await expect(draftRow(page)).toHaveText('');
});

test('a stalled start times out and releases the cross-tab session lock', async ({ page }) => {
  const reply = pendingSignal();
  await page.route('**/api/games', async (route) => {
    await reply.promise;
    await route.abort().catch(() => undefined);
  }, { times: 1 });

  try {
    await page.goto('/');
    const retry = page.getByRole('button', { name: 'Yritä uudelleen' });
    await expect(retry).toBeVisible({ timeout: 14_000 });
    expect(await page.evaluate(async () => (await navigator.locks.query()).held?.some(
      ({ name }) => name === 'sanahetki:daily-start',
    ))).toBe(false);
    await retry.click();
    await expect(gameBoard(page)).toBeFocused();
  } finally {
    reply.release();
  }
});

test('a failed session helper load can be retried without a page reload', async ({ page }) => {
  let blocked = 0;
  await page.route((url) => url.pathname === '/daily-session.js' && !url.searchParams.has('retry'), (route) => {
    blocked++;
    return route.fulfill({ status: 503, body: 'Temporary test outage' });
  });
  await page.goto('/');

  const retry = page.getByRole('button', { name: 'Yritä uudelleen' });
  await expect(retry).toBeVisible();
  await retry.click();
  await expect(gameBoard(page)).toBeFocused();
  expect(blocked).toBeGreaterThan(0);
});
