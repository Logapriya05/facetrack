import { defineConfig } from "@playwright/test";

// Runs against a stack that is already started with the demo profile (see README, "Tests").
export default defineConfig({
  testDir: process.env.PUBLIC_DEMO === "true" ? "e2e-public-demo" : "e2e", // the public demo has other sign-ins and photos
  workers: 1, // the tests share one database
  reporter: "list",
  use: { baseURL: process.env.BASE_URL ?? "http://localhost:5173" },
});
