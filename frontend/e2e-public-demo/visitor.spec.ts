import { expect, test, type Page } from "@playwright/test";

async function enter(page: Page, role: "Student" | "Teacher" | "Admin") {
  await page.goto("/");
  await page.getByRole("button", { name: role }).click();
  await expect(page.getByText("Public demo with made-up people")).toBeVisible();
}

test("a student checks in with sample photos", async ({ page }) => {
  await enter(page, "Student");
  await page.getByRole("button", { name: "Check in" }).click();
  await expect(page.getByRole("button", { name: "Start camera" })).toHaveCount(0);
  const answer = page.locator(".capture").getByRole("status");
  await page.getByRole("button", { name: "Nobody in the picture" }).click();
  await expect(answer).toContainText("NO_FACE");
  await page.getByRole("button", { name: "Two people" }).click();
  await expect(answer).toContainText("MULTIPLE_FACES");
  await page.getByRole("button", { name: "Someone not enrolled" }).click();
  await expect(answer).toContainText("LOW_CONFIDENCE");
  await page.getByRole("button", { name: "Another student's face" }).click();
  await expect(answer).toContainText("IDENTITY_MISMATCH");
  await page.getByRole("button", { name: "Your own face" }).click();
  await expect(page.getByText("Attendance recorded")).toBeVisible();
});

test("a teacher uses the class check-in", async ({ page }) => {
  await enter(page, "Teacher");
  await page.getByRole("link", { name: "Sessions" }).click();
  await page.getByRole("row", { name: /Live demo session/ }).getByRole("link", { name: "Open" }).click();
  await page.getByRole("button", { name: "Class check-in (kiosk)" }).click();
  await page.getByRole("button", { name: "A student of this class" }).click();
  await expect(page.locator(".capture").getByRole("status")).toContainText(/MARKED|ALREADY RECORDED/);
});

test("an admin can look but not change", async ({ page }) => {
  await enter(page, "Admin");
  const student = page.getByRole("row", { name: /DEMO1001/ });
  page.on("dialog", (d) => d.accept());
  await student.getByRole("button", { name: "Deactivate" }).click();
  await expect(page.getByRole("alert")).toContainText("view-only in the public demo");
  await expect(student.getByText("ACTIVE", { exact: true })).toBeVisible();
  await student.getByRole("link", { name: "Face enrollment" }).click();
  await expect(page.getByText("Face registration is switched off")).toBeVisible();
  await page.getByRole("link", { name: "Recognition models" }).click();
  await expect(page.getByRole("row", { name: /lbph-public-demo/ })).toContainText("ACTIVE");
});
