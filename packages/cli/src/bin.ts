#!/usr/bin/env node
import { parseArgs, type ParseArgsConfig } from "node:util";
import { mkdir, readFile, stat, writeFile } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { createApp, createAppToken, createPackage, createToken, listReleases, movePointer, readHostSnapshot, revokeAppToken, revokeToken, rotatePublicKey, uploadHostSnapshot } from "./admin.ts";
import { build } from "./build.ts";
import { DEFAULT_DEV_PORT, dev } from "./dev.ts";
import { embed } from "./embed.ts";
import { bundle, isHostVersion, isPathSegment } from "./bundle.ts";
import { ADMIN_TOKEN_ENV, DEFAULT_URL, resolveUrl, requireToken, TOKEN_ENV, UpdatesClient, URL_ENV } from "./client.ts";
import { CONFIG_FILE, HOST_SNAPSHOTS, loadConfig, requireName, type TinyUIConfig } from "./config.ts";
import { i18nFile, routesFiles, upToDate, writeGenerated } from "./generated.ts";
import { generateKeyPair } from "./keys.ts";
import { useEnvProxy } from "./proxy.ts";
import { publish } from "./publish.ts";
import { pull } from "./pull.ts";
import { parseHostSnapshot } from "./snapshot.ts";
import { generateKt, generateTs } from "./schema/generate.ts";
import { loadExamples, loadSchema } from "./schema/load.ts";
import { generateJson, generateMd } from "./schema/reference.ts";

