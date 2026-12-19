// A task is a directory under tasks/: what the agent is asked (PROMPT.md), the test that decides whether the page
// it wrote works (check.test.ts, never shown to the agent), a reference solution, and wrong answers that must fail.
import { readdir, readFile, stat } from "node:fs/promises";
import { join } from "node:path";

export const EVALS = join(import.meta.dirname, "..");

export interface Task {
    id: string;
    dir: string;
    /** What the agent is told, word for word. */
    prompt: string;
    /** The test that grades the workspace; it finds the workspace in $TINYUI_EVAL_WORKSPACE. */
    check: string;
}

const isDir = (path: string) => stat(path).then((s) => s.isDirectory(), () => false);

export async function loadTasks(only?: string[]): Promise<Task[]> {
    const root = join(EVALS, "tasks");
    const ids = (await readdir(root)).sort();
    const unknown = (only ?? []).filter((id) => !ids.includes(id));
    if (unknown.length) throw new Error(`no such task: ${unknown.join(", ")} (there are ${ids.join(", ")})`);
    const tasks: Task[] = [];
    for (const id of ids) {
        if (only && !only.includes(id)) continue;
        const dir = join(root, id);
        if (!(await isDir(dir))) continue;
        tasks.push({ id, dir, prompt: (await readFile(join(dir, "PROMPT.md"), "utf8")).trim(), check: join(dir, "check.test.ts") });
    }
    return tasks;
}

/**
 * The wrong answers of [task], each a directory `broken/<step>-<what>` laid over the starter like the solution is.
 * `<step>` is the first check that must reject it: the name records where that mistake is caught today.
 */
export async function brokenAnswers(task: Task): Promise<{ name: string; dir: string; step: "typecheck" | "build" | "behaviour" }[]> {
    const root = join(task.dir, "broken");
    const names = await readdir(root).catch(() => [] as string[]);
    const out = [];
    for (const name of names.sort()) {
        const step = name.split("-")[0];
        if (step !== "typecheck" && step !== "build" && step !== "behaviour") throw new Error(`${task.id}/broken/${name}: the name must start with typecheck-, build- or behaviour-`);
        if (await isDir(join(root, name))) out.push({ name, dir: join(root, name), step: step as "typecheck" | "build" | "behaviour" });
    }
    return out;
}
