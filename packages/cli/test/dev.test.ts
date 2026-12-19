import assert from "node:assert/strict";
import { cp, mkdir, mkdtemp, readdir, readFile, rm, symlink, writeFile } from "node:fs/promises";
import { request } from "node:http";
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
    /** The status of a request sent as written: `fetch` resolves `..` and sets Host itself, the server has to hold without either. */
    const raw = (path: string, headers: Record<string, string> = {}) =>
        new Promise<number>((done, fail) => {
            request({ host: "127.0.0.1", port: server.port, path, headers }, (res) => { res.resume(); done(res.statusCode!); }).on("error", fail).end();
        });
    const built = (build: string, file: string) => join(root, "dist", "dev", build, ...file.split("/"));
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
            const bytes = Buffer.from(await bytecode.arrayBuffer());
            assert.equal(bytes.subarray(0, 4).toString(), "QJKB");
            assert.deepEqual(bytes, await readFile(built(now.build!, `${manifest.files[name]}.jsb`)), `${name}: the whole module as it was built`);
            assert.equal((await get(`/builds/${now.build}/${manifest.files[name]}.js.map`)).status, 200, `${name} map`);
        }
        for (const asset of manifest.assets!) assert.equal((await get(`/builds/${now.build}/${asset}`)).status, 200, asset);
    });

    it("serves nothing but what the manifest lists", async () => {
        await start();
        const { build } = await current();
        assert.equal((await get(`/builds/${build}/pages/home.js`)).status, 404, "the ESM output is not part of a package");
        // sent as written: the path reaches the server with its dots in it
        assert.equal(await raw(`/builds/${build}/manifest.json`), 200);
        assert.equal(await raw(`/builds/${build}/../${build}/manifest.json`), 404);
        assert.equal(await raw(`/builds/${build}/../../../tinyui.config.json`), 404);
        assert.equal(await raw(`/builds/${build}/%2e%2e/%2e%2e/%2e%2e/tinyui.config.json`), 404);
        assert.equal(await raw(`/builds/${build}/pages/../manifest.json`), 404);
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
        assert.notEqual(manifest.hashes["pages/nested/detail.jsb"], before.hashes["pages/nested/detail.jsb"], "the page that changed");
        assert.equal(manifest.hashes["pages/home.jsb"], before.hashes["pages/home.jsb"], "a page that did not change is byte for byte the same");
        assert.equal((await get(`/builds/${first}/manifest.json`)).status, 200);
        assert.deepEqual(events.map((e) => e.kind), ["generated", "generated", "built", "built"], "the first build writes src/generated/routes.ts and AGENTS.md");
    });

    it("names a build by its content: a change that does not reach it, or one undone, is no new build", async () => {
        await start();
        const first = (await current()).build!;
        await writeFile(join(root, "NOTES.md"), "not a source of any page\n");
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

    it("an edit that only moves lines is a new build for its source map, with every page as it was", async () => {
        await start();
        const first = (await current()).build!;
        const before = (await (await get(`/builds/${first}/manifest.json`)).json()) as Manifest;
        const map = await (await get(`/builds/${first}/${before.files["fixture/home"]}.js.map`)).text();
        await edit(page("home.tsx"), (text) => `// a comment\n${text}`);
        await server.rebuild();
        const second = (await current()).build!;
        assert.notEqual(second, first);
        const manifest = (await (await get(`/builds/${second}/manifest.json`)).json()) as Manifest;
        assert.deepEqual(manifest.hashes, before.hashes, "nothing a mounted page runs changed: a host leaves it mounted");
        assert.notEqual(await (await get(`/builds/${second}/${manifest.files["fixture/home"]}.js.map`)).text(), map, "an error is mapped to the lines as they are now");
    });

    it("answers only to a loopback name while it is bound to loopback", async () => {
        await start();
        assert.equal(await raw("/current", { host: `127.0.0.1:${server.port}` }), 200);
        assert.equal(await raw("/current", { host: `localhost:${server.port}` }), 200);
        // a page of another site whose name was made to resolve to this machine
        assert.equal(await raw("/current", { host: `evil.example:${server.port}` }), 403);
        const { build } = await current();
        assert.equal(await raw(`/builds/${build}/manifest.json`, { host: "evil.example" }), 403);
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
        assert.deepEqual((await readdir(join(root, "dist", "dev"))).sort(), seen.slice(2).sort(), "and nothing else of the earlier ones");

        // a page none of these edits changed is still mounted from the first build, and reads its images when it shows them
        const manifest = (await (await get(`/builds/${seen[4]}/manifest.json`)).json()) as Manifest;
        assert.ok(manifest.assets!.length > 0);
        for (const asset of manifest.assets!) {
            const image = await get(`/builds/${seen[0]}/${asset}`);
            assert.equal(image.status, 200, `${asset}: named by its content, served from a build that has it`);
            assert.deepEqual(Buffer.from(await image.arrayBuffer()), await readFile(built(seen[4]!, asset)));
        }
        assert.equal((await get(`/builds/${seen[0]}/${manifest.files["fixture/home"]}.jsb`)).status, 404, "a page is not: its code may have changed");
    });

    it("keeps the generated types current, and does not rebuild because it wrote them", async () => {
        await mkdir(join(root, "i18n"));
        await writeFile(join(root, "i18n", "en.json"), JSON.stringify({ "home.title": "Home" }));
        const config = JSON.parse(await readFile(join(root, "tinyui.config.json"), "utf8")) as Record<string, unknown>;
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify({ ...config, defaultLocale: "en", contracts: "src/generated/routes.json" }));
        await start({ watch: true });
        assert.match(await readFile(join(root, "src", "generated", "i18n.ts"), "utf8"), /"home\.title"/);
        assert.match(await readFile(join(root, "src", "generated", "routes.ts"), "utf8"), /fixture\/nested\/detail/);
        const contracts = JSON.parse(await readFile(join(root, "src", "generated", "routes.json"), "utf8")) as Record<string, unknown>;
        assert.deepEqual(Object.keys(contracts), ["fixture/home", "fixture/nested/detail"]);
        const first = (await current()).build!;
        const manifest = (await (await get(`/builds/${first}/manifest.json`)).json()) as Manifest;
        assert.deepEqual(Object.keys(manifest.contracts!), ["fixture/home", "fixture/nested/detail"], "the build carries the contracts just written");

        // the watcher sees the change and the files it leads to: one build for the strings, none for the types.
        // (First let pass what the system still delivers of the files this test wrote just before the server started.)
        await new Promise((done) => setTimeout(done, 300));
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

    it("says which port is taken, and that the host names the same one; the server that has it keeps its files", async () => {
        await start();
        const { build } = await current();
        // started twice by mistake, in the same project: the same directory
        await assert.rejects(dev({ root, port: server.port, watch: false }), /port \d+ on 127\.0\.0\.1 is in use.*tinyui\.fixture\.dev/);
        assert.equal((await get(`/builds/${build}/manifest.json`)).status, 200);
        assert.equal((await get(`/builds/${build}/pages/home.jsb`)).status, 200);
    });

    it("gives a host on the network an address it can reach when every interface is bound", async () => {
        await start({ host: "0.0.0.0" });
        // every address of this machine, never the one it listens on: with a VPN or a virtual interface up, which of
        // them a device reaches is the developer's to say (and not for a test to assume)
        assert.ok(server.urls.length >= 1);
        assert.equal(server.urls[0], server.url);
        for (const url of server.urls) assert.match(url, new RegExp(`^http://(?!0\\.0\\.0\\.0)[0-9.]+:${server.port}$`));
        // bound to every interface, loopback among them, and not held to a loopback Host there
        assert.equal(await raw("/current", { host: "phone.local" }), 200);
    });
});

async function until(condition: () => Promise<boolean>): Promise<void> {
    const deadline = Date.now() + 10_000;
    while (!(await condition())) {
        if (Date.now() > deadline) throw new Error("timed out waiting for the dev server");
        await new Promise((done) => setTimeout(done, 50));
    }
}
