// The stand-in host's system back: what is open over the page takes it first, as on a phone. One page for all of it (workspace.ts).
import assert from "node:assert/strict";
import { after, before, it } from "node:test";
import { openPage, type Page } from "../src/host.ts";
import { workspace } from "./workspace.ts";

let page: Page;
before(async () => {
    page = await openPage(await workspace(`
        const { h, thunk, signal, BackHandler, BottomSheet, Button, Column, Dialog, Menu, Option, Popover, Text } = core;
        export default () => {
            const [log, setLog] = signal("");
            const [open, setOpen] = signal([]);
            const [held, setHeld] = signal(false);
            const say = (what) => setLog(log() + what + ";");
            const show = (what) => setOpen([...open(), what]);
            // what every surface over the page is given: closed by the page when it hears of the dismissal
            const props = (what) => ({ open: thunk(() => open().includes(what)), onDismiss: () => { setOpen(open().filter((o) => o !== what)); say(what); } });
            return h(Column, null,
                ...["Dialog", "Menu", "BottomSheet", "Popover", "Silent"].map((what) => h(Button, { text: what, onClick: () => show(what) })),
                h(Button, { text: "hold", onClick: () => setHeld(true) }),
                h(Button, { text: "reset", onClick: () => { setOpen([]); setHeld(false); setLog(""); } }),
                // before the sheet that opens it
                h(Dialog, props("Dialog"), () => h(Text, { text: "sure?" })),
                h(BottomSheet, props("BottomSheet"), () => h(Button, { text: "ask", onClick: () => show("Dialog") })),
                h(Menu, props("Menu"), h(Option, { value: "x", text: "item" })),
                h(Popover, props("Popover"), h(Text, { text: "hint" })),
                h(Dialog, { open: thunk(() => open().includes("Silent")) }, () => h(Text, { text: "not listening" })),
                h(BackHandler, { enabled: thunk(() => held()), onBack: () => { setHeld(false); say("back"); } }),
                h(Text, { text: thunk(() => "log " + log()) }));
        };
    `), "page");
});
after(() => page.close());

const tap = (text: string) => page.click(page.byText(text, "Button"));
const log = () => page.texts().find((t) => t.startsWith("log "))!.slice(4);

for (const type of ["BottomSheet", "Dialog", "Menu"]) {
    it(`closes an open ${type} before a BackHandler hears of it`, async () => {
        await tap("reset");
        await tap("hold");
        await tap(type);
        assert.equal(await page.back(), true);
        assert.equal(log(), `${type};`);
        assert.equal(page.all(type).length, 0, "closed");
        assert.equal(await page.back(), true);
        assert.equal(log(), `${type};back;`);
        assert.equal(await page.back(), false, "nothing left to hold it");
        assert.deepEqual(page.errors, []);
    });
}

it("closes the one opened last, wherever it stands in the page", async () => {
    await tap("reset");
    await tap("BottomSheet");
    await tap("ask");
    await page.back();
    assert.equal(log(), "Dialog;");
    await page.back();
    assert.equal(log(), "Dialog;BottomSheet;");
});

it("is taken by a dialog that does not listen", async () => {
    await tap("reset");
    await tap("Silent");
    assert.equal(await page.back(), true);
    assert.equal(log(), "");
    assert.deepEqual(page.errors, []);
});

it("passes by a Popover, which never takes the focus", async () => {
    await tap("reset");
    await tap("Popover");
    assert.equal(await page.back(), false);
    assert.equal(log(), "");
});
