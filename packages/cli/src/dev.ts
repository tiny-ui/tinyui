// `tinyui dev`: the package rebuilt on every change and served to a host's debug build (docs/dev-server.md).
import { createHash } from "node:crypto";
import { watch, type FSWatcher } from "node:fs";
import { mkdir, readdir, readFile, rename, rm, stat } from "node:fs/promises";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import { networkInterfaces } from "node:os";
import { isAbsolute, join, relative, resolve, sep } from "node:path";
import { build, type Manifest } from "./build.ts";
import { loadConfig } from "./config.ts";
import { i18nFile, routesFiles, upToDate, writeGenerated, type GeneratedFile } from "./generated.ts";
import { payload } from "./payload.ts";

/** What `/current` and the paths under `/builds/` mean; a host that knows another number says so instead of guessing. */
export const DEV_PROTOCOL = 1;

export const DEFAULT_DEV_PORT = 8790;

/** Top-level entries of a page project that are never page sources; the same list the Gradle plugin leaves out. */
const NOT_SOURCES = new Set(["node_modules", "dist", ".git", ".idea", ".local"]);

/** Builds kept on disk: a page that is still loading one must find its files after the next two edits. */
const KEPT_BUILDS = 3;

/** The names a server bound to loopback answers to: a page of some other site that resolves to 127.0.0.1 does not get the sources. */
const LOOPBACK_HOSTS = new Set(["127.0.0.1", "localhost", "[::1]"]);
const isLoopback = (host: string) => host === "127.0.0.1" || host === "localhost" || host === "::1";
const isWildcard = (host: string) => host === "0.0.0.0" || host === "::";

export interface DevOptions {
    /** Project root, as for `tinyui build`. */
    root: string;
    /** 0 picks a free port. */
    port?: number;
    /** Loopback unless told otherwise: the server hands out source maps, which carry the page sources. */
    host?: string;
    /** Where the builds go; emptied once the port is bound. Defaults to `<root>/dist/dev`. */
    dist?: string;
    /** Kept current with the strings, as `tinyui i18n --ts` writes it. */
    i18nTs?: string;
    /** Kept current with the pages, as `tinyui routes --ts` writes it; the project's `contracts` file with it. */
    routesTs?: string;
    qjsc?: string;
    /** False leaves rebuilding to [DevServer.rebuild]; for tests. */
    watch?: boolean;
    onEvent?: (event: DevEvent) => void;
}

export type DevEvent =
    | { kind: "built"; build: string; pages: number; ms: number }
    /** The sources changed, what they build into did not. */
    | { kind: "unchanged"; build: string; ms: number }
    | { kind: "failed"; message: string }
    | { kind: "generated"; file: string };

/** `GET /current`. */
export interface DevCurrent {
    protocol: number;
    package: string;
    /** The build to load, a path segment under `/builds/`; null until one succeeds. Same content, same value. */
    build: string | null;
    /** Why the sources as they are now do not build; [build] stays the last one that did. */
    error: string | null;
}

export interface DevServer {
    /** An address a host can be given: the one bound, or one of this machine's on the network when every interface is bound. */
    url: string;
    /** Every such address: one, unless every interface is bound and this machine has several. Which of them a device reaches is for the developer to say. */
    urls: string[];
    port: number;
    current(): DevCurrent;
    /** Builds the sources as they are now; resolves once [current] reflects them. */
    rebuild(): Promise<void>;
    close(): Promise<void>;
}

/**
 * Serves one package to hosts built to follow it. Every build is an immutable snapshot under its own path, named by
 * what it contains: a host never reads half of one build and half of the next, and a restart of this server does
 * not make a host reload what it already runs.
 */