const USAGE = `usage: tinyui build [--root <dir>] [--out <dir>] [--qjsc <path>] [--js-only] [--version <v>]
       tinyui embed --out <dir> [--root <dir>] [--dist <dir>] [--maps] [--qjsc <path>]
       tinyui dev [--root <dir>] [--port <n>] [--host <address>] [--i18n-ts <file>] [--routes-ts <file>] [--qjsc <path>]
       tinyui bundle --signing-key <pem> [--host-version <hostVersion>] [--dist <dir>] [--rollout <0-100>] [--out <dir>]
       tinyui i18n --ts <file> [--root <dir>] [--check]
       tinyui routes --ts <file> [--schema <file>] [--root <dir>] [--check]
       tinyui hosts download [--host-version <n>] [--out <file>] [--app <a>]
       tinyui keys generate [--out <pem>]
       tinyui schema --entry <schema.ts> [--ts <file>] [--kt <file> --package <pkg> [--object <Name>]] [--md <file>] [--json <file>] [--examples <dir>] [--check]
       tinyui publish --channel <c> [--app <a>] [--dir <dir>] [--rollout <0-100>]
       tinyui pull --channel <c> --host-version <n> --out <dir> [--app <a>] [--pkg <p> --accept-key <k>]
       tinyui apps create <id> --name <n> [--org <o>]
       tinyui apps tokens create <app>
       tinyui apps tokens revoke <app> --id <token-id>
       tinyui hosts upload <snapshot> --host-version <n> [--app <a>]
       tinyui packages create <pkg> --public-key <k> [--app <a>]
       tinyui packages rotate-key <pkg> --public-key <k> [--app <a>]
       tinyui tokens create <pkg> --channels <a,b> [--app <a>]
       tinyui tokens revoke <pkg> --id <token-id> [--app <a>]
       tinyui releases list [--host-version <hostVersion>] [--pkg <p>] [--app <a>] [--json]
       tinyui releases rollout <0-100> --channel <c> [--host-version <hostVersion>] [--pkg <p>] [--app <a>]
       tinyui releases promote <version> --to <c> [--host-version <hostVersion>] [--pkg <p>] [--app <a>]

build      compile the pages of the package described by <root>/tinyui.config.json
  --root     project root (default: cwd)
  --out      output directory (default: <root>/dist)
  --qjsc     path to qjsc-kmp (default: $TINYUI_QJSC, then the qjsc-kmp npm package, then PATH)
  --js-only  emit ESM sources and source maps only, skip bytecode
  --version  package version to record (default: <createdAt>-<git sha>)
  pages import icons as .svg files: single-colour shapes become the string Icon takes (docs/components.md §3)

embed      build, then make <out> hold the package as a host embeds it: manifest.json, bytecode and strings.
           For running a change in the host before publishing; tinyui pull fills the same directory from a channel
  --out      the host's embedded package directory for this package, replaced as a whole
  --root     project root (default: cwd)
  --dist     where the build goes (default: <root>/dist)
  --maps     also write source maps, so a failing page shows its JS stack (they carry the page sources)
  --qjsc     as for build

dev        rebuild the package on every change and serve it to a host's debug build that was built to follow it
           (docs/dev-server.md): a changed page is remounted where it is, without building or installing the App
  --root       project root (default: cwd)
  --port       default ${DEFAULT_DEV_PORT}; the host's local.properties names it: tinyui.<package>.dev=http://127.0.0.1:<port>
  --host       address to listen on (default 127.0.0.1); the server hands out source maps, so anything wider is said here
  --i18n-ts    keep this file current, as tinyui i18n --ts writes it
  --routes-ts  keep this file current, as tinyui routes --ts writes it, and "contracts" of tinyui.config.json with it
  --qjsc       as for build
  types are not checked: that stays with the editor and tsc

bundle     turn a build into the signed upload directory <out>/<pkg>/<hostVersion>/ (docs/updates.md)
  --host-version     the positive integer the host declares for what it provides to pages (docs/updates.md §4.1); default: "hostVersion" in tinyui.config.json
  --signing-key      PKCS#8 PEM whose public key is the one in tinyui.config.json
  --dist             tinyui build output (default: ./dist)
  --rollout          percentage written to current.json (default: 100)
  --out              output root (default: <dist>/ota)

i18n       type i18n.t from the package's strings (docs/build-chain.md §8); build checks them either way
routes     type navigation.push / replace from the package's pages (docs/build-chain.md §10)
  --root     project root (default: cwd)
  --ts       write the tinyui-native type augmentation here (I18nKeys for i18n, Routes for routes)
  --schema   routes only: also write what each page takes and hands back, as JSON (set "contracts" in tinyui.config.json to it and the build puts it into the manifest); reads types with the project's typescript
             routes only: with "hostVersion" in tinyui.config.json, navigation to the host's native routes is typed by
             name and params from tinyui-host/<hostVersion>.txt (tinyui hosts download, or the file in the host's repository)
  --check    exit 1 if --ts (and --schema) is not already up to date, write nothing

keys generate
  --out      where to write the private key (default: ./tinyui-signing-key.pem); the public key is printed

schema
  --entry    TS module whose default export is the component list
  --ts       write JSX prop types here
  --kt       write Kotlin schemas here (with --package, optional --object, default BuiltinSchemas)
  --node-import  where the generated TS imports Node / Ref from (default tinyui-core)
  --md       write the component reference here, for people and agents to read
  --json     write the same reference here as data
  --examples directory holding one <Component>.tsx per component, shown in --md and --json; every component needs one,
             and each must pass the checks tinyui build makes of a page's JSX
  --check    exit 1 if a target is not already up to date, write nothing

publish    upload a bundle and move the channel pointer (docs/updates.md §6.1)
  --channel  the channel to publish to; never defaulted, never read from the environment
  --dir      a tinyui bundle output root or one <pkg>/<hostVersion> inside it (default: ./dist/ota)
  --rollout  overrides the percentage current.json was bundled with

pull       refresh a host's embedded package to what a channel points at (docs/updates.md §1.4); run in the host repo
  --channel     the channel to take it from, usually production; never defaulted
  --out         the embedded package directory: its manifest.json names the package and the key to trust;
                replaced as a whole, kept when the channel is mid-rollout or not newer
  --pkg         only for the first pull into an empty --out
  --accept-key  trust this key instead of the embedded package's: the first pull, or a checked rotation
  no token: it reads the public delivery endpoints

the publishing and management commands talk to --url, default ${DEFAULT_URL} (or $TINYUI_UPDATES_URL)
  $${TOKEN_ENV}        publish token, for publish and releases
  $${ADMIN_TOKEN_ENV}  the instance's admin token or an app token, for apps, packages, tokens and hosts;
                       only the admin token creates apps and app tokens (docs/updates.md §6)
  $TINYUI_APP          default for --app
  ./tinyui.config.json gives the defaults a page project needs: --pkg is its "name", --app its "app" (after $TINYUI_APP),
  --host-version its "hostVersion", --url its "updatesUrl" (after $TINYUI_UPDATES_URL). Following the host to a new
  host version is changing "hostVersion" there and running tinyui hosts download.
`;

