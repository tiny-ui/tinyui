// The stand-in host picking from a Menu.
import assert from "node:assert/strict";
import { it } from "node:test";
import { openPage } from "../src/host.ts";
import { workspace } from "./workspace.ts";

it("closes a Menu after a pick, and says so after the value, as the real menu does", async () => {
    const page = await openPage(await workspace(`
        const { h, thunk, signal, Column, Menu, Option, Text } = core;
        export default () => {
            const [open, setOpen] = signal(true);
            const [log, setLog] = signal("");
            return h(Column, null,
                h(Menu, { open: thunk(() => open()), onSelect: (e) => setLog(log() + e.value), onDismiss: () => { setOpen(false); setLog(log() + " closed"); } },
                    h(Option, { value: "cny", text: "Yuan" })),
                h(Text, { text: thunk(() => log()) }));
        };
    `), "page");
    const menu = page.visible().find((n) => n.type === "Menu")!;
    await page.choose(menu, "Yuan");
    assert.equal(menu.props["open"], false);
    assert.ok(page.visible().some((n) => n.props["text"] === "cny closed"));
    assert.deepEqual(page.errors, []);
    page.close();
});
