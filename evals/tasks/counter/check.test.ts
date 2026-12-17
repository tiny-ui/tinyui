import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open } from "../../src/check.ts";

test("counts up, and resets", async () => {
    const page = await open("counter");
    assert.ok(page.shows("Count: 0"), page.dump());
    assert.equal(page.byText("Reset", "Button").props["enabled"], false, "Reset is disabled at zero");

    await page.click(page.byText("Add", "Button"));
    await page.click(page.byText("Add", "Button"));
    assert.ok(page.shows("Count: 2"), page.dump());
    assert.notEqual(page.byText("Reset", "Button").props["enabled"], false, "Reset is enabled above zero");

    await page.click(page.byText("Reset", "Button"));
    assert.ok(page.shows("Count: 0"), page.dump());
    assert.equal(page.byText("Reset", "Button").props["enabled"], false);
    clean(page);
});
