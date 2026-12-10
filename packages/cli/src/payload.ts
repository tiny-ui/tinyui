import { mkdir, mkdtemp, rename, rm, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { isPathSegment } from "./bundle.ts";

/** The part of a manifest that says which files a package carries besides `manifest.json` (docs/updates.md §1.1). */
export interface PayloadManifest {
    pages: string[];
    files: Record<string, string>;
    hashes: Record<string, string>;
    i18n?: { default: string; files: Record<string, string> };
    assets?: string[];
}

/**
 * Every file of the package besides `manifest.json`: the keys of `hashes`, each a plain relative path. What else the
 * manifest says about a file (a page's bytecode, a language's strings, an image) names one of them; a manifest where
 * it names a file `hashes` does not hold is refused (docs/updates.md §1.1).
 */
export function payload(manifest: PayloadManifest): string[] {
    const paths = Object.keys(manifest.hashes);
    for (const path of paths) requirePackagePath(path);
    const clash = clashingPath(paths);
    if (clash) throw new Error(`"hashes" lists ${clash}: a package cannot hold that file`);
    const missing = namedFiles(manifest).filter((path) => !Object.hasOwn(manifest.hashes, path));
    if (missing.length > 0) {
        throw new Error(`the manifest names ${missing.join(", ")}, which "hashes" does not list; rebuild the package with a current tinyui-cli`);
    }
    return paths;
}

/**
 * The first path of [paths] a package directory cannot hold beside the others: `manifest.json` itself, which the
 * signature covers instead, or a file that another path needs as a directory (`pages/home` and `pages/home/x.jsb`).
 */
function clashingPath(paths: string[]): string | undefined {
    if (paths.includes("manifest.json")) return "manifest.json";
    // the manifest is always there as a file, listed or not
    const files = new Set([...paths, "manifest.json"]);
    for (const path of paths) {
        const segments = path.split("/");
        for (let i = 1; i < segments.length; i++) {
            const parent = segments.slice(0, i).join("/");
            if (files.has(parent)) return `both ${parent} and ${path}`;
        }
    }
    return undefined;
}

/** The files the manifest's other fields point at: each page's bytecode, each language's strings, each image. */
function namedFiles(manifest: PayloadManifest): string[] {
    return [
        ...manifest.pages.map((module) => `${manifest.files[module]}.jsb`),
        ...Object.values(manifest.i18n?.files ?? {}),
        ...(manifest.assets ?? []),
    ];
}

/** A path inside a package is a URL path once served: plain relative segments only. */
function requirePackagePath(path: string): string {
    if (!path.split("/").every(isPathSegment)) throw new Error(`"${path}": every segment must match [A-Za-z0-9._-]+ to survive the delivery URL`);
    return path;
}

/**
 * Makes [out] hold exactly [files], a host's embedded package directory (`tinyui pull`, `tinyui embed`). Assembled
 * beside [out] and swapped in: a failure at any step leaves the previous package in place.
 */
export async function replaceDir(out: string, files: Map<string, Uint8Array>): Promise<void> {
    await mkdir(dirname(out), { recursive: true });
    const staging = await mkdtemp(`${out}.incoming-`);
    const backup = `${staging}.previous`;
    let moved = false;
    try {
        for (const [path, bytes] of files) {
            await mkdir(dirname(join(staging, path)), { recursive: true });
            await writeFile(join(staging, path), bytes);
        }
        moved = await rename(out, backup).then(() => true, (e: NodeJS.ErrnoException) => {
            if (e.code === "ENOENT") return false;
            throw e;
        });
        await rename(staging, out);
    } catch (e) {
        if (moved) await rename(backup, out).catch(() => {});
        await rm(staging, { recursive: true, force: true });
        throw e;
    }
    // the new package is in place; a backup that will not go away is litter, not a failure
    await rm(backup, { recursive: true, force: true }).catch(() => {});
}
