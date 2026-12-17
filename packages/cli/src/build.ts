import { build as esbuild, type Plugin } from "esbuild";
import { execFile } from "node:child_process";
import { createHash } from "node:crypto";
import { copyFile, mkdir, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, isAbsolute, join, relative, resolve, sep } from "node:path";
import { promisify } from "node:util";
import { isPathSegment } from "./bundle.ts";
import { loadConfig, type TinyUIConfig } from "./config.ts";
import type { PageContract } from "./contracts.ts";
import { DeclarationError, pageDeclarations, type Presentation } from "./declarations.ts";
import { loadI18n } from "./i18n.ts";
import { compileModule, findQjsc } from "./qjsc.ts";
import { analyzePage, RequiresError, type PageRequires } from "./requires.ts";
import { SvgError, svgToIcon } from "./svg.ts";
import { TransformError, transformJsx } from "./transform.ts";
import { compareVersions } from "./version.ts";

const execFileAsync = promisify(execFile);

/** Runtime module name as the engine sees it → output file under `runtime/`; built into the Kotlin library, not into packages (docs/adr-006-hot-updates.md §2.11). */
export const RUNTIME_MODULES = { "tinyui-core": "core", "tinyui-native": "native" } as const;

export interface BuildOptions {
    /** Project root: `tinyui.config.json` lives here, packages resolve from `<root>/node_modules`. */
    root: string;
    /** Output directory; defaults to `<root>/dist`. */
    out?: string;
    /** Path to `qjsc-kmp`; falls back to `TINYUI_QJSC`, the `qjsc-kmp` npm package, then `PATH`. */
    qjsc?: string;
    /** Emit only the ESM sources and skip bytecode; for debugging the transform without an engine build. */
    jsOnly?: boolean;
    /** Package version to record instead of the derived `<createdAt>-<git sha>`. */
    version?: string;
    /** Build time to record instead of now; for reproducible outputs (`pnpm conformance`). */
    createdAt?: string;
}

export interface BuiltModule {
    /** Module name as the engine sees it: `<pkg>/home`, `tinyui-core`. */
    name: string;
    js: string;
    map: string;
    /** First 8 hex digits of the sha256 of the ESM output: pairs a stack trace with its source map (docs/build-chain.md). */
    buildId: string;
    bin?: string;
}

export interface BuildResult {
    pages: BuiltModule[];
    manifest: string;
}

/** `manifest.json` as `tinyui build` writes it (docs/updates.md §1.1). */
export interface Manifest {
    pages: string[];
    /** Module name → output path without extension (`pages/home`); hosts locate `.jsb` / `.js.map` through it. */
    files: Record<string, string>;
    buildIds: Record<string, string>;
    name: string;
    publicKey: string;
    version: string;
    createdAt: string;
    /** Engine commit the bytecode is bound to; empty when built with `jsOnly`. */
    engine: string;
    /** The oldest tinyui the pages run on: the `tinyui-core` they were built against or the CLI that wrote them, whichever is newer (docs/updates.md §1.1). */
    tinyui: string;
    /**
     * Path inside the package → sha256 hex, one entry per file besides `manifest.json`: the keys are the package's
     * files, every other field only says what some of them are (docs/updates.md §1.1). Empty when built with `jsOnly`.
     */
    hashes: Record<string, string>;
    /** Page module name → the host capabilities, http channels and host components it uses (docs/updates.md §1.3). */
    requires: Record<string, PageRequires>;
    /** Page module name → how the host shows it, for pages that are not a plain `screen` (docs/build-chain.md §11); absent when every page is one. */
    presentation?: Record<string, Presentation>;
    /** Page module name → what it takes and hands back (docs/build-chain.md §10); absent when the package exports none. */
    contracts?: Record<string, PageContract>;
    /** The package's strings: the default language and each language's file (docs/build-chain.md §8); absent without strings. */
    i18n?: { default: string; files: Record<string, string> };
    /** The images pages import, as paths inside the package (`assets/<hash>.png`, docs/build-chain.md §12); each is a key of `hashes`. Absent without images. */
    assets?: string[];
}

