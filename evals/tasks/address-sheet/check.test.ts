import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open, type Page } from "../../src/check.ts";

const NAMES = ["Home", "Office", "Parents"];
const listed = (page: Page) => page.texts().filter((t) => NAMES.includes(t));
const removeButtons = (page: Page) => page.all("Button", (n) => n.props["text"] === "Remove");
const asking = (page: Page) => page.texts().filter((t) => /^Remove .+\?$/.test(t));

test("asks in a bottom sheet before removing", async () => {
    const page = await open("addresses");
    assert.deepEqual(listed(page), NAMES, page.dump());
    assert.equal(removeButtons(page).length, 3);
    assert.deepEqual(asking(page), [], "no question before a tap");
    assert.equal(page.all("BottomSheet").length, 0, "no sheet is open at first");

    await page.click(removeButtons(page)[1]!);
    const sheet = page.one("BottomSheet");
    assert.deepEqual(asking(page), ["Remove Office?"], page.dump());
    assert.deepEqual(listed(page), NAMES, "nothing is removed before the answer");
    const inSheet = (text: string) => page.one("Button", (n) => n.props["text"] === text && within(n, sheet));

    await page.click(inSheet("Yes, remove"));
    assert.deepEqual(listed(page), ["Home", "Parents"], page.dump());
    assert.equal(page.all("BottomSheet").length, 0, "the sheet closes");
    assert.deepEqual(asking(page), []);
    clean(page);
});

test("Keep and a dismissal both close the sheet and remove nothing", async () => {
    const page = await open("addresses");
    await page.click(removeButtons(page)[0]!);
    assert.deepEqual(asking(page), ["Remove Home?"], page.dump());
    await page.click(page.byText("Keep", "Button"));
    assert.equal(page.all("BottomSheet").length, 0, "Keep closes the sheet");
    assert.deepEqual(listed(page), NAMES);

    await page.click(removeButtons(page)[2]!);
    assert.deepEqual(asking(page), ["Remove Parents?"], "the sheet asks about the address tapped this time");
    await page.dismiss(page.one("BottomSheet"));
    assert.deepEqual(listed(page), NAMES);
    // the sheet is gone by itself; a page that did not hear of it can never open it again
    await page.click(removeButtons(page)[0]!);
    assert.deepEqual(asking(page), ["Remove Home?"], "the sheet opens again after a dismissal");
    clean(page);
});

test("says so when the last address is gone", async () => {
    const page = await open("addresses");
    for (let left = 3; left > 0; left--) {
        assert.ok(!page.shows("No addresses"), page.dump());
        await page.click(removeButtons(page)[0]!);
        await page.click(page.byText("Yes, remove", "Button"));
    }
    assert.deepEqual(listed(page), []);
    assert.ok(page.shows("No addresses"), page.dump());
    clean(page);
});

function within(node: { parent: unknown }, ancestor: unknown): boolean {
    for (let at = node.parent as { parent: unknown } | null; at; at = at.parent as { parent: unknown } | null) if (at === ancestor) return true;
    return false;
}
