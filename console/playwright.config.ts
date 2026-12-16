import { defineConfig } from "@playwright/test";
const portal = process.env.ASK_E2E_PORTAL;
export default defineConfig({
  testDir: "e2e",
  workers: 1,
  forbidOnly: true,
  retries: 0,
  timeout: 120000,
  expect: { timeout: 12000 },
  reporter: [
    ["line"],
    ["junit", { outputFile: "test-results/e2e.xml" }],
    ["html", { open: "never" }],
  ],
  use: {
    baseURL: portal || "http://127.0.0.1:21332",
    channel: process.env.ASK_BROWSER,
    viewport: { width: 1536, height: 1000 },
    trace: "off",
    screenshot: "only-on-failure",
  },
  webServer: portal
    ? undefined
    : {
        command: "python ../quality/local_gateway.py",
        url: "http://127.0.0.1:21332/healthz",
        reuseExistingServer: false,
        timeout: 60000,
      },
});
