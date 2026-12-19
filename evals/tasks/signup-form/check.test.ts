import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, HostFailure, open, type HttpRequest, type Page } from "../../src/check.ts";

const email = (page: Page) => page.one("TextField", (n) => n.props["placeholder"] === "Email");
const password = (page: Page) => page.one("TextField", (n) => n.props["placeholder"] === "Password");
const button = (page: Page) => page.byText("Sign up", "Button");
/** A message shows: as a text on the page, or as the supporting text of a field. */
const says = (page: Page, message: string) => page.shows(message) || page.all("TextField", (n) => n.props["supportingText"] === message).length > 0;
const toasts = (page: Page) => page.calls.filter((c) => c.name === "ui.toast").map((c) => c.args["message"]);

test("checks both fields, and sends nothing while a check fails", async () => {
    const requests: HttpRequest[] = [];
    const page = await open("signup", { http: (r) => { requests.push(r); return {}; } });
    assert.ok(!says(page, "Enter a valid email") && !says(page, "At least 8 characters"), "no message before the first tap");

    await page.type(email(page), "ana.example.com");
    await page.type(password(page), "short");
    await page.click(button(page));
    assert.ok(says(page, "Enter a valid email"), page.dump());
    assert.ok(says(page, "At least 8 characters"), page.dump());
    assert.equal(requests.length, 0, "nothing is sent");

    await page.type(email(page), "ana@example.com");
    assert.ok(!says(page, "Enter a valid email"), "editing the email takes its message away");
    assert.ok(says(page, "At least 8 characters"), "the password's message stays");

    await page.click(button(page));
    assert.ok(!says(page, "Enter a valid email") && says(page, "At least 8 characters"), page.dump());
    assert.equal(requests.length, 0, "still nothing sent: the password is too short");
    clean(page);
});

test("signs up: one request, the button disabled meanwhile, then a toast and the home page", async () => {
    const requests: HttpRequest[] = [];
    const page = await open("signup", { http: (r) => { requests.push(r); return { id: "u1" }; } });
    await page.type(email(page), "ana@example.com");
    await page.type(password(page), "correct horse");

    page.holding = true;
    await page.click(button(page));
    assert.equal(button(page).props["enabled"], false, `Sign up is disabled while the request is on its way\n${page.dump()}`);
    assert.equal(page.calls.filter((c) => c.name === "http.request").length, 1);
    await page.settle();
    page.holding = false;

    assert.equal(requests.length, 1);
    assert.equal(requests[0]!.method.toUpperCase(), "POST");
    assert.equal(requests[0]!.url, "/signup");
    assert.deepEqual(requests[0]!.body, { email: "ana@example.com", password: "correct horse" });
    assert.deepEqual(toasts(page), ["Account created"]);
    const replaced = page.sent.filter((m) => m.name === "navigation.replace");
    assert.equal(replaced.length, 1, `the page replaces itself: ${JSON.stringify(page.sent)}`);
    assert.equal(replaced[0]!.args["page"], "shop/home");
    clean(page);
});

test("says so when signing up fails, and lets the user try again", async () => {
    let attempts = 0;
    const page = await open("signup", { http: () => { attempts++; throw new HostFailure("E_HTTP", "conflict", { status: 409 }); } });
    await page.type(email(page), "ana@example.com");
    await page.type(password(page), "correct horse");
    await page.click(button(page));

    assert.deepEqual(toasts(page), ["Sign up failed"]);
    assert.equal(page.sent.filter((m) => m.name.startsWith("navigation.")).length, 0, "the page stays");
    assert.notEqual(button(page).props["enabled"], false, "Sign up can be tapped again");
    await page.click(button(page));
    assert.equal(attempts, 2);
    clean(page);
});
