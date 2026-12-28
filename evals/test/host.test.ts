// The stand-in host itself, on pages written here: what it does beyond passing messages on.
import assert from "node:assert/strict";
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, it } from "node:test";
import { openPage } from "../src/host.ts";

const dirs: string[] = [];
after(() => Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true }))));

/** A workspace whose one page is [source], plain JS that calls `core`. */
async function workspace(source: string): Promise<string> {
    const dir = await mkdtemp(join(tmpdir(), "tinyui-host-"));
    dirs.push(dir);
    await mkdir(join(dir, ".eval", "linked"), { recursive: true });
    await writeFile(join(dir, "tinyui.config.json"), "{}");
    await writeFile(join(dir, ".eval", "linked", "page.js"), `import * as core from ${JSON.stringify(import.meta.resolve("tinyui-core"))};\n${source}`);
    return dir;
}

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
