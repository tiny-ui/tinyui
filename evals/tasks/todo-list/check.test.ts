import assert from "node:assert/strict";
import { test } from "node:test";
import { clean, open } from "../../src/check.ts";

test("adds tasks from the field, in order, and empties it", async () => {
    const page = await open("todos");
    assert.ok(page.shows("Nothing to do"), page.dump());
    const field = () => page.one("TextField", (n) => n.props["placeholder"] === "New task");

    await page.type(field(), "Buy milk");
    await page.commit(field());
    assert.ok(page.shows("Buy milk"), page.dump());
    assert.ok(!page.shows("Nothing to do"), "the empty note goes once there is a task");
    assert.equal(page.fieldText(field()), "", "the field is emptied after adding");

    await page.type(field(), "Walk the dog");
    await page.commit(field());
    const texts = page.texts();
    assert.ok(texts.indexOf("Buy milk") >= 0 && texts.indexOf("Buy milk") < texts.indexOf("Walk the dog"), `tasks are in the order added: ${texts.join(" | ")}`);
    clean(page);
});

test("ignores text that is empty or only spaces", async () => {
    const page = await open("todos");
    const field = page.one("TextField", (n) => n.props["placeholder"] === "New task");
    await page.commit(field);
    await page.type(field, "   ");
    await page.commit(field);
    assert.ok(page.shows("Nothing to do"), page.dump());
    assert.equal(page.all("Button", (n) => n.props["text"] === "Delete").length, 0);
    clean(page);
});

test("deletes the task whose button was tapped", async () => {
    const page = await open("todos");
    const field = () => page.one("TextField", (n) => n.props["placeholder"] === "New task");
    for (const task of ["One", "Two", "Three"]) {
        await page.type(field(), task);
        await page.commit(field());
    }
    const buttons = page.all("Button", (n) => n.props["text"] === "Delete");
    assert.equal(buttons.length, 3, page.dump());
    await page.click(buttons[1]!);
    assert.ok(page.shows("One") && page.shows("Three") && !page.shows("Two"), page.dump());

    for (const button of page.all("Button", (n) => n.props["text"] === "Delete")) await page.click(button);
    assert.ok(page.shows("Nothing to do"), page.dump());
    clean(page);
});
