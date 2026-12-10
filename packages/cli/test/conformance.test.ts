import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtemp, readdir, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, relative, sep } from "node:path";
import { after, before, describe, it } from "node:test";
import { embed } from "../src/embed.ts";
import { pull } from "../src/pull.ts";
import { findQjsc } from "../src/qjsc.ts";

// the package every side tests against (fixtures/conformance/README.md); `pnpm conformance:check` keeps it current
const served = join(import.meta.dirname, "..", "..", "..", "testdata", "package");
const project = join(import.meta.dirname, "fixtures", "conformance");
const URL = "https://updates.example";
const qjsc = await findQjsc();

async function tree(dir: string): Promise<Map<string, Buffer>> {
    const files = new Map<string, Buffer>();
    for (const e of await readdir(dir, { recursive: true, withFileTypes: true })) {
        if (e.isFile()) files.set(relative(dir, join(e.parentPath, e.name)).split(sep).join("/"), await readFile(join(e.parentPath, e.name)));
    }
    return files;
}

/** An embedded package directory holds its manifest and exactly the files its `hashes` lists, each as hashed. */
async function assertWhole(dir: string): Promise<void> {
    const files = await tree(dir);
    const manifest = JSON.parse(files.get("manifest.json")!.toString("utf8")) as { hashes: Record<string, string> };
    assert.deepEqual([...files.keys()].filter((f) => f !== "manifest.json").sort(), Object.keys(manifest.hashes).sort());
    for (const [path, hash] of Object.entries(manifest.hashes)) {
        assert.equal(createHash("sha256").update(files.get(path)!).digest("hex"), hash, path);
    }
}

describe("the conformance package", () => {
    let tmp: string;
    before(async () => { tmp = await mkdtemp(join(tmpdir(), "tinyui-conformance-")); });
    after(() => rm(tmp, { recursive: true, force: true }));

    it("carries every kind of file a package has: the test is only as good as that", async () => {
        const manifest = JSON.parse(await readFile(join(served, "conformance", "1", "conformance", "manifest.json"), "utf8"));
        assert.ok(manifest.pages.length >= 2 && manifest.i18n && manifest.assets?.length > 0);
        assert.ok("data/untyped.bin" in manifest.hashes, "a file only hashes names");
    });

    it("tinyui pull embeds all of it", async () => {
        const fetch: typeof globalThis.fetch = async (input) => {
            const prefix = `${URL}/demo/production/`;
            const url = String(input);
            const bytes = url.startsWith(prefix) ? await readFile(join(served, url.slice(prefix.length))).catch(() => null) : null;
            return bytes ? new Response(bytes) : new Response("not found", { status: 404 });
        };
        const config = JSON.parse(await readFile(join(project, "tinyui.config.json"), "utf8")) as { publicKey: string };
        const out = join(tmp, "pulled");
        const result = await pull({ url: URL, app: "demo", channel: "production", hostVersion: "1", pkg: "conformance", acceptKey: config.publicKey, out, fetch });
        assert.equal(result.changed, true);
        await assertWhole(out);
    });

    it("tinyui embed embeds all of it", { skip: qjsc ? false : "no qjsc-kmp on this machine" }, async () => {
        const out = join(tmp, "embedded");
        await embed({ root: project, out, dist: join(tmp, "dist") });
        await assertWhole(out);
    });
});
