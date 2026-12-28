import { defineConfig } from "@playwright/test";

// Runs against a stack that is already started with the demo profile (see README, "Tests").
export default defineConfig({
  testDir: "e2e",
  workers: 1, // the tests share one database
  reporter: "list",
  use: { baseURL: process.env.BASE_URL ?? "http://localhost:5173" },
});
