// Grades a workspace against a task: does it typecheck, does it build, does the page behave. The first two are the
// project's own tools, run as the project would; the third is the task's hidden test driving the built page in node.
//
// Between the two, each built page is linked with the tinyui-core and tinyui-native its workspace installed, into one
// file of its own. On a device every page runs in an engine of its own, with a runtime of its own; one file a page is
// what lets a test open several in one process and still give each a runtime nothing has touched.
import { readdir, readFile, rm } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";
import type { Task } from "./tasks.ts";
import { run } from "./workspace.ts";

export interface Step {
    ok: boolean;
    /** What the tool printed, cut to its end when long. */
    output: string;
}

export interface Grade {
    typecheck: Step;
    build: Step;
    /** Skipped (not ok, empty output) when the build failed: there is no page to run. */
    behaviour: Step;
    pass: boolean;
}

const tail = (text: string, max = 6000) => (text.length > max ? `…${text.slice(-max)}` : text);

/** The directory of package [name] as [workspace] resolves it. */
async function packageDir(workspace: string, name: string): Promise<string> {
    let dir = dirname(createRequire(join(workspace, "package.json")).resolve(name));
    for (;;) {
        const manifest = await readFile(join(dir, "package.json"), "utf8").then((t) => JSON.parse(t) as { name?: string }, () => null);
        if (manifest?.name === name) return dir;
        const parent = dirname(dir);
        if (parent === dir) throw new Error(`cannot find the directory of ${name} from ${workspace}`);
        dir = parent;
    }
}

export async function grade(workspace: string, task: Task): Promise<Grade> {
    const tsc = join(await packageDir(workspace, "typescript"), "bin", "tsc");
    const tinyui = join(await packageDir(workspace, "tinyui-cli"), "dist", "bin.js");
    const out = join(workspace, ".eval");
    await rm(out, { recursive: true, force: true });

    const checked = await run(process.execPath, [tsc, "-p", "tsconfig.json", "--noEmit", "--pretty", "false"], { cwd: workspace, timeoutMs: 120_000 });
    const typecheck = { ok: checked.code === 0, output: tail(checked.output) };

    // sources only: bytecode says nothing more about whether the page is right
    const built = await run(process.execPath, [tinyui, "build", "--js-only", "--out", join(out, "dist")], { cwd: workspace, timeoutMs: 120_000 });
    const build = { ok: built.code === 0, output: tail(built.output) };

    let behaviour: Step = { ok: false, output: "" };
    if (build.ok) {
        const pages = (await readdir(join(out, "dist", "pages"))).filter((f) => f.endsWith(".js")).map((f) => join(out, "dist", "pages", f));
        // the bundler the CLI itself builds pages with
        const esbuild = createRequire(join(dirname(dirname(tinyui)), "package.json"))("esbuild") as { build(options: Record<string, unknown>): Promise<unknown> };
        try {
            // ignoreAnnotations: the runtime announces itself to the host as it loads (`globalThis.__tinyui`), which its
            // package.json's `sideEffects: false` would let the bundler drop from a page that imports only components
            await esbuild.build({ entryPoints: pages, outdir: join(out, "linked"), bundle: true, format: "esm", platform: "neutral", mainFields: ["module", "main"], ignoreAnnotations: true, absWorkingDir: workspace, logLevel: "silent" });
        } catch (e) {
            return { typecheck, build, behaviour: { ok: false, output: tail(`could not link the built pages with the runtime:\n${(e as Error).message}`) }, pass: false };
        }
        // NODE_TEST_CONTEXT is how a test runner tells its children they are part of its run: left in, a check started
        // from this package's own tests reports to nobody and exits 0 whatever happened
        const { NODE_TEST_CONTEXT: _, ...env } = process.env;
        const tested = await run(process.execPath, ["--test", "--test-reporter=spec", task.check], {
            cwd: workspace,
            env: { ...env, TINYUI_EVAL_WORKSPACE: workspace, NODE_NO_WARNINGS: "1" },
            timeoutMs: 120_000,
        });
        // a run that ran no test is a check that did not load, not a pass
        const ran = /^ℹ tests (\d+)/m.exec(tested.output);
        behaviour = { ok: tested.code === 0 && !tested.timedOut && Number(ran?.[1] ?? 0) > 0, output: tail(tested.output) };
        return { typecheck, build, behaviour, pass: typecheck.ok && build.ok && behaviour.ok };
    }
    return { typecheck, build, behaviour, pass: typecheck.ok && build.ok && behaviour.ok };
}
