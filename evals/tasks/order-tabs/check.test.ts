import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open, type Page } from "../../src/check.ts";

const TITLES = ["Desk lamp", "Notebook", "Coffee beans", "Phone case"];
const listed = (page: Page) => page.texts().filter((t) => TITLES.includes(t));
const markDone = (page: Page) => page.all("Button", (n) => n.props["text"] === "Mark done");

/** Taps the tab labelled [label], whichever way the page made its tabs. */
async function tap(page: Page, label: string): Promise<void> {
    const rows = [...page.all("Tabs"), ...page.all("TabPager")];
    if (rows.length > 0) {
        assert.equal(rows.length, 1, `one row of tabs\n${page.dump()}`);
        await page.choose(rows[0]!, label);
        // the row is told what is selected, or it would not show it
        if (rows[0]!.type === "Tabs") {
            const selected = rows[0]!.children.find((c) => c.props["value"] === rows[0]!.props["value"]);
            assert.equal(selected?.props["text"], label, `the row shows ${label} as selected\n${page.dump()}`);
        }
        return;
    }
    await page.click(page.byText(label));
}

test("lists all the orders at first", async () => {
    const page = await open("orders");
    assert.deepEqual(listed(page), TITLES, page.dump());
    assert.ok(page.shows("4 orders"), page.dump());
    assert.equal(markDone(page).length, 3, "one Mark done for each open order");
    const tabs = page.all("Tabs");
    if (tabs.length === 1) {
        const selected = tabs[0]!.children.find((c) => c.props["value"] === tabs[0]!.props["value"]);
        assert.equal(selected?.props["text"], "All", `All is selected at first\n${page.dump()}`);
    }
    clean(page);
});

test("each tab lists its orders and counts them", async () => {
    const page = await open("orders");
    await tap(page, "Open");
    assert.deepEqual(listed(page), ["Desk lamp", "Coffee beans", "Phone case"], page.dump());
    assert.ok(page.shows("3 orders"), page.dump());

    await tap(page, "Done");
    assert.deepEqual(listed(page), ["Notebook"], page.dump());
    assert.ok(page.shows("1 order") && !page.shows("1 orders"), page.dump());
    assert.equal(markDone(page).length, 0, "a done order has no Mark done");

    await tap(page, "All");
    assert.deepEqual(listed(page), TITLES, page.dump());
    clean(page);
});

test("Mark done changes a row that stays on screen", async () => {
    const page = await open("orders");
    await page.click(markDone(page)[0]!);
    assert.deepEqual(listed(page), TITLES, "under All the order stays where it is");
    assert.equal(markDone(page).length, 2, `the order just done loses its button\n${page.dump()}`);
    assert.ok(page.shows("4 orders"));

    await tap(page, "Done");
    assert.deepEqual(listed(page), ["Desk lamp", "Notebook"], page.dump());
    clean(page);
});

test("Mark done moves an order from Open to Done", async () => {
    const page = await open("orders");
    await tap(page, "Open");
    await page.click(markDone(page)[1]!);
    assert.deepEqual(listed(page), ["Desk lamp", "Phone case"], page.dump());
    assert.ok(page.shows("2 orders"), page.dump());

    await tap(page, "Done");
    assert.deepEqual(listed(page), ["Notebook", "Coffee beans"], "done orders keep the page's order");
    assert.ok(page.shows("2 orders"), page.dump());

    await tap(page, "All");
    assert.deepEqual(listed(page), TITLES, page.dump());
    assert.equal(markDone(page).length, 2);
    clean(page);
});
