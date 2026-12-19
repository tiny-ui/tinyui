import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open, type Page } from "../../src/check.ts";

const field = (page: Page) => page.one("TextField");
const save = (page: Page) => page.byText("Save", "Button");
const pops = (page: Page) => page.sent.filter((m) => m.name === "navigation.pop");
const confirms = (page: Page) => page.calls.filter((c) => c.name === "ui.confirm");

test("nothing changed: Save is disabled and back is the host's", async () => {
    const page = await open("note", { props: { text: "Buy milk" } });
    assert.equal(page.fieldText(field(page)), "Buy milk", "the field starts with the saved note");
    assert.equal(save(page).props["enabled"], false);
    assert.equal(await page.back(), false, "back is not held while there is nothing to lose");
    assert.equal(confirms(page).length, 0);
    clean(page);
});

test("Save hands back what the field holds", async () => {
    const page = await open("note", { props: { text: "Buy milk" } });
    await page.type(field(page), "Buy oat milk");
    assert.notEqual(save(page).props["enabled"], false, "Save is enabled once the note differs");
    await page.click(save(page));
    assert.equal(pops(page).length, 1, JSON.stringify(page.sent));
    assert.deepEqual(pops(page)[0]!.args["result"], { text: "Buy oat milk" });
    clean(page);
});

test("changed: back asks first, and a refusal keeps the page", async () => {
    const page = await open("note", { props: { text: "Buy milk" }, confirm: () => false });
    await page.type(field(page), "Buy oat milk");
    assert.equal(await page.back(), true, "back is held while there is something to lose");
    assert.equal(confirms(page).length, 1);
    assert.equal(confirms(page)[0]!.args["message"], "Discard your changes?");
    assert.equal(pops(page).length, 0, "the page stays");
    assert.equal(page.fieldText(field(page)), "Buy oat milk", "with what was typed");
    clean(page);
});

test("changed: back closes with nothing once the user confirms", async () => {
    const page = await open("note", { props: { text: "Buy milk" }, confirm: () => true });
    await page.type(field(page), "Buy oat milk");
    assert.equal(await page.back(), true);
    assert.equal(pops(page).length, 1, JSON.stringify(page.sent));
    assert.equal(pops(page)[0]!.args["result"] ?? null, null, "nothing is handed back");
    clean(page);
});

test("typing the saved text back leaves nothing to lose", async () => {
    const page = await open("note", { props: { text: "Buy milk" } });
    await page.type(field(page), "Buy oat milk");
    await page.type(field(page), "Buy milk");
    assert.equal(save(page).props["enabled"], false, "Save is disabled again");
    assert.equal(await page.back(), false, "and back is the host's again");
    clean(page);
});