export async function build(options: BuildOptions): Promise<BuildResult> {
    const root = resolve(options.root);
    const out = resolve(options.out ?? join(root, "dist"));
    const config = await loadConfig(root);
    if (options.version !== undefined && !isPathSegment(options.version)) throw new Error(`version must be a single path segment, got "${options.version}"`);
    const pagesDir = join(root, config.pages);
    const pageNames = await discoverPages(config.name, pagesDir);
    if (pageNames.size === 0) throw new Error(`no pages found under ${pagesDir}`);
    const i18n = await loadI18n(root, config);

    const qjsc = options.jsOnly ? undefined : await findQjsc(options.qjsc);
    if (!options.jsOnly && !qjsc) {
        throw new Error("qjsc-kmp not found: the qjsc-kmp npm package has no binary for this machine or was installed without optional dependencies; pass --qjsc, set TINYUI_QJSC, or put it on PATH (or use --js-only)");
    }

    // read first: a declaration or a contracts file that is refused must leave the previous output as it was
    const presentation = await pagePresentations(pageNames);
    const contracts = config.contracts === undefined ? undefined : await loadContracts(join(root, config.contracts), [...pageNames.keys()]);
    // stale outputs would otherwise be packaged along with the current pages
    await rm(join(out, "pages"), { recursive: true, force: true });
    await rm(join(out, "i18n"), { recursive: true, force: true });
    await rm(join(out, "assets"), { recursive: true, force: true });
    const assets = new Map<string, string>();
    const pages = await bundlePages(root, out, config, pagesDir, pageNames, assets);
    const requires = await pageRequires(pages);
    await finish(root, pages, qjsc);
    const hashes: Record<string, string> = {};
    for (const m of pages) if (m.bin) hashes[relative(out, m.bin).split(sep).join("/")] = createHash("sha256").update(await readFile(m.bin)).digest("hex");
    if (i18n) {
        for (const [locale, path] of i18n.paths) {
            const target = join(out, ...path.split("/"));
            await mkdir(dirname(target), { recursive: true });
            await copyFile(i18n.sources.get(locale)!, target);
            hashes[path] = createHash("sha256").update(await readFile(target)).digest("hex");
        }
    }
    for (const [path, source] of [...assets].sort(([a], [b]) => (a < b ? -1 : 1))) {
        const target = join(out, ...path.split("/"));
        await mkdir(dirname(target), { recursive: true });
        await copyFile(source, target);
        const bytes = await readFile(target);
        hashes[path] = createHash("sha256").update(bytes).digest("hex");
        if (bytes.length > IMAGE_WARN_BYTES) {
            process.stderr.write(`tinyui: warning: ${relative(root, source)} is ${Math.round(bytes.length / 1024)} KB; every image travels with each hot update, keep one under ${IMAGE_WARN_BYTES / 1024} KB\n`);
        }
    }

    const createdAt = options.createdAt ?? new Date().toISOString().replace(/\.\d{3}Z$/, "Z");
    const manifest = join(out, "manifest.json");
    const content: Manifest = {
        pages: pages.map((m) => m.name),
        files: Object.fromEntries(pages.map((m) => [m.name, relative(out, m.js).replace(/\.js$/, "").split(sep).join("/")])),
        buildIds: Object.fromEntries(pages.map((m) => [m.name, m.buildId])),
        name: config.name,
        publicKey: config.publicKey,
        version: options.version ?? `${createdAt.replace(/[-:]/g, "")}-${await gitShortSha(root)}`,
        createdAt,
        engine: pages[0]?.bin ? await engineCommit(pages[0].bin) : "",
        tinyui: await tinyuiVersion(root),
        hashes,
        requires,
        ...(Object.keys(presentation).length > 0 && { presentation }),
        ...(contracts && { contracts }),
        ...(i18n && { i18n: { default: i18n.defaultLocale, files: Object.fromEntries(i18n.paths) } }),
        ...(assets.size > 0 && { assets: [...assets.keys()].sort() }),
    };
    await writeFile(manifest, JSON.stringify(content, null, 2) + "\n");
    return { pages, manifest };
}

