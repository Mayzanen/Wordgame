import type { Page } from '@playwright/test';

export const gameBoard = (page: Page) => page.getByRole('table', { name: 'Pelilauta' });
export const draftRow = (page: Page) => page.getByRole('row', { name: 'Nykyinen arvaus' });
export const gameKeyboard = (page: Page) => page.getByRole('group', { name: 'Pelin näppäimistö' });

export async function typeLetters(page: Page, word: string) {
  const board = gameBoard(page);
  await board.focus();
  for (const letter of word.normalize('NFC')) {
    if (/^[A-Za-z]$/.test(letter)) await page.keyboard.press(letter);
    // Playwright's Unicode type() uses text insertion, which this board intentionally ignores.
    else await board.dispatchEvent('keydown', { key: letter.normalize('NFD'), bubbles: true, cancelable: true });
  }
}

export async function emptyDraft(page: Page) {
  const filled = (await draftRow(page).textContent())?.length ?? 0;
  for (let index = 0; index < filled; index++) await page.keyboard.press('Backspace');
}