type Options = NonNullable<ParseArgsConfig["options"]>;
type Values = Record<string, unknown>;

const URL_OPTION: Options = { url: { type: "string" } };
const RELEASE_OPTIONS: Options = { ...URL_OPTION, app: { type: "string" }, pkg: { type: "string" }, "host-version": { type: "string" }, channel: { type: "string" }, to: { type: "string" }, json: { type: "boolean", default: false } };

const COMMANDS: Record<string, { options: Options; run: (v: Values, positionals: string[]) => Promise<number> }> = {
    build: {
        options: { root: { type: "string" }, out: { type: "string" }, qjsc: { type: "string" }, "js-only": { type: "boolean", default: false }, version: { type: "string" } },
        run: async (v) => {
            const result = await build({
                root: (v["root"] as string | undefined) ?? process.cwd(),
                ...(v["out"] !== undefined && { out: v["out"] as string }),
                ...(v["qjsc"] !== undefined && { qjsc: v["qjsc"] as string }),
                ...(v["version"] !== undefined && { version: v["version"] as string }),
                jsOnly: v["js-only"] as boolean,
            });
            for (const m of result.pages) process.stdout.write(`${m.name} -> ${m.bin ?? m.js}\n`);
            return 0;
        },
    },
    embed: {
        options: { root: { type: "string" }, out: { type: "string" }, dist: { type: "string" }, maps: { type: "boolean", default: false }, qjsc: { type: "string" } },
        run: async (v) => {
            const out = v["out"] as string | undefined;
            if (!out) throw new Error("embed: --out is required");
            const result = await embed({
                root: (v["root"] as string | undefined) ?? process.cwd(),
                out,
                maps: v["maps"] as boolean,
                ...(v["dist"] !== undefined && { dist: v["dist"] as string }),
                ...(v["qjsc"] !== undefined && { qjsc: v["qjsc"] as string }),
            });
            process.stdout.write(`${result.version} -> ${out} (${result.files.length} files)\n`);
            return 0;
        },
    },
    dev: {
        options: { root: { type: "string" }, port: { type: "string" }, host: { type: "string" }, "i18n-ts": { type: "string" }, "routes-ts": { type: "string" }, qjsc: { type: "string" } },
        run: async (v) => {
            const port = v["port"] === undefined ? DEFAULT_DEV_PORT : Number(v["port"]);
            if (!Number.isInteger(port) || port < 0 || port > 65535) throw new Error(`dev: --port must be a port number, got "${v["port"] as string}"`);
            const time = () => new Date().toTimeString().slice(0, 8);
            const server = await dev({
                root: (v["root"] as string | undefined) ?? process.cwd(),
                port,
                ...(v["host"] !== undefined && { host: v["host"] as string }),
                ...(v["i18n-ts"] !== undefined && { i18nTs: v["i18n-ts"] as string }),
                ...(v["routes-ts"] !== undefined && { routesTs: v["routes-ts"] as string }),
                ...(v["qjsc"] !== undefined && { qjsc: v["qjsc"] as string }),
                onEvent: (event) => {
                    if (event.kind === "built") process.stdout.write(`${time()} built ${event.build} (${event.pages} pages, ${event.ms} ms)\n`);
                    else if (event.kind === "unchanged") process.stdout.write(`${time()} unchanged (${event.ms} ms)\n`);
                    else if (event.kind === "generated") process.stdout.write(`${time()} wrote ${event.file}\n`);
                    else process.stderr.write(`${time()} build failed, still serving the last build\n${event.message}\n`);
                },
            });
            const pkg = server.current().package;
            const overNetwork = v["host"] !== undefined && !["127.0.0.1", "localhost", "::1"].includes(v["host"] as string);
            process.stdout.write(
                `${pkg} on ${server.urls.join(", ")}; a host follows it with tinyui.${pkg}.dev=${server.url} in its local.properties ` +
                    (overNetwork
                        ? `(${server.urls.length > 1 ? "or another of these addresses, whichever is on the device's network; " : ""}any device that reaches it gets the page sources)\n`
                        : `(Android: adb reverse tcp:${server.port} tcp:${server.port})\n`),
            );
            await new Promise<void>((done) => {
                process.once("SIGINT", done);
                process.once("SIGTERM", done);
            });
            await server.close();
            return 0;
        },
    },
    bundle: {
        options: { "host-version": { type: "string" }, "signing-key": { type: "string" }, dist: { type: "string" }, rollout: { type: "string" }, out: { type: "string" } },
        run: async (v) => {
            const hostVersion = hostVersionOf(v, "bundle");
            const signingKey = v["signing-key"] as string | undefined;
            if (!signingKey) throw new Error("bundle: --signing-key is required");
            const result = await bundle({
                dist: (v["dist"] as string | undefined) ?? resolve("dist"),
                hostVersion,
                signingKey,
                ...(v["rollout"] !== undefined && { rollout: percentage(v["rollout"] as string, "bundle: --rollout") }),
                ...(v["out"] !== undefined && { out: v["out"] as string }),
            });
            process.stdout.write(`${result.version} -> ${result.dir}\n`);
            return 0;
        },
    },
    routes: {
        options: { root: { type: "string" }, ts: { type: "string" }, schema: { type: "string" }, check: { type: "boolean", default: false } },
        run: async (v) => {
            const root = resolve((v["root"] as string | undefined) ?? process.cwd());
            const ts = v["ts"] as string | undefined;
            const schema = v["schema"] as string | undefined;
            if (!ts) throw new Error("routes: --ts is required");
            const files = await routesFiles(root, ts, schema);
            if (v["check"]) {
                const named = [ts, schema];
                for (const [i, file] of files.entries()) {
                    if (!(await upToDate(file))) throw new Error(`${named[i]} is out of date; run tinyui routes --ts ${ts}${schema ? ` --schema ${schema}` : ""}`);
                }
                return 0;
            }
            for (const [i, file] of files.entries()) {
                await writeGenerated(file);
                process.stdout.write(`${[ts, schema][i]}\n`);
            }
            return 0;
        },
    },
    i18n: {
        options: { root: { type: "string" }, ts: { type: "string" }, check: { type: "boolean", default: false } },
        run: async (v) => {
            const root = (v["root"] as string | undefined) ?? process.cwd();
            const out = v["ts"] as string | undefined;
            if (!out) throw new Error("i18n: --ts is required");
            const file = await i18nFile(root, out);
            if (!file) throw new Error(`i18n: ${root} has no strings (tinyui.config.json "i18n" directory)`);
            if (v["check"]) {
                if (!(await upToDate(file))) throw new Error(`${out} is out of date; run tinyui i18n --ts ${out}`);
                return 0;
            }
            await writeGenerated(file);
            process.stdout.write(`${out}\n`);
            return 0;
        },
    },
    keys: {
        options: { out: { type: "string" } },
        run: async (v, positionals) => {
            if (positionals[1] !== "generate") throw new Error("keys: expected `keys generate`");
            const out = (v["out"] as string | undefined) ?? resolve("tinyui-signing-key.pem");
            const pair = generateKeyPair();
            await mkdir(dirname(out), { recursive: true });
            // the private key must never silently replace one already in use
            await writeFile(out, pair.privateKeyPem, { flag: "wx", mode: 0o600 });
            process.stderr.write(`private key written to ${out}; keep it with the publisher only\n`);
            process.stdout.write(`${pair.publicKey}\n`);
            return 0;
        },
    },
    schema: {
        options: {
            entry: { type: "string" },
            ts: { type: "string" },
            kt: { type: "string" },
            package: { type: "string" },
            object: { type: "string", default: "BuiltinSchemas" },
            "node-import": { type: "string", default: "tinyui-core" },
            md: { type: "string" },
            json: { type: "string" },
            examples: { type: "string" },
            check: { type: "boolean", default: false },
        },
        run: (v) => schema(v as Parameters<typeof schema>[0]),
    },
    publish: {
        options: { ...URL_OPTION, app: { type: "string" }, channel: { type: "string" }, dir: { type: "string" }, rollout: { type: "string" } },
        run: async (v) => {
            const client = publishClient(v);
            const result = await publish({
                client,
                app: await appId(v),
                // a mistyped channel is the one command that reaches every user at once
                channel: requireName("--channel", required(v["channel"], "publish: --channel is required")),
                dir: (v["dir"] as string | undefined) ?? resolve("dist", "ota"),
                ...(v["rollout"] !== undefined && { rollout: percentage(v["rollout"] as string, "publish: --rollout") }),
                onUpload: (u) => process.stderr.write(`${u.existing ? "exists  " : "uploaded"} ${u.path}\n`),
                onWarning: (message) => process.stderr.write(`warning: ${message}\n`),
            });
            const { pkg, hostVersion, version, pointer } = result;
            process.stderr.write(`published ${pkg}/${hostVersion}/${version} to ${v["channel"] as string} at rollout ${pointer.rollout} (${result.uploaded} uploaded, ${result.existing} already there)\n`);
            process.stdout.write(`${version}\n`);
            return 0;
        },
    },
    apps: {
        options: { ...URL_OPTION, app: { type: "string" }, name: { type: "string" }, org: { type: "string" }, id: { type: "string" } },
        run: async (v, positionals) => {
            if (positionals[1] === "tokens") return appTokens(v, positionals);
            if (positionals[1] !== "create") throw new Error("apps: expected `apps create <id>` or `apps tokens create|revoke <app>`");
            const id = required(positionals[2], "apps create: an app id is required");
            const record = await createApp(adminClient(v), {
                id: requireName("an app id", id),
                name: required(v["name"], "apps create: --name is required"),
                ...(v["org"] !== undefined && { org: v["org"] as string }),
            });
            process.stderr.write(`app ${record.id} created\n`);
            process.stdout.write(`${record.id}\n`);
            return 0;
        },
    },
    packages: {
        options: { ...URL_OPTION, app: { type: "string" }, "public-key": { type: "string" } },
        run: async (v, positionals) => {
            const action = positionals[1];
            if (action !== "create" && action !== "rotate-key") throw new Error("packages: expected `packages create <pkg>` or `packages rotate-key <pkg>`");
            const client = adminClient(v);
            const app = await appId(v);
            const name = await packageName(v, positionals[2]);
            const publicKey = required(v["public-key"], `packages ${action}: --public-key is required (tinyui keys generate prints one)`);
            const record = action === "create" ? await createPackage(client, app, { name, publicKey }) : await rotatePublicKey(client, app, name, publicKey);
            process.stderr.write(`package ${app}/${record.name} ${action === "create" ? "registered" : "now verifies with the new key"}\n`);
            process.stdout.write(`${record.name}\n`);
            return 0;
        },
    },
    tokens: {
        options: { ...URL_OPTION, app: { type: "string" }, channels: { type: "string" }, id: { type: "string" } },
        run: async (v, positionals) => {
            const action = positionals[1];
            if (action !== "create" && action !== "revoke") throw new Error("tokens: expected `tokens create <pkg>` or `tokens revoke <pkg>`");
            const client = adminClient(v);
            const app = await appId(v);
            const pkg = await packageName(v, positionals[2]);
            if (action === "revoke") {
                const id = pathSegment(required(v["id"], "tokens revoke: --id is required (tinyui releases list does not show it; keep the id from tokens create)"), "--id");
                await revokeToken(client, app, pkg, id);
                process.stderr.write(`token ${id} revoked\n`);
                return 0;
            }
            const channels = required(v["channels"], "tokens create: --channels is required, e.g. --channels staging,production")
                .split(",")
                .map((c) => c.trim())
                .filter((c) => c !== "")
                .map((c) => requireName("a channel", c));
            if (channels.length === 0) throw new Error("tokens create: --channels is empty");
            const issued = await createToken(client, app, pkg, channels);
            process.stderr.write(`token ${issued.id} for ${app}/${pkg} on ${issued.channels.join(", ")}; it is shown once\n`);
            process.stdout.write(`${issued.token}\n`);
            return 0;
        },
    },
    pull: {
        options: { ...URL_OPTION, app: { type: "string" }, channel: { type: "string" }, "host-version": { type: "string" }, out: { type: "string" }, pkg: { type: "string" }, "accept-key": { type: "string" } },
        run: async (v) => {
            const channel = requireName("--channel", required(v["channel"], "pull: --channel is required"));
            const hostVersion = required(v["host-version"], "pull: --host-version is required");
            if (!isHostVersion(hostVersion)) throw new Error(`--host-version must be a positive integer, got "${hostVersion}"`);
            const out = required(v["out"], "pull: --out is required; it is replaced as a whole");
            const pkg = v["pkg"] === undefined ? undefined : requireName("--pkg", v["pkg"] as string);
            const acceptKey = v["accept-key"] as string | undefined;
            const result = await pull({ url: urlOf(v), app: await appId(v), channel, hostVersion, out, ...(pkg && { pkg }), ...(acceptKey && { acceptKey }) });
            process.stderr.write(result.changed ? `${out} -> ${result.version}\n` : `${out} kept at ${result.version}: ${result.reason}\n`);
            process.stdout.write(`${result.version}\n`);
            return 0;
        },
    },
    hosts: {
        options: { ...URL_OPTION, app: { type: "string" }, "host-version": { type: "string" }, out: { type: "string" } },
        run: async (v, positionals) => {
            if (positionals[1] === "download") {
                const hostVersion = hostVersionOf(v, "hosts download");
                // in a page project the snapshot goes where `routes` reads it
                const out = resolve((v["out"] as string | undefined) ?? (projectConfig() ? join(HOST_SNAPSHOTS, `${hostVersion}.txt`) : required(undefined, "hosts download: --out is required")));
                // any credential that may publish to the app may read what its hosts provide
                const client = process.env[ADMIN_TOKEN_ENV] ? adminClient(v) : publishClient(v);
                const bytes = await readHostSnapshot(client, await appId(v), hostVersion);
                parseHostSnapshot(new TextDecoder().decode(bytes));
                await mkdir(dirname(out), { recursive: true });
                await writeFile(out, bytes);
                process.stdout.write(`${out}\n`);
                return 0;
            }
            if (positionals[1] !== "upload") throw new Error("hosts: expected `hosts upload <snapshot> --host-version <n>` or `hosts download --host-version <n> --out <file>`");
            const file = required(positionals[2], "hosts upload: the snapshot file is required");
            const hostVersion = required(v["host-version"], "hosts upload: --host-version is required");
            if (!isHostVersion(hostVersion)) throw new Error(`--host-version must be a positive integer, got "${hostVersion}"`);
            const app = await appId(v);
            const bytes = await readFile(file);
            // the server keeps the first bytes for good, so a wrong file must fail here rather than freeze
            const snapshot = parseHostSnapshot(new TextDecoder().decode(bytes));
            if (snapshot.hostVersion !== hostVersion) throw new Error(`${file} says hostVersion ${snapshot.hostVersion}, not ${hostVersion}; a host version's snapshot can be uploaded only once`);
            const result = await uploadHostSnapshot(adminClient(v), app, hostVersion, bytes);
            process.stderr.write(`${app} host version ${hostVersion}: ${result.existing ? "already uploaded with these bytes" : "snapshot uploaded"}\n`);
            process.stdout.write(`${result.sha256}\n`);
            return 0;
        },
    },
    releases: {
        options: RELEASE_OPTIONS,
        run: async (v, positionals) => releases(v, positionals),
    },
};