/**
 * The runtime modules as bytecode under `<out>/runtime/`, resolved from `<root>/node_modules`; the Kotlin library embeds
 * them (`pnpm runtime`), a package never carries them.
 */
export async function buildRuntime(options: { root: string; out: string; qjsc?: string }): Promise<BuiltModule[]> {
    const root = resolve(options.root);
    const out = resolve(options.out);
    const qjsc = await findQjsc(options.qjsc);
    if (!qjsc) throw new Error("qjsc-kmp not found; pass --qjsc, set TINYUI_QJSC, or put it on PATH");
    await rm(join(out, "runtime"), { recursive: true, force: true });
    const runtime = await bundleRuntime(root, out);
    await finish(root, runtime, qjsc);
    return runtime;
}

/** buildIds, root-relative maps, and bytecode when [qjsc] is given. */
async function finish(root: string, modules: BuiltModule[], qjsc: string | undefined): Promise<void> {
    for (const m of modules) {
        m.buildId = createHash("sha256").update(await readFile(m.js)).digest("hex").slice(0, 8);
        await rootRelativeSources(root, m.map);
        if (!qjsc) continue;
        m.bin = m.js.replace(/\.js$/, ".jsb");
        await compileModule({ qjsc, input: m.js, output: m.bin, name: m.name });
    }
}

/**
 * The contracts `tinyui routes --schema` wrote. The build does not read types itself (that takes the type checker);
 * it only refuses a file that is not about these pages. A page whose props changed since is `routes --check`'s to catch.
 */
async function loadContracts(file: string, pages: string[]): Promise<Record<string, PageContract>> {
    const hint = `run tinyui routes --schema ${file}`;
    let contracts: Record<string, PageContract>;
    try {
        contracts = JSON.parse(await readFile(file, "utf8")) as Record<string, PageContract>;
    } catch (e) {
        throw new Error(`contracts: cannot read ${file} (${(e as Error).message}); ${hint}`);
    }
    const listed = Object.keys(contracts);
    const missing = pages.filter((p) => !listed.includes(p));
    const gone = listed.filter((p) => !pages.includes(p));
    if (missing.length || gone.length) {
        throw new Error(`contracts: ${file} is out of date (${[...missing.map((p) => `no ${p}`), ...gone.map((p) => `${p} is not a page`)].join(", ")}); ${hint}`);
    }
    for (const page of pages) {
        const { params, result } = contracts[page]!;
        const bad = (params === undefined ? "params: missing" : schemaProblem(params, "params")) ?? (result === undefined ? undefined : schemaProblem(result, "result"));
        if (bad) throw new Error(`contracts: ${file} is not what tinyui routes --schema writes (${page} ${bad}); ${hint}`);
    }
    return Object.fromEntries(pages.map((p) => [p, contracts[p]!]));
}

