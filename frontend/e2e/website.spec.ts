import path from "node:path";
import { expect, test, type Locator, type Page } from "@playwright/test";

// Needs what scripts/smoke_test.py --face-images leaves behind: student1002 is enrolled with the drawn face "known".
const FACES = process.env.FACE_IMAGES;
if (!FACES) throw new Error("Set FACE_IMAGES to the folder written by recognition-service/tests/synthetic_face.py");
const ADMIN = { email: process.env.ADMIN_EMAIL ?? "admin@facetrack.local", password: process.env.ADMIN_PASSWORD ?? "change-me-admin-password" };
const demo = (name: string) => ({ email: `${name}@facetrack.local`, password: "demo-password-123" });

async function trySignIn(page: Page, who: { email: string; password: string }) {
  await page.goto("/");
  await page.getByLabel("Email").fill(who.email);
  await page.getByLabel("Password").fill(who.password);
  await page.getByRole("button", { name: "Sign in" }).click();
}

async function signIn(page: Page, who: { email: string; password: string }) {
  await trySignIn(page, who);
  await expect(page.getByRole("banner")).toBeVisible();
}

async function signOut(page: Page) {
  await page.getByRole("button", { name: "Sign out" }).click();
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
}

/** Returns the address of a new session that is open now. */
async function createSession(page: Page, title: string) {
  await signIn(page, demo("faculty"));
  await page.getByRole("button", { name: "New session" }).first().click();
  await page.getByLabel("Session title (optional)").fill(title);
  await page.getByRole("button", { name: "Create session" }).click();
  await expect(page.getByRole("heading", { name: title })).toBeVisible();
  return page.url();
}

async function openCheckIn(page: Page, title: string) {
  const session = page.getByRole("listitem").filter({ hasText: title });
  await session.getByRole("button", { name: "Check in", exact: true }).click();
  await session.getByRole("button", { name: "Upload image (test mode)" }).click();
  return session;
}

const sendPhoto = (session: Locator, photo: string) => session.locator("input[type=file]").setInputFiles(path.join(FACES!, photo));

for (const [who, account, links] of [
  ["student", demo("student1003"), ["Check in", "My attendance"]],
  ["faculty", demo("faculty"), ["My classes", "Sessions"]],
  ["admin", ADMIN, ["Students", "Faculty", "Courses & classes", "Sessions", "Recognition models", "Audit log"]],
] as const) {
  test(`${who} signs in and sees only their own pages`, async ({ page }) => {
    await signIn(page, account);
    await expect(page.getByRole("banner").getByRole("navigation").getByRole("link")).toHaveText([...links]);
    if (who !== "admin") {
      await page.goto("/admin/audit");
      await expect(page).toHaveURL("/");
    }
    await signOut(page);
  });
}

test("a wrong password shows a message and no pages", async ({ page }) => {
  await trySignIn(page, { ...demo("student1003"), password: "wrong-password" });
  await expect(page.getByRole("alert")).toBeVisible();
  await expect(page.getByRole("banner")).toHaveCount(0);
});

test("an unknown face goes to review, the enrolled face is marked present", async ({ page }) => {
  const title = `Check-in ${Date.now()}`;
  const session = await createSession(page, title);
  await signOut(page);

  await signIn(page, demo("student1002"));
  const open = await openCheckIn(page, title);
  await sendPhoto(open, "stranger.png");
  await expect(open.getByRole("status")).toContainText("MANUAL REVIEW REQUIRED");
  await sendPhoto(open, "known_6.png");
  await expect(open.getByText("ALREADY RECORDED")).toBeVisible();
  await signOut(page);

  await signIn(page, demo("faculty"));
  await page.goto(session);
  await expect(page.getByRole("heading", { name: "Needs review (0)" })).toBeVisible(); // settled by the second photo
  const student = page.getByRole("row").filter({ hasText: "DEMO1002" });
  await expect(student).toContainText("PRESENT");
  await expect(student).toContainText("recognition");
});

test("faculty marks a student from the review list, and a reason is required", async ({ page }) => {
  const title = `Manual ${Date.now()}`;
  const session = await createSession(page, title);
  await signOut(page);
  await signIn(page, demo("student1003"));
  const open = await openCheckIn(page, title);
  await sendPhoto(open, "stranger.png");
  await expect(open.getByRole("status")).toContainText("MANUAL REVIEW REQUIRED");
  await signOut(page);

  await signIn(page, demo("faculty"));
  await page.goto(session);
  await expect(page.getByRole("heading", { name: "Needs review (1)" })).toBeVisible();
  const review = page.getByRole("row").filter({ hasText: "LOW CONFIDENCE" });
  await expect(review).toContainText("DEMO1003");
  await review.getByRole("button", { name: "Save" }).click();
  await expect(review.getByText("A reason is required")).toBeVisible();
  await review.getByLabel("Reason (required)").fill("Seen in class");
  await review.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: "Needs review (0)" })).toBeVisible();
  const student = page.getByRole("row").filter({ hasText: "DEMO1003" });
  await expect(student).toContainText("PRESENT");
  await expect(student).toContainText("manual");
});