async function appTokens(v: Values, positionals: string[]): Promise<number> {
    const action = positionals[2];
    if (action !== "create" && action !== "revoke") throw new Error("apps tokens: expected `apps tokens create <app>` or `apps tokens revoke <app> --id <token-id>`");
    const app = requireName("an app id", required(positionals[3] ?? (v["app"] as string | undefined), `apps tokens ${action}: an app id is required`));
    const client = adminClient(v);
    if (action === "revoke") {
        const id = pathSegment(required(v["id"], "apps tokens revoke: --id is required (keep the id from apps tokens create)"), "--id");
        await revokeAppToken(client, app, id);
        process.stderr.write(`app token ${id} of ${app} revoked\n`);
        return 0;
    }
    const issued = await createAppToken(client, app);
    process.stderr.write(`app token ${issued.id} for ${app}; it manages everything under ${app} and is shown once\n`);
    process.stdout.write(`${issued.token}\n`);
    return 0;
}

async function releases(v: Values, positionals: string[]): Promise<number> {
    const action = positionals[1];
    const client = publishClient(v);
    const app = await appId(v);
    const pkg = await packageName(v, undefined);
    const hostVersion = hostVersionOf(v, `releases ${action ?? ""}`.trim());
    if (action === "list") {
        const found = await listReleases(client, app, pkg, hostVersion);
        if (v["json"] as boolean) {
            process.stdout.write(`${JSON.stringify(found, null, 2)}\n`);
            return 0;
        }
        const at = (version: string) =>
            Object.entries(found.channels)
                .filter(([, pointer]) => pointer.version === version)
                .map(([channel, pointer]) => `${channel}(${pointer.rollout})`)
                .sort()
                .join(" ");
        const width = Math.max(7, ...found.versions.map((r) => r.version.length));
        process.stdout.write(`${"VERSION".padEnd(width)}  ${"PUBLISHED".padEnd(24)}  CHANNELS\n`);
        for (const r of found.versions) process.stdout.write(`${r.version.padEnd(width)}  ${(r.publishedAt ?? r.createdAt ?? "").padEnd(24)}  ${at(r.version)}\n`);
        return 0;
    }
    const target = { app, pkg, hostVersion, channel: "" };
    let body: { version?: string; rollout?: number };
    if (action === "promote") {
        const version = pathSegment(required(positionals[2], "releases promote: a version is required"), "a version");
        target.channel = requireName("the channel", required(v["to"], "releases promote: --to is required"));
        body = { version };
    } else if (action === "rollout") {
        target.channel = requireName("--channel", required(v["channel"], "releases rollout: --channel is required"));
        body = { rollout: percentage(required(positionals[2], "releases rollout: a percentage is required"), "releases rollout") };
    } else {
        // a rollback is a new version with the old content: pointers only move forward (docs/updates.md §6.2)
        throw new Error("releases: expected list, rollout or promote");
    }
    const pointer = await movePointer(client, target, body);
    process.stderr.write(`${app}/${pkg}/${hostVersion} ${target.channel} -> ${pointer.version} at rollout ${pointer.rollout}\n`);
    process.stdout.write(`${pointer.version}\n`);
    return 0;
}

