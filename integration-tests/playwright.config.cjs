const {defineConfig} = require("@playwright/test");

module.exports = defineConfig({
  testDir: ".",
  testMatch: "*.spec.cjs",
  workers: 1,
  timeout: 120_000,
  use: {
    browserName: "chromium",
    actionTimeout: 12_000,
    navigationTimeout: 20_000,
    viewport: {width: 1366, height: 900},
    locale: "de-CH",
    timezoneId: "Europe/Zurich",
  },
});
