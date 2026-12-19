// `tinyui check`: every check a page project can run without a device, in one command (docs/build-chain.md §13).
import { spawn } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { dirname, join, relative, resolve, sep } from "node:path";
import { build } from "./build.ts";
import { generatedFiles, writeStale } from "./generated.ts";

export interface CheckOptions {
    /** Project root, as for `tinyui build`. */
    root: string;
}

export interface CheckProblem {
    /** Which check found it: the generated files could not be made, the build rejected the pages, or tsc the types. */
    step: "generate" | "build" | "typecheck";
    message: string;
}

export interface CheckResult {
    /** Generated files that were out of date and are now written, relative to the root. */
    written: string[];
    /** Generated files that no longer have a source (the strings are gone) and are now removed, relative to the root. */
    removed: string[];
    /** Empty when the project passes. */
    problems: CheckProblem[];
}

/**
 * Brings the generated files up to date, then builds the pages (JS only, into a directory of its own) and runs the
 * project's own `tsc --noEmit` side by side, so one run reports both. The types are checked against the files just
 * written; a project that cannot generate them is reported as that and goes no further.
 */
export async function check(options: CheckOptions): Promise<CheckResult> {
    const root = resolve(options.root);
    const shown = (file: string) => relative(root, file).split(sep).join("/");
    let changed;
    try {
        changed = await writeStale(await generatedFiles(root));
    } catch (e) {
        return { written: [], removed: [], problems: [{ step: "generate", message: messageOf(e) }] };
    }
    const written = changed.filter((f) => f.content !== null).map((f) => shown(f.file));
    const removed = changed.filter((f) => f.content === null).map((f) => shown(f.file));
    const [built, typed] = await Promise.all([buildProblem(root), typecheckProblem(root)]);
    return { written, removed, problems: [built, typed].filter((p) => p !== null) };
}

async function buildProblem(root: string): Promise<CheckProblem | null> {
    const out = await mkdtemp(join(tmpdir(), "tinyui-check-"));
    try {
        await build({ root, out, jsOnly: true, version: "check" });
        return null;
    } catch (e) {
        return { step: "build", message: messageOf(e).replaceAll(root + sep, "") };
    } finally {
        await rm(out, { recursive: true, force: true });
    }
}

/** The project's own TypeScript over its own `tsconfig.json`: the version and settings its editor uses. */
async function typecheckProblem(root: string): Promise<CheckProblem | null> {
    let tsc: string;
    try {
        const manifest = createRequire(join(root, "package.json")).resolve("typescript/package.json");
        const bin = (JSON.parse(await readFile(manifest, "utf8")) as { bin?: { tsc?: string } }).bin?.tsc;
        if (!bin) throw new Error("no tsc");
        tsc = join(dirname(manifest), bin);
    } catch {
        return { step: "typecheck", message: `typescript is not installed in ${root}; add it to devDependencies` };
    }
    const { code, output } = await run(process.execPath, [tsc, "--noEmit", "-p", "tsconfig.json"], root);
    return code === 0 ? null : { step: "typecheck", message: output.trim() || `tsc exited with ${code}` };
}

function run(command: string, args: string[], cwd: string): Promise<{ code: number; output: string }> {
    return new Promise((done, fail) => {
        const child = spawn(command, args, { cwd, stdio: ["ignore", "pipe", "pipe"] });
        let output = "";
        child.stdout.on("data", (chunk: Buffer) => (output += chunk.toString()));
        child.stderr.on("data", (chunk: Buffer) => (output += chunk.toString()));
        child.once("error", fail);
        child.once("close", (code) => done({ code: code ?? 1, output }));
    });
}

function messageOf(e: unknown): string {
    return e instanceof Error ? e.message : String(e);
}
