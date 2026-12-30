// The stand-in host itself, on pages written here: what it does beyond passing messages on.
import assert from "node:assert/strict";
import { it } from "node:test";
import { openPage } from "../src/host.ts";
import { workspace } from "./workspace.ts";

it("takes away what an AnimatedShow has hidden, as the real host makes the page do", async () => {
    const page = await openPage(await workspace(`
        const { h, thunk, signal, onCleanup, AnimatedShow, Button, Column, Text } = core;
        export default () => {
            const [on, setOn] = signal(true);
            const [gone, setGone] = signal(0);
            return h(Column, null,
                h(Button, { text: "toggle", onClick: () => setOn(!on()) }),
                h(AnimatedShow, { when: thunk(() => on()) }, () => { onCleanup(() => setGone(gone() + 1)); return h(Text, { text: "notice" }); }),
                h(Text, { text: thunk(() => "gone " + gone()) }));
        };
    `), "page");
    const texts = () => page.visible().map((n) => n.props["text"]).filter((t) => t !== undefined);
    const toggle = page.visible().find((n) => n.props["text"] === "toggle")!;
    assert.deepEqual(texts(), ["toggle", "notice", "gone 0"]);
    await page.fire(toggle, "onClick");
    assert.deepEqual(texts(), ["toggle", "gone 1"]);
    await page.fire(toggle, "onClick");
    assert.deepEqual(texts(), ["toggle", "notice", "gone 1"]);
    assert.deepEqual(page.errors, []);
    page.close();
});
