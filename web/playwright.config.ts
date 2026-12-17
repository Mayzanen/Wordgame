import { defineConfig } from '@playwright/test';

const deployedUrl = process.env.SANAHETKI_E2E_URL;
const baseURL = deployedUrl ?? 'http://localhost:4173';

export default defineConfig({
  testDir: './e2e',
  webServer: deployedUrl ? undefined : {
    command: 'npm run dev -- --port 4173 --strictPort',
    url: baseURL,
  },
  use: {
    browserName: 'chromium',
    baseURL,
    viewport: { width: 390, height: 844 },
    launchOptions: { executablePath: process.env.SANAHETKI_E2E_CHROME },
    // Playwright traces capture the anonymous session cookie.
    trace: 'off',
  },
});
