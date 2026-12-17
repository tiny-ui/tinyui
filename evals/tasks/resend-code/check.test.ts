import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open, type Page } from "../../src/check.ts";

const button = (page: Page) => page.one("Button");
const toasts = (page: Page) => page.calls.filter((c) => c.name === "ui.toast").map((c) => c.args["message"]);

test("counts down once a second, then offers to send again", async () => {
    const page = await open("verify");
    assert.equal(button(page).props["text"], "Send code");
    assert.notEqual(button(page).props["enabled"], false);
    assert.equal(page.pendingTimers, 0, "no timer before the first tap");

    await page.click(button(page));
    assert.deepEqual(toasts(page), ["Code sent"]);
    assert.equal(button(page).props["text"], "Resend in 30s", page.dump());
    assert.equal(button(page).props["enabled"], false, "disabled during the wait");

    await page.advance(1000);
    assert.equal(button(page).props["text"], "Resend in 29s");
    await page.advance(999);
    assert.equal(button(page).props["text"], "Resend in 29s", "a second is a second");
    await page.advance(1);
    assert.equal(button(page).props["text"], "Resend in 28s");
    await page.advance(27_000);
    assert.equal(button(page).props["text"], "Resend in 1s");
    assert.equal(button(page).props["enabled"], false);

    await page.advance(1000);
    assert.equal(button(page).props["text"], "Send code", page.dump());
    assert.notEqual(button(page).props["enabled"], false, "enabled once the wait is over");
    assert.equal(page.pendingTimers, 0, "nothing keeps ticking after the wait");

    await page.click(button(page));
    assert.deepEqual(toasts(page), ["Code sent", "Code sent"]);
    assert.equal(button(page).props["text"], "Resend in 30s", "a second tap starts over");
    await page.advance(30_000);
    assert.equal(button(page).props["text"], "Send code");
    clean(page);
});

test("leaves no timer running when the page closes during the wait", async () => {
    const page = await open("verify");
    await page.click(button(page));
    await page.advance(5000);
    assert.equal(button(page).props["text"], "Resend in 25s");
    assert.ok(page.pendingTimers > 0);
    page.close();
    assert.equal(page.pendingTimers, 0, "the page's timer is cancelled when it closes");
});
