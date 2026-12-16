import { existsSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { chromium, defineConfig } from '@playwright/test';

// Prefer the installed Playwright Chromium, then fall back to the system Chrome.
const chromePath = 'C:/Program Files/Google/Chrome/Application/chrome.exe';
const executablePath = existsSync(chromium.executablePath())
  ? chromium.executablePath()
  : existsSync(chromePath) ? chromePath : undefined;
const smoke = /console-smoke-a11y\.spec\.ts/;

export default defineConfig({
  testDir: './e2e',
  fullyParallel: true,
  forbidOnly: Boolean(process.env.CI),
  retries: 0,
  workers: 2,
  timeout: 60_000,
  expect: { timeout: 10_000 },
  outputDir: join(tmpdir(), 'infra-console-pw-results'),
  reporter: [['list']],
  use: {
    browserName: 'chromium',
    baseURL: 'http://127.0.0.1:8899',
    headless: true,
    launchOptions: { executablePath },
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [
    { name: 'light', use: { viewport: { width: 1440, height: 900 }, colorScheme: 'light' } },
    { name: 'dark', testMatch: smoke, use: { viewport: { width: 1440, height: 900 }, colorScheme: 'dark' } },
    { name: 'narrow', testMatch: smoke, use: { viewport: { width: 390, height: 844 }, colorScheme: 'light', isMobile: true, hasTouch: true } },
    { name: 'narrow-dark', testMatch: smoke, use: { viewport: { width: 390, height: 844 }, colorScheme: 'dark', isMobile: true, hasTouch: true } },
    { name: 'tablet', testMatch: smoke, use: { viewport: { width: 768, height: 1024 }, colorScheme: 'light', hasTouch: true } },
  ],
  webServer: {
    command: 'node scripts/flat-preview.mjs 8899',
    url: 'http://127.0.0.1:8899/index.html',
    reuseExistingServer: !process.env.CI,
  },
});