/** Where [schema] is not of the shapes docs/build-chain.md §10 lists; undefined when it is. A hand-edited file is caught here, not on a device. */
function schemaProblem(schema: unknown, at: string): string | undefined {
    if (typeof schema !== "object" || schema === null || Array.isArray(schema)) return `${at}: not a shape`;
    const s = schema as Record<string, unknown>;
    const scalar = (v: unknown) => typeof v === "string" || typeof v === "number" || typeof v === "boolean";
    if ("const" in s) return scalar(s["const"]) ? undefined : `${at}.const: not a string, number or boolean`;
    if ("enum" in s) return Array.isArray(s["enum"]) && s["enum"].every(scalar) ? undefined : `${at}.enum: not a list of strings, numbers or booleans`;
    if ("anyOf" in s) {
        if (!Array.isArray(s["anyOf"]) || s["anyOf"].length === 0) return `${at}.anyOf: not a list of shapes`;
        for (const [i, branch] of s["anyOf"].entries()) { const bad = schemaProblem(branch, `${at}.anyOf[${i}]`); if (bad) return bad; }
        return undefined;
    }
    switch (s["type"]) {
        case "string": case "number": case "boolean": case "null": return undefined;
        case "array": return schemaProblem(s["items"], `${at}.items`);
        case "object": {
            if (s["additionalProperties"] !== undefined) { const bad = schemaProblem(s["additionalProperties"], `${at}.additionalProperties`); if (bad) return bad; }
            if (s["properties"] === undefined) return s["additionalProperties"] === undefined ? `${at}: an object needs properties or additionalProperties` : undefined;
            if (typeof s["properties"] !== "object" || s["properties"] === null || Array.isArray(s["properties"])) return `${at}.properties: not an object`;
            if (!Array.isArray(s["required"]) || !s["required"].every((r) => typeof r === "string")) return `${at}.required: not a list of names`;
            for (const [name, property] of Object.entries(s["properties"])) { const bad = schemaProblem(property, `${at}.properties.${name}`); if (bad) return bad; }
            return undefined;
        }
        default: return `${at}.type: ${JSON.stringify(s["type"])} is not a type`;
    }
}

/** What each page declares about how it is shown; every page is read before failing, as with [pageRequires]. */
async function pagePresentations(pages: Map<string, string>): Promise<Record<string, Presentation>> {
    const presentation: Record<string, Presentation> = {};
    const failures: string[] = [];
    for (const [name, file] of pages) {
        try {
            const declared = pageDeclarations(file, await readFile(file, "utf8")).presentation;
            if (declared !== "screen") presentation[name] = declared;
        } catch (e) {
            if (!(e instanceof DeclarationError)) throw e;
            failures.push(e.message);
        }
    }
    if (failures.length) throw new DeclarationError(failures.join("\n"));
    return presentation;
}

/** Every page's host usage; all pages are checked before failing, so one build reports every violation. */
async function pageRequires(pages: BuiltModule[]): Promise<Record<string, PageRequires>> {
    const requires: Record<string, PageRequires> = {};
    const failures: string[] = [];
    for (const page of pages) {
        try {
            requires[page.name] = analyzePage(page.name, await readFile(page.js, "utf8"));
        } catch (e) {
            if (!(e instanceof RequiresError)) throw e;
            failures.push(e.message);
        }
    }
    if (failures.length) throw new RequiresError(failures.join("\n"));
    return requires;
}

/** Page name (`<package>/<path under the pages directory>`) → source file, sorted by name. */
export async function discoverPages(pkg: string, pagesDir: string): Promise<Map<string, string>> {
    const found = new Map<string, string>();
    let entries;
    try {
        entries = await readdir(pagesDir, { recursive: true, withFileTypes: true });
    } catch {
        return found;
    }
    for (const e of entries) {
        if (!e.isFile() || !/\.tsx?$/.test(e.name) || e.name.endsWith(".d.ts")) continue;
        const file = join(e.parentPath, e.name);
        const path = relative(pagesDir, file).replace(/\.tsx?$/, "").split(sep).join("/");
        // the page path reaches devices as URL segments, where it has to survive three implementations of
        // percent-encoding; the charset is the same one versions and package names are held to (docs/updates.md §6.1)
        for (const segment of path.split("/")) {
            if (!isPathSegment(segment)) throw new Error(`page ${file}: "${segment}" must match [A-Za-z0-9._-]+; a page path becomes a URL segment when the package is served`);
        }
        const name = `${pkg}/${path}`;
        const clash = found.get(name);
        if (clash) throw new Error(`page ${name} has two sources: ${clash} and ${file}`);
        found.set(name, file);
    }
    return new Map([...found].sort(([a], [b]) => (a < b ? -1 : 1)));
}