export async function dev(options: DevOptions): Promise<DevServer> {
    const root = resolve(options.root);
    const dist = resolve(options.dist ?? join(root, "dist", "dev"));
    const config = await loadConfig(root);
    const emit = options.onEvent ?? (() => {});

    /** Per build, the paths a host may ask for, and which of them are images. */
    const builds = new Map<string, { files: Set<string>; assets: Set<string> }>();
    let current: string | null = null;
    let error: string | null = null;
    let attempts = 0;
    /** The build that only makes sure nothing was missed while the watchers were not in place yet: silent unless it finds something. */
    let settling = false;

    /** The files `tinyui i18n` / `tinyui routes` would write; read again on each build, the config may have changed. */
    async function generated(): Promise<GeneratedFile[]> {
        const files: GeneratedFile[] = [];
        if (options.i18nTs !== undefined) {
            const file = await i18nFile(root, resolve(root, options.i18nTs));
            if (file) files.push(file);
        }
        if (options.routesTs !== undefined) {
            const contracts = (await loadConfig(root)).contracts;
            files.push(...(await routesFiles(root, resolve(root, options.routesTs), contracts === undefined ? undefined : join(root, contracts))));
        }
        return files;
    }

    async function buildOnce(): Promise<void> {
        const started = Date.now();
        const staging = join(dist, `incoming-${++attempts}`);
        try {
            for (const file of await generated()) {
                if (await upToDate(file)) continue;
                await writeGenerated(file);
                emit({ kind: "generated", file: file.file });
            }
            const result = await build({ root, out: staging, version: "dev", ...(options.qjsc !== undefined && { qjsc: options.qjsc }) });
            const manifest = JSON.parse(await readFile(result.manifest, "utf8")) as Manifest;
            const id = buildId(manifest, await Promise.all(manifest.pages.map((page) => readFile(join(staging, `${manifest.files[page]}.js.map`)))));
            if (builds.has(id)) {
                // nothing a host loads changed, or an edit was undone: the build is already there
                await rm(staging, { recursive: true, force: true });
            } else {
                await rename(staging, join(dist, id));
                builds.set(id, { files: servedFiles(manifest), assets: new Set(manifest.assets ?? []) });
            }
            const changed = current !== id;
            current = id;
            error = null;
            if (changed) emit({ kind: "built", build: id, pages: manifest.pages.length, ms: Date.now() - started });
            else if (!settling) emit({ kind: "unchanged", build: id, ms: Date.now() - started });
            await prune();
        } catch (e) {
            await rm(staging, { recursive: true, force: true });
            // the line a host shows is short: files as the project names them, not as this machine does
            error = (e instanceof Error ? e.message : String(e)).replaceAll(root + sep, "");
            emit({ kind: "failed", message: error });
        }
    }

    /** Insertion order is age: re-setting a key does not move it, so the map is rebuilt around the current build. */
    async function prune(): Promise<void> {
        if (current === null) return;
        const files = builds.get(current)!;
        builds.delete(current);
        builds.set(current, files);
        while (builds.size > KEPT_BUILDS) {
            const oldest = builds.keys().next().value as string;
            builds.delete(oldest);
            await rm(join(dist, oldest), { recursive: true, force: true });
        }
    }

    // one build at a time; changes that arrive meanwhile are one more build after it, however many they were
    let running: Promise<void> | null = null;
    let again = false;
    function rebuild(): Promise<void> {
        if (running) {
            again = true;
            return running;
        }
        running = (async () => {
            do {
                again = false;
                await buildOnce();
            } while (again);
            running = null;
        })();
        return running;
    }

    const host = options.host ?? "127.0.0.1";
    const server = createServer((req, res) => respond(req, res));
    function respond(req: IncomingMessage, res: ServerResponse): void {
        // DNS rebinding: a web page whose name resolves here would otherwise read the sources through the browser
        if (isLoopback(host) && !LOOPBACK_HOSTS.has((req.headers.host ?? "").replace(/:\d+$/, "").toLowerCase())) return void res.writeHead(403).end();
        if (req.method !== "GET" && req.method !== "HEAD") return void res.writeHead(405).end();
        const path = (req.url ?? "").split("?")[0]!;
        if (path === "/current") {
            const body = JSON.stringify({ protocol: DEV_PROTOCOL, package: config.name, build: current, error } satisfies DevCurrent);
            return void res.writeHead(200, { "content-type": "application/json", "cache-control": "no-store" }).end(body);
        }
        const match = /^\/builds\/([^/]+)\/(.+)$/.exec(path);
        const file = match?.[2];
        if (!match || file === undefined) return void res.writeHead(404).end();
        // only what the manifest lists: nothing else of the build, and nothing outside it
        let from = builds.get(match[1]!)?.files.has(file) ? match[1]! : undefined;
        // a page no build since has changed stays mounted from a build that is gone by now (pruned, or from before a
        // restart), and reads its images when it shows them: an image is named by its content, so any build that has it serves it
        if (from === undefined) from = [...builds].reverse().find(([, build]) => build.assets.has(file))?.[0];
        if (from === undefined) return void res.writeHead(404).end();
        readFile(join(dist, from, ...file.split("/"))).then(
            (bytes) => res.writeHead(200, { "content-type": contentType(file), "cache-control": "no-store" }).end(bytes),
            () => res.writeHead(404).end(),
        );
    }

    await new Promise<void>((done, fail) => {
        server.once("error", (e: NodeJS.ErrnoException) => {
            fail(e.code === "EADDRINUSE" ? new Error(`dev: port ${options.port} on ${host} is in use; pass another --port (the host's tinyui.${config.name}.dev has to name the same one)`) : e);
        });
        server.listen(options.port ?? DEFAULT_DEV_PORT, host, done);
    });
    const address = server.address();
    if (address === null || typeof address === "string") throw new Error("dev: the server did not bind a port");

    // the port is this server's now: only then is the directory, which another server of this project would be serving from
    await rm(dist, { recursive: true, force: true });
    await mkdir(dist, { recursive: true });
    const ignored = new Set([options.i18nTs, options.routesTs].filter((f) => f !== undefined).map((f) => resolve(root, f)));
    if (config.contracts !== undefined && options.routesTs !== undefined) ignored.add(join(root, config.contracts));
    await rebuild();
    const watching = options.watch === false ? null : await watchSources(root, dist, ignored, () => void rebuild());
    if (watching) {
        // an edit made after that build read the sources and before the watchers were in place raised no event: look once more.
        // (Watching first instead does not do: the system then delivers what was written shortly before the server started.)
        settling = true;
        await rebuild();
        settling = false;
    }

    const urls = (isWildcard(host) ? lanAddresses() : [host]).map((a) => `http://${a.includes(":") ? `[${a}]` : a}:${address.port}`);
    return {
        url: urls[0]!,
        urls,
        port: address.port,
        current: () => ({ protocol: DEV_PROTOCOL, package: config.name, build: current, error }),
        rebuild,
        close: async () => {
            watching?.close();
            await closeServer(server);
            await running;
        },
    };
}

