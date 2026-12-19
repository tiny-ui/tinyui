import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { test } from "node:test";
import { clean, open, workspaceDir } from "../../src/check.ts";

test("the total follows the quantity", async () => {
    const page = await open("cart");
    assert.ok(page.shows("Quantity: 1") && page.shows("Total: 5 USD"), page.dump());
    assert.equal(page.byText("Less", "Button").props["enabled"], false, "Less is disabled at 1");

    await page.click(page.byText("More", "Button"));
    await page.click(page.byText("More", "Button"));
    assert.ok(page.shows("Quantity: 3") && page.shows("Total: 15 USD"), page.dump());

    await page.click(page.byText("Less", "Button"));
    assert.ok(page.shows("Quantity: 2") && page.shows("Total: 10 USD"), page.dump());
    clean(page);
});

test("PriceTag is a component of its own, used by the page", async () => {
    const component = await readFile(join(workspaceDir(), "src/components/price-tag.tsx"), "utf8");
    assert.match(component, /export\s+(default\s+)?(function|const)\s+PriceTag\b|export\s*\{[^}]*\bPriceTag\b/, "src/components/price-tag.tsx exports PriceTag");
    const page = await readFile(join(workspaceDir(), "src/pages/cart.tsx"), "utf8");
    assert.match(page, /<PriceTag\b/, "the page renders <PriceTag>");
});
