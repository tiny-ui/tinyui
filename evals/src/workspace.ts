// Workspaces: the page project a task is worked in. Two kinds, with the same files and different packages.
// A local one sits under evals/.work and resolves tinyui-* from this repository as it is now: for checking the tasks
// themselves. A packed one is installed from `pnpm pack` tarballs somewhere outside any repository: what an agent gets,
// with nothing around it that a real page project would not have.
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { cp, mkdir, readdir, readFile, rm, stat, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { EVALS, type Task } from "./tasks.ts";

const STARTER = join(EVALS, "starter");
const exists = (path: string) => stat(path).then(() => true, () => false);

export interface Ran {
    code: number | null;
    /** stdout and stderr, in the order they came. */
    output: string;
    timedOut: boolean;
}

export function run(command: string, args: string[], options: { cwd: string; env?: NodeJS.ProcessEnv; timeoutMs?: number; onOutput?: (chunk: string) => void }): Promise<Ran> {
    return new Promise((done, fail) => {
        const child = spawn(command, args, { cwd: options.cwd, env: options.env ?? process.env, stdio: ["ignore", "pipe", "pipe"] });
        let output = "";
        let timedOut = false;
        const take = (chunk: Buffer) => { const text = chunk.toString(); output += text; options.onOutput?.(text); };
        child.stdout.on("data", take);
        child.stderr.on("data", take);
        const timer = options.timeoutMs === undefined ? undefined : setTimeout(() => { timedOut = true; child.kill("SIGKILL"); }, options.timeoutMs);
        child.on("error", fail);
        child.on("close", (code) => { clearTimeout(timer); done({ code, output, timedOut }); });
    });
}

/** Lays the starter, the task's own starter files and then [overlays] (a solution, a broken answer, a condition) into [dir]. */
export async function fill(dir: string, task: Task, overlays: string[] = [], keep: string[] = []): Promise<void> {
    for (const source of [STARTER, join(task.dir, "starter"), ...overlays]) {
        if (!(await exists(source))) continue;
        await cp(source, dir, { recursive: true, filter: (from) => !keep.some((name) => from === join(source, name)) });
    }
}

/** A fresh workspace under evals/.work, using this repository's packages. */
export async function localWorkspace(task: Task, label: string, overlays: string[] = []): Promise<string> {
    const dir = join(EVALS, ".work", task.id, label);
    await rm(dir, { recursive: true, force: true });
    await mkdir(dir, { recursive: true });
    await fill(dir, task, overlays);
    return dir;
}

/**
 * Packs tinyui-core, tinyui-native and tinyui-cli of the checkout at [repo] and installs them, with the starter's
 * other dependencies, into a directory under [cache] that workspaces are then copied from. Reused while the tarballs
 * are byte for byte the same.
 */
export async function packedTemplate(repo: string, cache: string, log: (line: string) => void): Promise<string> {
    const tarballs = join(cache, "tarballs");
    await rm(tarballs, { recursive: true, force: true });
    await mkdir(tarballs, { recursive: true });
    log(`building and packing the packages of ${repo}`);
    for (const args of [["build"], ["--filter", "tinyui-core", "--filter", "tinyui-native", "--filter", "tinyui-cli", "pack", "--pack-destination", tarballs]]) {
        const ran = await run("pnpm", args, { cwd: repo });
        if (ran.code !== 0) throw new Error(`pnpm ${args.join(" ")} failed in ${repo}:\n${ran.output}`);
    }
    const files = (await readdir(tarballs)).filter((f) => f.endsWith(".tgz")).sort();
    const tarball = (name: string) => {
        const file = files.find((f) => f.startsWith(`${name}-`));
        if (!file) throw new Error(`no tarball of ${name} in ${tarballs}`);
        return join(tarballs, file);
    };
    const hash = createHash("sha256");
    for (const f of files) hash.update(await readFile(join(tarballs, f)));
    const id = hash.digest("hex").slice(0, 12);
    const template = join(cache, `template-${id}`);
    if (await exists(join(template, ".ready"))) return template;

    await rm(template, { recursive: true, force: true });
    await mkdir(template, { recursive: true });
    const manifest = JSON.parse(await readFile(join(STARTER, "package.json"), "utf8")) as { dependencies: Record<string, string>; devDependencies: Record<string, string>; pnpm?: unknown };
    // kept next to the template, not in it: a workspace stays installable, and holds nothing a project would not
    const kept = join(cache, `packages-${id}`);
    await rm(kept, { recursive: true, force: true });
    await mkdir(kept, { recursive: true });
    for (const name of ["tinyui-core", "tinyui-native", "tinyui-cli"]) await cp(tarball(name), join(kept, `${name}.tgz`));
    manifest.dependencies["tinyui-core"] = `file:${join(kept, "tinyui-core.tgz")}`;
    manifest.dependencies["tinyui-native"] = `file:${join(kept, "tinyui-native.tgz")}`;
    manifest.devDependencies["tinyui-cli"] = `file:${join(kept, "tinyui-cli.tgz")}`;
    // tinyui-native names tinyui-core by version; it must get this build, not one from the registry
    manifest.pnpm = { overrides: { "tinyui-core": `file:${join(kept, "tinyui-core.tgz")}` }, onlyBuiltDependencies: ["esbuild"] };
    await writeFile(join(template, "package.json"), JSON.stringify(manifest, null, 2) + "\n");
    log(`installing into ${template}`);
    const installed = await run("pnpm", ["install"], { cwd: template });
    if (installed.code !== 0) throw new Error(`pnpm install failed in ${template}:\n${installed.output}`);
    await writeFile(join(template, ".ready"), "");
    return template;
}

/** A workspace for an agent: the template's installed packages, then the task's files and the condition's. */
export async function packedWorkspace(template: string, dir: string, task: Task, overlays: string[]): Promise<void> {
    await rm(dir, { recursive: true, force: true });
    await mkdir(join(dir, ".."), { recursive: true });
    // a clone where the file system has them (APFS, btrfs): node_modules is thousands of files
    const copied = await run("cp", process.platform === "darwin" ? ["-cR", template, dir] : ["-R", "--reflink=auto", template, dir], { cwd: join(dir, "..") });
    if (copied.code !== 0) await cp(template, dir, { recursive: true, verbatimSymlinks: true });
    await rm(join(dir, ".ready"), { force: true });
    // the template's package.json is the one that names the installed tarballs
    await fill(dir, task, overlays, ["package.json"]);
}