/**
 * Names a build by what a host would load from it: every file of the package is in `hashes`, the rest of the manifest
 * is what the host reads about the pages, and [maps] are the pages' source maps, which the manifest does not hash
 * (an edit that only moves lines changes nothing else, and an error is then reported against the lines as they are
 * now). When and from which commit it was built is not part of it.
 */
function buildId(manifest: Manifest, maps: Buffer[]): string {
    const { version: _version, createdAt: _createdAt, ...content } = manifest;
    const hash = createHash("sha256").update(JSON.stringify(content));
    for (const map of maps) hash.update(createHash("sha256").update(map).digest());
    return hash.digest("hex").slice(0, 12);
}

/**
 * This machine's addresses on its networks, for a device that is not this machine; loopback when it has none. All of
 * them: with a VPN or a virtual interface up, only the developer knows which one the device is on.
 */
function lanAddresses(): string[] {
    const addresses = Object.values(networkInterfaces()).flatMap((list) => list ?? []).filter((a) => !a.internal && a.family === "IPv4").map((a) => a.address);
    return addresses.length > 0 ? addresses : ["127.0.0.1"];
}

/** The paths of a build a host may ask for: the package as it is embedded, and each page's source map. */
function servedFiles(manifest: Manifest): Set<string> {
    return new Set(["manifest.json", ...payload(manifest).map((file) => file.path), ...manifest.pages.map((page) => `${manifest.files[page]}.js.map`)]);
}

function contentType(file: string): string {
    return file.endsWith(".json") || file.endsWith(".map") ? "application/json" : "application/octet-stream";
}

/**
 * Calls [changed] shortly after anything under [root] that can be a page source changes. Each top-level directory is
 * watched on its own, so `node_modules` is never walked; the root itself is watched for its files and new directories.
 */
async function watchSources(root: string, dist: string, ignored: ReadonlySet<string>, changed: () => void): Promise<{ close(): void }> {
    const watchers = new Map<string, FSWatcher>();
    let timer: NodeJS.Timeout | undefined;
    const touched = (file: string) => {
        if (ignored.has(file) || within(file, dist)) return;
        clearTimeout(timer);
        // an editor's save is several events, and a formatter's or a checkout's is many files
        timer = setTimeout(changed, 50);
    };
    const isSource = (name: string) => !NOT_SOURCES.has(name);
    const watchDir = (name: string) => {
        if (watchers.has(name) || !isSource(name)) return;
        const dir = join(root, name);
        const watcher = watch(dir, { recursive: true }, (_event, file) => touched(file === null ? dir : join(dir, file)));
        // a directory that is removed takes its watcher with it
        watcher.on("error", () => {
            watcher.close();
            watchers.delete(name);
        });
        watchers.set(name, watcher);
    };
    for (const entry of await readdir(root, { withFileTypes: true })) if (entry.isDirectory()) watchDir(entry.name);
    const top = watch(root, (_event, file) => {
        if (file === null || !isSource(file)) return;
        stat(join(root, file)).then((s) => { if (s.isDirectory()) watchDir(file); }, () => {});
        touched(join(root, file));
    });
    return {
        close: () => {
            clearTimeout(timer);
            top.close();
            for (const watcher of watchers.values()) watcher.close();
        },
    };
}

/** Whether [inner] is [outer] or lies inside it. */
function within(inner: string, outer: string): boolean {
    const rel = relative(outer, inner);
    return rel === "" || (rel !== ".." && !rel.startsWith(`..${sep}`) && !isAbsolute(rel));
}

function closeServer(server: Server): Promise<void> {
    return new Promise((done, fail) => {
        server.closeAllConnections();
        server.close((e) => (e ? fail(e) : done()));
    });
}
