// `pnpm conformance` / `pnpm conformance:check`: one real package, built and bundled by this CLI, that the CLI, the
// runtime and the Gradle plugin all test against (packages/cli/test/fixtures/conformance/README.md). What a package
// carries is the keys of its manifest's `hashes` (docs/updates.md §1.1); a side that downloads, verifies or embeds less
// than that fails on this package, whatever kind of file was added.
import { createHash } from "node:crypto";
import { mkdtemp, readdir, readFile, rm, writeFile, mkdir } from "node:fs/promises";
import { tmpdir } from "node:os";
import { dirname, join, relative, sep } from "node:path";
import { build } from "../src/build.ts";
import { bundle } from "../src/bundle.ts";
import { verify } from "../src/keys.ts";

const flag = process.argv[2];
if (flag !== undefined && flag !== "--check") {
    process.stderr.write("usage: node scripts/conformance.ts [--check]\n");
    process.exit(2);
}

const repo = join(import.meta.dirname, "../../..");
const project = join(import.meta.dirname, "../test/fixtures/conformance");
/** The channel layout `tinyui bundle` writes: `<name>/<hostVersion>/current.json` and `<name>/<hostVersion>/<version>/…`. */
const served = join(repo, "testdata/package");
const kotlin = join(repo, "updates/src/commonTest/kotlin/app/tinyui/updates/ConformancePackage.kt");
const HOST_VERSION = "1";
// fixed, so the output changes only when what the CLI produces does
const VERSION = "conformance";
const CREATED_AT = "2026-01-01T00:00:00Z";
/**
 * A file only `hashes` names, added to the build before bundling: it stands for a kind of file no manifest field knows
 * yet. A side that rebuilds the list from pages, i18n and assets instead of taking the keys of `hashes` misses it.
 */
const UNTYPED = { path: "data/untyped.bin", bytes: Buffer.from("a file no manifest field names\n") };

const work = await mkdtemp(join(tmpdir(), "tinyui-conformance-"));
try {
    const dist = join(work, "dist");
    const built = await build({ root: project, out: dist, version: VERSION, createdAt: CREATED_AT });
    await mkdir(dirname(join(dist, UNTYPED.path)), { recursive: true });
    await writeFile(join(dist, UNTYPED.path), UNTYPED.bytes);
    const written = JSON.parse(await readFile(built.manifest, "utf8")) as { hashes: Record<string, string> };
    written.hashes[UNTYPED.path] = createHash("sha256").update(UNTYPED.bytes).digest("hex");
    await writeFile(built.manifest, JSON.stringify(written, null, 2) + "\n");
    const result = await bundle({ dist, hostVersion: HOST_VERSION, signingKey: join(project, "signing-key.pem"), out: join(work, "ota") });
    const fresh = await tree(join(work, "ota"));
    const manifestPath = posix(relative(join(work, "ota"), result.manifest));
    const pointerPath = posix(relative(join(work, "ota"), result.pointer));
    const committed = await tree(served).catch(() => new Map<string, Buffer>());

    // an ECDSA signature differs on every run: while the manifest is the same, the committed pointer still signs it
    const committedManifest = committed.get(manifestPath);
    const committedPointer = committed.get(pointerPath);
    if (committedManifest?.equals(fresh.get(manifestPath)!) && committedPointer) fresh.set(pointerPath, committedPointer);

    const manifest = JSON.parse(fresh.get(manifestPath)!.toString("utf8")) as { name: string; publicKey: string; engine: string; tinyui: string };
    const pointer = JSON.parse(fresh.get(pointerPath)!.toString("utf8")) as { signature: string };
    if (!verify(manifest.publicKey, fresh.get(manifestPath)!, pointer.signature)) throw new Error(`${pointerPath} does not sign ${manifestPath}`);

    const kt = kotlinSource(manifest, fresh);
    if (flag === "--check") {
        const stale = [...new Set([...fresh.keys(), ...committed.keys()])].filter((path) => !committed.get(path)?.equals(fresh.get(path) ?? Buffer.alloc(0)) || !fresh.has(path));
        const currentKt = await readFile(kotlin, "utf8").catch(() => "");
        if (stale.length > 0 || currentKt !== kt) {
            process.stderr.write(`testdata/package is out of date (${[...stale, ...(currentKt !== kt ? [relative(repo, kotlin)] : [])].join(", ")}); run pnpm conformance\n`);
            process.exit(1);
        }
    } else {
        await rm(served, { recursive: true, force: true });
        for (const [path, bytes] of fresh) {
            await mkdir(dirname(join(served, path)), { recursive: true });
            await writeFile(join(served, path), bytes);
        }
        await writeFile(kotlin, kt);
    }
} finally {
    await rm(work, { recursive: true, force: true });
}

/** Every file under [dir], by its `/`-separated path relative to it. */
async function tree(dir: string): Promise<Map<string, Buffer>> {
    const files = new Map<string, Buffer>();
    for (const entry of await readdir(dir, { recursive: true, withFileTypes: true })) {
        if (!entry.isFile()) continue;
        const file = join(entry.parentPath, entry.name);
        files.set(posix(relative(dir, file)), await readFile(file));
    }
    return new Map([...files].sort(([a], [b]) => (a < b ? -1 : 1)));
}

function posix(path: string): string {
    return path.split(sep).join("/");
}

/** The served files for the runtime's common tests, which cannot read the repository on every platform. */
function kotlinSource(manifest: { name: string; publicKey: string; engine: string; tinyui: string }, files: Map<string, Buffer>): string {
    const entries = [...files].map(([path, bytes]) => `        "${path}" to "${bytes.toString("base64")}",`).join("\n");
    return `// Generated by \`pnpm conformance\` from packages/cli/test/fixtures/conformance; do not edit.
package app.tinyui.updates

/** The conformance package as a channel serves it (testdata/package): built and bundled by the CLI of this commit. */
internal object ConformancePackage {
    const val NAME = "${manifest.name}"
    const val HOST_VERSION = "${HOST_VERSION}"
    const val VERSION = "${VERSION}"
    const val PUBLIC_KEY = "${manifest.publicKey}"
    const val ENGINE = "${manifest.engine}"
    const val TINYUI = "${manifest.tinyui}"

    /** Path on the channel (\`<name>/<hostVersion>/current.json\`, \`<name>/<hostVersion>/<version>/…\`) → the bytes, base64. */
    val SERVED: Map<String, String> = mapOf(
${entries}
    )
}
`;
}