async function bundleRuntime(root: string, out: string): Promise<BuiltModule[]> {
    const built: BuiltModule[] = [];
    for (const [name, file] of Object.entries(RUNTIME_MODULES)) {
        const outfile = join(out, "runtime", file + ".js");
        await mkdir(dirname(outfile), { recursive: true });
        await esbuild({
            ...common(root),
            entryPoints: [name],
            outfile,
            external: Object.keys(RUNTIME_MODULES).filter((m) => m !== name),
        });
        built.push({ name, js: outfile, map: outfile + ".map", buildId: "" });
    }
    return built;
}

async function bundlePages(root: string, out: string, config: TinyUIConfig, pagesDir: string, pages: Map<string, string>, assets: Map<string, string>): Promise<BuiltModule[]> {
    const outdir = join(out, "pages");
    const prefix = `${config.name}/`;
    await esbuild({
        ...common(root),
        entryPoints: [...pages].map(([name, file]) => ({ in: file, out: name.slice(prefix.length) })),
        outdir,
        outbase: pagesDir,
        // the project's tsconfig says react-jsx for type checking; the output is classic h() regardless
        tsconfigRaw: { compilerOptions: { jsx: "react", jsxFactory: "h", jsxFragmentFactory: "Fragment" } },
        jsx: "transform",
        jsxFactory: "h",
        jsxFragment: "Fragment",
        inject: [JSX_SHIM],
        plugins: [pagePlugin(assets)],
    });
    return [...pages.keys()].map((name) => {
        const js = join(outdir, name.slice(prefix.length) + ".js");
        return { name, js, map: js + ".map", buildId: "" };
    });
}

/** esbuild writes `sources` relative to the map; the runtime and offline symbolication want paths from the project root. */
async function rootRelativeSources(root: string, mapFile: string): Promise<void> {
    const map = JSON.parse(await readFile(mapFile, "utf8")) as { sources: string[] };
    map.sources = map.sources.map((s) => {
        // a bare scheme (`tinyui:jsx-shim`) stays; an absolute path (`/x` or `C:\x`) or a map-relative one becomes root-relative
        if (!isAbsolute(s) && /^[a-z][a-z0-9+.-]*:/i.test(s)) return s;
        return relative(root, resolve(dirname(mapFile), s)).split(sep).join("/");
    });
    await writeFile(mapFile, JSON.stringify(map));
}

/** Engine commit from the bytecode file header (quickjs-kmp `native/shim/quickjs_kmp.c`, `kmp_bc_header`). */
async function engineCommit(bin: string): Promise<string> {
    const bytes = await readFile(bin);
    if (bytes.subarray(0, 4).toString("latin1") !== "QJKB" || bytes.length < 52) throw new Error(`${bin} is not quickjs-kmp bytecode`);
    const commit = bytes.subarray(12, 52).toString("latin1");
    if (!/^[0-9a-f]{40}$/.test(commit)) throw new Error(`${bin}: unexpected engine commit in the bytecode header`);
    return commit;
}

/** The oldest tinyui the pages run on: the runtime they were built against, or this CLI if newer, since the file layout it writes is read by a library of the same version or later. */
async function tinyuiVersion(root: string): Promise<string> {
    const core = await coreVersion(root);
    const cli = (JSON.parse(await readFile(new URL("../package.json", import.meta.url), "utf8")) as { version: string }).version;
    return compareVersions(cli, core) > 0 ? cli : core;
}

async function coreVersion(root: string): Promise<string> {
    // the package's exports map hides package.json, so walk up from a file it does export
    let dir = dirname(createRequire(join(root, "package.json")).resolve("tinyui-core"));
    for (;;) {
        const pkg = JSON.parse(await readFile(join(dir, "package.json"), "utf8").catch(() => "{}")) as { name?: string; version?: string };
        if (pkg.name === "tinyui-core" && pkg.version) return pkg.version;
        const parent = dirname(dir);
        if (parent === dir) throw new Error("cannot find the version of tinyui-core");
        dir = parent;
    }
}

async function gitShortSha(root: string): Promise<string> {
    try {
        const { stdout } = await execFileAsync("git", ["rev-parse", "--short=12", "HEAD"], { cwd: root });
        return stdout.trim() || "nogit";
    } catch {
        return "nogit";
    }
}