function onRetry(message: string): void {
    process.stderr.write(`${message}\n`);
}

function publishClient(v: Values): UpdatesClient {
    return new UpdatesClient({ url: urlOf(v), token: requireToken(TOKEN_ENV), onRetry });
}

function adminClient(v: Values): UpdatesClient {
    return new UpdatesClient({ url: urlOf(v), token: requireToken(ADMIN_TOKEN_ENV), onRetry });
}

async function appId(v: Values): Promise<string> {
    // an empty variable is an unset one: CI systems define what a pipeline declares even when it has no value
    const app = (v["app"] as string | undefined) ?? (process.env["TINYUI_APP"] || projectConfig()?.app);
    return requireName("--app", required(app, `--app is required, or set $TINYUI_APP, or "app" in ${CONFIG_FILE}`));
}

/** The page project the command runs in, when it runs in one: the defaults for --app, --host-version and --url. */
let project: { config: TinyUIConfig | null; error?: Error } = { config: null };

/** Throws what is wrong with ./tinyui.config.json only for a command that turns to it. */
function projectConfig(): TinyUIConfig | null {
    if (project.error) throw project.error;
    return project.config;
}

function hostVersionOf(v: Values, command: string): string {
    const hostVersion = required((v["host-version"] as string | undefined) ?? projectConfig()?.hostVersion, `${command}: --host-version is required, or set "hostVersion" in ${CONFIG_FILE}`);
    if (!isHostVersion(hostVersion)) throw new Error(`--host-version must be a positive integer, got "${hostVersion}"`);
    return hostVersion;
}

