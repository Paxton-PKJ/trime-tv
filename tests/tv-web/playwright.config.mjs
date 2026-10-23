import {defineConfig, devices} from '@playwright/test';
export default defineConfig({
  testDir: '.', testMatch: '*.spec.mjs', fullyParallel: true, workers: 2,
  reporter: 'list', use: {baseURL: 'http://127.0.0.1:18766', trace: 'retain-on-failure'},
  projects: [
    {name: 'chromium', use: {...devices['Pixel 7'], browserName: 'chromium'}},
    {name: 'webkit', use: {...devices['iPhone 13'], browserName: 'webkit'}},
  ],
  webServer: {command: 'node server.mjs', url: 'http://127.0.0.1:18766', reuseExistingServer: false},
});
