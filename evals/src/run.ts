// Runs a coding agent on the tasks and grades what it wrote: `pnpm --filter tinyui-evals eval -- --help`.
//
// Each task gets a workspace of its own, outside any repository: the starter project with tinyui-core, tinyui-native
// and tinyui-cli installed from tarballs packed from a checkout (this one, or the one --packages names). The agent is
// started in it with the task's PROMPT.md as its whole instruction, the way someone would ask for a page; what it
// knows about TinyUI is what it finds in the project. Two runs that differ in --packages or --overlay measure what a
// change to the packages, or a file added to the project, does to the result.
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { homedir } from "node:os";
import { join, resolve } from "node:path";
import { parseArgs } from "node:util";
import { grade, type Grade } from "./grade.ts";
import { EVALS, loadTasks, type Task } from "./tasks.ts";
import { packedTemplate, packedWorkspace, run } from "./workspace.ts";

const USAGE = `usage: node src/run.ts [options]

  --label <name>      names the run; results go to evals/results/<name>/ (default: baseline)
  --tasks <a,b>       only these tasks (default: all)
  --trials <n>        runs of each task (default: 1)
  --model <model>     the agent's model (default: sonnet)
  --packages <repo>   the checkout whose tinyui-* packages the workspaces install (default: this one)
  --overlay <dir>     files laid over every workspace before the agent starts, such as an AGENTS.md
  --work <dir>        where workspaces are made; outside any repository (default: ~/.cache/tinyui-evals)
  --concurrency <n>   agents at a time (default: 2)
  --budget <usd>      spending cap of one agent run (default: 2)
  --grade-only        grade the workspaces of an earlier run of this label again, without running the agent
`;

interface AgentRun {
    /** False when the agent did not finish: it hit its budget or time limit, or could not start. */
    finished: boolean;
    turns: number | null;
    costUsd: number | null;
    durationMs: number;
    outputTokens: number | null;
    /** Tool calls the agent was refused: it asked for something outside what this harness allows. */
    denied: number;
    /** What the agent said last. */
    said: string;
}

interface Result {
    task: string;
    trial: number;
    model: string;
    workspace: string;
    agent: AgentRun | null;
    grade: Grade;
}

// What the agent may do without anyone to ask: read and write the project, and run its tools. No network tools:
// what it knows about TinyUI comes from the project.
const TOOLS = "Read,Edit,Write,Glob,Grep,Bash";
const ALLOWED = ["Read", "Edit", "Write", "Glob", "Grep", ...["pnpm", "npx", "node", "tsc", "tinyui", "ls", "cat", "head", "tail", "find", "grep", "rg", "wc", "mkdir", "pwd", "sed -n"].map((c) => `Bash(${c}:*)`)];

async function runAgent(task: Task, workspace: string, model: string, budget: string, transcript: string): Promise<AgentRun> {
    // a session started from inside another must not take itself for part of it
    const env = Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("CLAUDE")));
    const started = Date.now();
    const ran = await run("claude", [
        "-p", task.prompt,
        "--model", model,
        "--output-format", "stream-json", "--verbose",
        // the project's own instructions only: none of the machine's owner's, no plugins, skills or MCP servers
        "--setting-sources", "project,local",
        "--strict-mcp-config",
        "--disable-slash-commands",
        "--no-session-persistence",
        "--tools", TOOLS,
        "--allowedTools", ...ALLOWED,
        "--permission-mode", "acceptEdits",
        "--max-budget-usd", budget,
    ], { cwd: workspace, env, timeoutMs: 20 * 60_000 });
    await writeFile(transcript, ran.output);

    let last: Record<string, unknown> | undefined;
    for (const line of ran.output.split("\n")) {
        if (!line.startsWith("{")) continue;
        try {
            const event = JSON.parse(line) as Record<string, unknown>;
            if (event["type"] === "result") last = event;
        } catch { /* a line that is not an event */ }
    }
    const usage = last?.["usage"] as { output_tokens?: number } | undefined;
    return {
        finished: ran.code === 0 && !ran.timedOut && last?.["subtype"] === "success",
        turns: (last?.["num_turns"] as number | undefined) ?? null,
        costUsd: (last?.["total_cost_usd"] as number | undefined) ?? null,
        durationMs: Date.now() - started,
        outputTokens: usage?.output_tokens ?? null,
        denied: ((last?.["permission_denials"] as unknown[] | undefined) ?? []).length,
        said: String(last?.["result"] ?? ran.output.slice(-2000)),
    };
}

/** The names of the checks that failed, from a `node --test` spec report. */
function failures(output: string): string[] {
    const at = output.indexOf("failing tests:");
    if (at < 0) return [];
    return [...output.slice(at).matchAll(/^✖ (.+?) \([\d.]+ms\)$/gm)].map((m) => m[1]!);
}