function urlOf(v: Values): string {
    return resolveUrl((v["url"] as string | undefined) ?? (process.env[URL_ENV] ? undefined : projectConfig()?.updatesUrl));
}

/** The package is the one being built here unless another is named: `name` in tinyui.config.json is its identity. */
async function packageName(v: Values, positional: string | undefined): Promise<string> {
    const explicit = positional ?? (v["pkg"] as string | undefined);
    if (explicit !== undefined) return requireName("a package name", explicit);
    const config = projectConfig();
    if (config) return config.name;
    return required(undefined, "--pkg is required here; there is no tinyui.config.json in the current directory to take it from");
}

function pathSegment(value: string, what: string): string {
    if (!isPathSegment(value)) throw new Error(`${what} must be a single path segment matching [A-Za-z0-9._-]+, got "${value}"`);
    return value;
}

function percentage(value: string, what: string): number {
    // Number("") and Number(" ") are both 0, which would silently pause a rollout
    const parsed = value.trim() === "" ? NaN : Number(value);
    if (!Number.isInteger(parsed) || parsed < 0 || parsed > 100) throw new Error(`${what} must be an integer from 0 to 100, got "${value}"`);
    return parsed;
}

function required(value: unknown, message: string): string {
    if (typeof value !== "string" || value === "") throw new Error(message);
    return value;
}