const JSX_SHIM = "tinyui:jsx-shim";
const TSX = /\.tsx$/;

/** Images a page may import (docs/build-chain.md §12): the formats Image decodes on both platforms. */
const IMAGE = /\.(png|jpe?g|webp)$/i;

/** Above this an image still builds, with a warning: it is downloaded again with every hot update of the package. */
const IMAGE_WARN_BYTES = 200 * 1024;

/**
 * Where an imported image lives inside the package: named by its content so the same file imported twice is one
 * asset, and a changed file is a new name (no stale cache under the old one).
 */
async function assetPath(file: string): Promise<string> {
    const hash = createHash("sha256").update(await readFile(file)).digest("hex").slice(0, 16);
    const ext = file.slice(file.lastIndexOf(".") + 1).toLowerCase().replace("jpeg", "jpg");
    return `assets/${hash}.${ext}`;
}

/**
 * `inject` wants a module; this serves one in memory so pages get `h` / `Fragment` from the runtime module. Images the
 * pages import are collected into [assets] (package path → source file) for the build to copy.
 */
const pagePlugin = (assets: Map<string, string>): Plugin => ({
    name: "tinyui-pages",
    setup(api) {
        // docs/build-chain.md §12: an image file is the `src` Image takes, a reference into this package
        api.onLoad({ filter: IMAGE }, async (args) => {
            const path = await assetPath(args.path);
            assets.set(path, args.path);
            return { contents: `export default ${JSON.stringify(`asset:${path}`)};`, loader: "js" };
        });
        api.onResolve({ filter: /^tinyui:jsx-shim$/ }, (args) => ({ path: args.path, namespace: "tinyui" }));
        // docs/components.md §3: an SVG file is the icon string Icon takes, checked here rather than on the device
        api.onLoad({ filter: /\.svg$/ }, async (args) => {
            try {
                return { contents: `export default ${JSON.stringify(svgToIcon(await readFile(args.path, "utf8")))};`, loader: "js" };
            } catch (e) {
                if (e instanceof SvgError) return { errors: [{ text: `${e.message} (an icon is a single-colour SVG: docs/components.md §3)`, location: { file: args.path } }] };
                throw e;
            }
        });
        // Runtime modules stay bare specifiers and are pure, so a page that never uses JSX keeps no import of h
        api.onResolve({ filter: /^tinyui-(core|native)$/ }, (args) => ({ path: args.path, external: true, sideEffects: false }));
        api.onLoad({ filter: /.*/, namespace: "tinyui" }, () => ({
            contents: 'export { h, Fragment, thunk } from "tinyui-core";',
            loader: "js",
        }));
        // docs/jsx-transform.md: wrap dynamic attributes before esbuild turns JSX into h()
        api.onLoad({ filter: TSX }, async (args) => {
            const source = await readFile(args.path, "utf8");
            try {
                // the map's `source` is resolved against the file's directory, so it has to be the absolute path
                const { code, map } = transformJsx(args.path, source);
                const inline = Buffer.from(map).toString("base64");
                return { contents: `${code}\n//# sourceMappingURL=data:application/json;base64,${inline}`, loader: "tsx" };
            } catch (e) {
                if (e instanceof TransformError) {
                    return { errors: [{ text: e.message.slice(e.message.indexOf(": ") + 2), location: { file: args.path, line: e.line, column: e.column - 1 } }] };
                }
                throw e;
            }
        });
    },
});

function common(root: string) {
    return {
        absWorkingDir: root,
        bundle: true,
        format: "esm" as const,
        platform: "neutral" as const,
        // "neutral" reads no package.json entry field by itself, so a package without `exports` would not resolve.
        // `module` before `main`: the ES build when a package has both; a CommonJS-only package is wrapped by esbuild
        mainFields: ["module", "main"],
        target: "esnext",
        sourcemap: true as const,
        logLevel: "silent" as const,
        splitting: false,
        treeShaking: true,
        legalComments: "none" as const,
    };
}