function row(r: Result): string {
    const mark = (ok: boolean) => (ok ? "ok" : "FAIL");
    const g = r.grade;
    const where = g.pass ? "" : !g.typecheck.ok && !g.build.ok ? "typecheck, build" : !g.typecheck.ok ? "typecheck" : !g.build.ok ? "build" : failures(g.behaviour.output).join("; ") || "behaviour";
    const a = r.agent;
    const agent = a ? `${String(a.turns ?? "?").padStart(3)} turns  ${a.costUsd === null ? "    ?" : `$${a.costUsd.toFixed(2)}`}  ${String(Math.round(a.durationMs / 1000)).padStart(4)}s${a.finished ? "" : "  (did not finish)"}${a.denied ? `  (${a.denied} refused)` : ""}` : "";
    return `${g.pass ? "PASS" : "FAIL"}  ${`${r.task}#${r.trial}`.padEnd(18)} typecheck ${mark(g.typecheck.ok).padEnd(4)} build ${mark(g.build.ok).padEnd(4)} behaviour ${mark(g.behaviour.ok).padEnd(4)} ${agent}${where ? `\n      ${where}` : ""}`;
}

async function main(): Promise<void> {
    const { values } = parseArgs({
        options: {
            label: { type: "string", default: "baseline" },
            tasks: { type: "string" },
            trials: { type: "string", default: "1" },
            model: { type: "string", default: "sonnet" },
            packages: { type: "string", default: resolve(EVALS, "..") },
            overlay: { type: "string" },
            work: { type: "string", default: join(homedir(), ".cache", "tinyui-evals") },
            concurrency: { type: "string", default: "2" },
            budget: { type: "string", default: "2" },
            "grade-only": { type: "boolean", default: false },
            help: { type: "boolean", default: false },
        },
    });
    if (values.help) {
        process.stdout.write(USAGE);
        return;
    }
    const tasks = await loadTasks(values.tasks?.split(","));
    const work = resolve(values.work);
    const results = join(EVALS, "results", values.label);
    await mkdir(results, { recursive: true });
    const log = (line: string) => process.stderr.write(`${line}\n`);

    const template = values["grade-only"] ? "" : await packedTemplate(resolve(values.packages), work, log);
    const overlays = values.overlay ? [resolve(values.overlay)] : [];
    const jobs = tasks.flatMap((task) => Array.from({ length: Number(values.trials) }, (_, i) => ({ task, trial: i + 1 })));
    const done: Result[] = [];

    async function one({ task, trial }: { task: Task; trial: number }): Promise<void> {
        const name = `${task.id}-${trial}`;
        const workspace = join(work, "runs", values.label, name);
        let agent: AgentRun | null = null;
        if (values["grade-only"]) {
            const earlier = await readFile(join(results, `${name}.json`), "utf8").then((t) => JSON.parse(t) as Result, () => null);
            agent = earlier?.agent ?? null;
        } else {
            await packedWorkspace(template, workspace, task, overlays);
            log(`${name}: agent started`);
            agent = await runAgent(task, workspace, values.model, values.budget, join(results, `${name}.jsonl`));
        }
        const result: Result = { task: task.id, trial, model: values.model, workspace, agent, grade: await grade(workspace, task) };
        await writeFile(join(results, `${name}.json`), JSON.stringify(result, null, 4) + "\n");
        done.push(result);
        log(row(result));
    }

    const queue = [...jobs];
    await Promise.all(Array.from({ length: Math.max(1, Number(values.concurrency)) }, async () => {
        for (let job = queue.shift(); job; job = queue.shift()) await one(job);
    }));

    done.sort((a, b) => a.task.localeCompare(b.task) || a.trial - b.trial);
    const passed = done.filter((r) => r.grade.pass).length;
    const count = (step: "typecheck" | "build" | "behaviour") => done.filter((r) => r.grade[step].ok).length;
    const cost = done.reduce((sum, r) => sum + (r.agent?.costUsd ?? 0), 0);
    const summary = {
        label: values.label,
        model: values.model,
        packages: resolve(values.packages),
        overlay: values.overlay ? resolve(values.overlay) : null,
        runs: done.length,
        passed,
        typecheck: count("typecheck"),
        build: count("build"),
        behaviour: count("behaviour"),
        costUsd: Number(cost.toFixed(2)),
        results: done.map((r) => ({ task: r.task, trial: r.trial, pass: r.grade.pass, typecheck: r.grade.typecheck.ok, build: r.grade.build.ok, behaviour: r.grade.behaviour.ok, failed: failures(r.grade.behaviour.output), turns: r.agent?.turns ?? null, costUsd: r.agent?.costUsd ?? null, seconds: r.agent ? Math.round(r.agent.durationMs / 1000) : null })),
    };
    await writeFile(join(results, "summary.json"), JSON.stringify(summary, null, 4) + "\n");
    process.stdout.write(`\n${done.map(row).join("\n")}\n\n${values.label} (${values.model}): ${passed}/${done.length} passed; typecheck ${summary.typecheck}, build ${summary.build}, behaviour ${summary.behaviour}; $${summary.costUsd}\n`);
}

await main();
