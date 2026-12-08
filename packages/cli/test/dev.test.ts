import assert from "node:assert/strict";
import { cp, mkdir, mkdtemp, readFile, rm, symlink, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, afterEach, before, beforeEach, describe, it } from "node:test";
import type { Manifest } from "../src/build.ts";
import { dev, DEV_PROTOCOL, type DevCurrent, type DevEvent, type DevServer } from "../src/dev.ts";
import { findQjsc } from "../src/qjsc.ts";

const fixture = join(import.meta.dirname, "fixtures", "app");
// a host loads bytecode: without an engine build on this machine there is nothing to serve
const qjsc = await findQjsc();

describe("tinyui dev", { skip: qjsc ? false : "no qjsc-kmp on this machine" }, () => {
    let tmp: string;
    let root: string;
    let server: DevServer;
    let events: DevEvent[];
    let n = 0;

    before(async () => { tmp = await mkdtemp(join(tmpdir(), "tinyui-dev-")); });
    after(() => rm(tmp, { recursive: true, force: true }));

    /** A copy of the fixture to edit; it sits outside the workspace, so it borrows this package's node_modules. */
    beforeEach(async () => {
        root = join(tmp, `app-${++n}`);
        await cp(fixture, root, { recursive: true });
        await symlink(join(import.meta.dirname, "..", "node_modules"), join(root, "node_modules"));
        events = [];
    });
    afterEach(() => server?.close());

    const start = async (options: Partial<Parameters<typeof dev>[0]> = {}) => {
        server = await dev({ root, port: 0, watch: false, onEvent: (e) => events.push(e), ...options });
        return server;
    };
    const get = (path: string) => fetch(server.url + path);
    const current = async () => (await (await get("/current")).json()) as DevCurrent;
    const page = (name: string) => join(root, "src", "pages", name);
    const edit = async (file: string, change: (text: string) => string) => writeFile(file, change(await readFile(file, "utf8")));

    it("says which build to load, and serves that build as a host embeds a package, with source maps", async () => {
        await start();
        const now = await current();
        assert.equal(now.protocol, DEV_PROTOCOL);
        assert.equal(now.package, "fixture");
        assert.equal(now.error, null);
        assert.match(now.build!, /^[0-9a-f]{12}$/);

        const manifest = (await (await get(`/builds/${now.build}/manifest.json`)).json()) as Manifest;
        assert.deepEqual(manifest.pages, ["fixture/home", "fixture/nested/detail"]);
        for (const name of manifest.pages) {
            const bytecode = await get(`/builds/${now.build}/${manifest.files[name]}.jsb`);
            assert.equal(bytecode.status, 200, name);
            assert.equal(Buffer.from(await bytecode.arrayBuffer()).subarray(0, 4).toString(), "QJKB");
            assert.equal((await get(`/builds/${now.build}/${manifest.files[name]}.js.map`)).status, 200, `${name} map`);
        }
        for (const asset of manifest.assets!) assert.equal((await get(`/builds/${now.build}/${asset}`)).status, 200, asset);
    });

    it("serves nothing but what the manifest lists", async () => {
        await start();
        const { build } = await current();
        assert.equal((await get(`/builds/${build}/pages/home.js`)).status, 404, "the ESM output is not part of a package");
        assert.equal((await get(`/builds/${build}/../../../tinyui.config.json`)).status, 404);
        assert.equal((await get(`/builds/${build}/%2e%2e/%2e%2e/package.json`)).status, 404);
        assert.equal((await get("/builds/nope/manifest.json")).status, 404);
        assert.equal((await get("/")).status, 404);
        assert.equal((await fetch(server.url + "/current", { method: "POST" })).status, 405);
    });

    it("a changed page is a new build; the one before it stays served for a page still loading it", async () => {
        await start();
        const first = (await current()).build!;
        const before = (await (await get(`/builds/${first}/manifest.json`)).json()) as Manifest;
        await edit(page("nested/detail.ts"), (text) => text.replace('title("detail")', 'title("edited")'));
        await server.rebuild();
        const second = (await current()).build!;
        assert.notEqual(second, first);
        const manifest = (await (await get(`/builds/${second}/manifest.json`)).json()) as Manifest;
        assert.notEqual(manifest.hashes["fixture/nested/detail"], before.hashes["fixture/nested/detail"], "the page that changed");
        assert.equal(manifest.hashes["fixture/home"], before.hashes["fixture/home"], "a page that did not change is byte for byte the same");
        assert.equal((await get(`/builds/${first}/manifest.json`)).status, 200);
        assert.deepEqual(events.map((e) => e.kind), ["built", "built"]);
    });

    it("names a build by its content: a change that does not reach the output, or one undone, is no new build", async () => {
        await start();
        const first = (await current()).build!;
        await edit(page("home.tsx"), (text) => `// a comment\n${text}`);
        await server.rebuild();
        assert.equal((await current()).build, first);
        assert.equal(events.at(-1)!.kind, "unchanged");

        const original = await readFile(page("home.tsx"), "utf8");
        await edit(page("home.tsx"), (text) => text.replace("<Text text={VERSION} />", '<Text text="x" />'));
        await server.rebuild();
        assert.notEqual((await current()).build, first);
        await writeFile(page("home.tsx"), original);
        await server.rebuild();
        assert.equal((await current()).build, first, "the same sources are the same build again");
        assert.equal((await get(`/builds/${first}/manifest.json`)).status, 200);
    });

    it("a restart serves the same build under the same name: a host does not reload what it already runs", async () => {
        const first = (await (await start()).current()).build;
        await server.close();
        assert.equal((await start()).current().build, first);
    });

    it("keeps serving the last build while the sources do not build, and says why", async () => {
        await start();
        const good = (await current()).build!;
        const original = await readFile(page("home.tsx"), "utf8");
        await writeFile(page("home.tsx"), "export default function Home() { return <Column>; }\n");
        await server.rebuild();
        const broken = await current();
        assert.equal(broken.build, good);
        assert.match(broken.error!, /^src\/pages\/home\.tsx/, "files are named from the project root");
        assert.equal((await get(`/builds/${good}/manifest.json`)).status, 200);
        assert.equal(events.at(-1)!.kind, "failed");

        await writeFile(page("home.tsx"), original);
        await server.rebuild();
        assert.deepEqual(await current(), { protocol: DEV_PROTOCOL, package: "fixture", build: good, error: null });
    });

    it("starts without a build when the sources do not build yet", async () => {
        await writeFile(page("home.tsx"), "export default function Home() { return <Column>; }\n");
        await start();
        const now = await current();
        assert.equal(now.build, null);
        assert.match(now.error!, /home\.tsx/);
    });

    it("keeps only the latest builds on disk", async () => {
        await start();
        const seen = [(await current()).build!];
        for (let i = 0; i < 4; i++) {
            await edit(page("nested/detail.ts"), (text) => text.replace(/title\("[^"]*"\)/, `title("edit ${i}")`));
            await server.rebuild();
            seen.push((await current()).build!);
        }
        assert.equal(new Set(seen).size, 5);
        const statuses = await Promise.all(seen.map(async (build) => (await get(`/builds/${build}/manifest.json`)).status));
        assert.deepEqual(statuses, [404, 404, 200, 200, 200]);
    });

    it("keeps the generated types current, and does not rebuild because it wrote them", async () => {
        await mkdir(join(root, "i18n"));
        await writeFile(join(root, "i18n", "en.json"), JSON.stringify({ "home.title": "Home" }));
        const config = JSON.parse(await readFile(join(root, "tinyui.config.json"), "utf8")) as Record<string, unknown>;
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify({ ...config, defaultLocale: "en", contracts: "src/generated/routes.json" }));
        await start({ watch: true, i18nTs: "src/generated/i18n.ts", routesTs: "src/generated/routes.ts" });
        assert.match(await readFile(join(root, "src", "generated", "i18n.ts"), "utf8"), /"home\.title"/);
        assert.match(await readFile(join(root, "src", "generated", "routes.ts"), "utf8"), /fixture\/nested\/detail/);
        const contracts = JSON.parse(await readFile(join(root, "src", "generated", "routes.json"), "utf8")) as Record<string, unknown>;
        assert.deepEqual(Object.keys(contracts), ["fixture/home", "fixture/nested/detail"]);
        const first = (await current()).build!;
        const manifest = (await (await get(`/builds/${first}/manifest.json`)).json()) as Manifest;
        assert.deepEqual(Object.keys(manifest.contracts!), ["fixture/home", "fixture/nested/detail"], "the build carries the contracts just written");

        // the watcher sees the change and the files it leads to: one build for the strings, none for the types
        events.length = 0;
        await writeFile(join(root, "i18n", "en.json"), JSON.stringify({ "home.title": "Home", "home.more": "More" }));
        await until(async () => (await current()).build !== first);
        assert.match(await readFile(join(root, "src", "generated", "i18n.ts"), "utf8"), /"home\.more"/);
        await new Promise((done) => setTimeout(done, 400));
        assert.deepEqual(events.map((e) => e.kind), ["generated", "built"]);
    });

    it("rebuilds when a source file is saved", async () => {
        await start({ watch: true });
        const first = (await current()).build!;
        await edit(join(root, "src", "lib", "format.ts"), (text) => `${text}\nexport const added = 1;\n`);
        await edit(page("home.tsx"), (text) => text.replace("<Text text={VERSION} />", '<Text text="saved" />'));
        await until(async () => (await current()).build !== first);
    });

    it("says which port is taken, and that the host names the same one", async () => {
        await start();
        await assert.rejects(dev({ root, port: server.port, watch: false, dist: join(tmp, "other-dist") }), /port \d+ on 127\.0\.0\.1 is in use.*tinyui\.fixture\.dev/);
    });
});

async function until(condition: () => Promise<boolean>): Promise<void> {
    const deadline = Date.now() + 10_000;
    while (!(await condition())) {
        if (Date.now() > deadline) throw new Error("timed out waiting for the dev server");
        await new Promise((done) => setTimeout(done, 50));
    }
}
