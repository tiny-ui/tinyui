// Sets two runs side by side, task by task: `node src/compare.ts <label> <label>`. Passes out of runs, and what a
// run took on average. Void runs are left out, as in each run's own summary.
import { readdir, readFile } from "node:fs/promises";
import { join } from "node:path";
import type { Grade } from "./grade.ts";
import { EVALS } from "./tasks.ts";
import type { AgentRun } from "./transcript.ts";

interface Result {
    task: string;
    model: string;
    agent: AgentRun | null;
    grade: Grade;
}

async function load(label: string): Promise<Result[]> {
    const dir = join(EVALS, "results", label);
    const files = (await readdir(dir)).filter((f) => f.endsWith(".json") && f !== "summary.json");
    const all = await Promise.all(files.map(async (f) => JSON.parse(await readFile(join(dir, f), "utf8")) as Result));
    return all.filter((r) => r.agent?.outcome !== "void");
}

const mean = (runs: Result[], of: (a: AgentRun) => number) => (runs.length === 0 ? NaN : runs.reduce((sum, r) => sum + (r.agent ? of(r.agent) : 0), 0) / runs.length);
const cell = (runs: Result[]) => (runs.length === 0 ? "-" : `${runs.filter((r) => r.grade.pass).length}/${runs.length}`);

const labels = process.argv.slice(2);
if (labels.length !== 2) {
    process.stderr.write("usage: node src/compare.ts <label> <label>\n");
    process.exit(2);
}
const [a, b] = await Promise.all(labels.map(load)) as [Result[], Result[]];
const tasks = [...new Set([...a, ...b].map((r) => r.task))].sort();
const width = Math.max(...tasks.map((t) => t.length), 19);
const column = (text: string) => text.padStart(Math.max(labels[0]!.length, labels[1]!.length, 9));

const lines = [`${"task".padEnd(width)}  ${column(labels[0]!)}  ${column(labels[1]!)}`];
for (const task of tasks) lines.push(`${task.padEnd(width)}  ${column(cell(a.filter((r) => r.task === task)))}  ${column(cell(b.filter((r) => r.task === task)))}`);
lines.push("");
const rows: [string, (runs: Result[]) => string][] = [
    ["passed", cell],
    ["model", (runs) => [...new Set(runs.map((r) => r.model))].join(",")],
    ["turns / run", (runs) => mean(runs, (x) => x.turns ?? 0).toFixed(1)],
    ["seconds / run", (runs) => mean(runs, (x) => (x.durationMs ?? 0) / 1000).toFixed(0)],
    ["cost / run", (runs) => `$${mean(runs, (x) => x.costUsd ?? 0).toFixed(3)}`],
    ["output tokens / run", (runs) => mean(runs, (x) => x.outputTokens ?? 0).toFixed(0)],
    ["failed checks / run", (runs) => mean(runs, (x) => x.failedChecks).toFixed(2)],
    ["docs read / run", (runs) => mean(runs, (x) => x.read.docs.length).toFixed(1)],
    ["types read / run", (runs) => mean(runs, (x) => x.read.types.length).toFixed(1)],
    ["source read / run", (runs) => mean(runs, (x) => x.read.source.length).toFixed(1)],
];
for (const [name, of] of rows) lines.push(`${name.padEnd(width)}  ${column(of(a))}  ${column(of(b))}`);
process.stdout.write(lines.join("\n") + "\n");