async function main(argv: string[]): Promise<number> {
    const command = COMMANDS[argv[0] ?? ""];
    if (!command || argv.includes("--help") || argv.includes("-h")) {
        process.stdout.write(USAGE);
        return argv.includes("--help") || argv.includes("-h") ? 0 : 2;
    }
    const { values, positionals } = parseArgs({ args: argv, allowPositionals: true, options: command.options });
    await useEnvProxy();
    if (await stat(join(process.cwd(), CONFIG_FILE)).then(() => true, () => false)) {
        project = await loadConfig(process.cwd()).then((config) => ({ config }), (error: Error) => ({ config: null, error }));
    }
    return command.run(values, positionals);
}

async function schema(v: { entry?: string; ts?: string; kt?: string; package?: string; object: string; md?: string; json?: string; examples?: string; check: boolean; "node-import": string }): Promise<number> {
    if (!v.entry) throw new Error("schema: --entry is required");
    if (!v.ts && !v.kt && !v.md && !v.json) throw new Error("schema: nothing to generate; pass --ts, --kt, --md and/or --json");
    if (v.kt && !v.package) throw new Error("schema: --kt needs --package");
    if (v.examples && !v.md && !v.json) throw new Error("schema: --examples goes into --md and --json; pass one of them");
    const components = await loadSchema(v.entry);
    const examples = v.examples ? await loadExamples(v.examples, components) : undefined;
    const targets: { file: string; content: string }[] = [];
    if (v.ts) targets.push({ file: v.ts, content: generateTs(components, v["node-import"]) });
    if (v.kt) targets.push({ file: v.kt, content: generateKt(components, v.package!, v.object) });
    if (v.md) targets.push({ file: v.md, content: generateMd(components, examples) });
    if (v.json) targets.push({ file: v.json, content: generateJson(components, examples) });
    let stale = 0;
    for (const t of targets) {
        const current = await readFile(t.file, "utf8").catch(() => null);
        if (current === t.content) continue;
        stale++;
        if (v.check) {
            process.stderr.write(`tinyui: ${t.file} is out of date; run tinyui schema\n`);
        } else {
            await mkdir(dirname(t.file), { recursive: true });
            await writeFile(t.file, t.content);
            process.stdout.write(`${t.file}\n`);
        }
    }
    return v.check && stale > 0 ? 1 : 0;
}

main(process.argv.slice(2)).then(
    (code) => process.exit(code),
    (e: unknown) => {
        process.stderr.write(`tinyui: ${e instanceof Error ? e.message : String(e)}\n`);
        process.exit(1);
    },
);
