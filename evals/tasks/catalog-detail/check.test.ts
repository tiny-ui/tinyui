import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open } from "../../src/check.ts";

test("the catalog opens the product page with the product tapped", async () => {
    const page = await open("catalog");
    assert.ok(page.shows("Cart: 0"), page.dump());
    const texts = page.texts();
    const at = ["Green tea", "Oat biscuits", "Honey"].map((name) => texts.indexOf(name));
    assert.ok(at.every((i) => i >= 0) && at[0]! < at[1]! && at[1]! < at[2]!, `products in order: ${texts.join(" | ")}`);

    await page.click(page.byText("Oat biscuits"));
    const pushed = page.sent.filter((m) => m.name === "navigation.push");
    assert.equal(pushed.length, 1, JSON.stringify(page.sent));
    assert.equal(pushed[0]!.args["page"], "shop/detail");
    assert.deepEqual(pushed[0]!.args["params"], { id: "p2", name: "Oat biscuits" });
    clean(page);
});

test("the cart counts the products the product page added", async () => {
    const page = await open("catalog");
    await page.click(page.byText("Oat biscuits"));
    await page.closed("shop/detail", { added: "p2" });
    assert.ok(page.shows("Cart: 1"), page.dump());

    await page.click(page.byText("Honey"));
    await page.closed("shop/detail", null);
    assert.ok(page.shows("Cart: 1"), "a product page closed with nothing adds nothing");

    await page.click(page.byText("Honey"));
    await page.closed("shop/detail", { added: "p3" });
    assert.ok(page.shows("Cart: 2"), page.dump());
    clean(page);
});

test("the product page shows its product and hands back what was added", async () => {
    const page = await open("detail", { props: { id: "p2", name: "Oat biscuits" } });
    assert.ok(page.shows("Oat biscuits") && page.shows("Product p2"), page.dump());
    await page.click(page.byText("Add to cart", "Button"));
    const popped = page.sent.filter((m) => m.name === "navigation.pop");
    assert.equal(popped.length, 1, JSON.stringify(page.sent));
    assert.deepEqual(popped[0]!.args["result"], { added: "p2" });
    clean(page);
});

test("Back closes the product page with nothing", async () => {
    const page = await open("detail", { props: { id: "p3", name: "Honey" } });
    assert.ok(page.shows("Honey") && page.shows("Product p3"), page.dump());
    await page.click(page.byText("Back", "Button"));
    const popped = page.sent.filter((m) => m.name === "navigation.pop");
    assert.equal(popped.length, 1, JSON.stringify(page.sent));
    assert.equal(popped[0]!.args["result"] ?? null, null);
    clean(page);
});
