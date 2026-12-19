// Runs a coding agent on the tasks and grades what it wrote: `pnpm --filter tinyui-evals eval -- --help`.
//
// Each task gets a workspace of its own, outside any repository: the starter project with tinyui-core, tinyui-native
// and tinyui-cli installed from tarballs packed from a checkout (this one, or the one --packages names). The agent is
// started in it with the task's PROMPT.md as its whole instruction, the way someone would ask for a page; what it
// knows about TinyUI is what it finds in the project. Two runs that differ in --packages or --overlay measure what a
// change to the packages, or a file added to the project, does to the result.
import { mkdir, readdir, readFile, writeFile } from "node:fs/promises";
import { homedir } from "node:os";
import { dirname, join, resolve } from "node:path";
import { parseArgs } from "node:util";
import { grade, type Grade } from "./grade.ts";
import { EVALS, loadTasks, type Task } from "./tasks.ts";
import { readTranscript, type AgentRun } from "./transcript.ts";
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
  --resume            run only what this label has no result for yet, or a void one

A label's results add up: running some tasks again replaces their results and keeps the others', so a run cut short
(a usage limit) is completed by running the tasks it lost.
`;

interface Result {
    task: string;
    trial: number;
    model: string;
    workspace: string;
    agent: AgentRun | null;
    grade: Grade;
}

// What the agent may do without anyone to ask: read and write the project, and run any shell command inside Claude
// Code's sandbox, which keeps writes to the workspace and lets nothing out to the network. No network tools either:
// what it knows about TinyUI comes from the project. A list of allowed commands was tried first and refused too much
// (`cd x && ./node_modules/.bin/tsc; echo $?`), which cost the agent the very checks a run is measured by.
const TOOLS = "Read,Edit,Write,Glob,Grep,Bash";
/**
 * The sandbox's settings. Besides the workspace, shell commands may write to pnpm's store and cache: an agent that
 * begins with `pnpm install` finds everything there and changes nothing, where a pnpm that cannot write its store
 * empties node_modules and leaves the agent a project it cannot check.
 */
async function sandbox(workspace: string): Promise<string> {
    const store = (await run("pnpm", ["store", "path"], { cwd: workspace })).output.trim().split("\n").at(-1) ?? "";
    const writable = [...(store.startsWith("/") ? [dirname(dirname(store))] : []), join(homedir(), "Library", "Caches", "pnpm"), join(homedir(), ".cache", "pnpm")];
    return JSON.stringify({ sandbox: { enabled: true, autoAllowBashIfSandboxed: true, allowUnsandboxedCommands: false, failIfUnavailable: true, network: { allowedDomains: [], strictAllowlist: true }, filesystem: { allowWrite: writable } } });
}

async function runAgent(task: Task, workspace: string, model: string, budget: string, transcript: string): Promise<AgentRun> {
    // a session started from inside another must not take itself for part of it
    const env = Object.fromEntries(Object.entries(process.env).filter(([name]) => !name.startsWith("CLAUDE")));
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
        "--allowedTools", "Read", "Edit", "Write", "Glob", "Grep",
        "--settings", await sandbox(workspace),
        "--permission-mode", "acceptEdits",
        "--max-budget-usd", budget,
    ], { cwd: workspace, env, timeoutMs: 20 * 60_000 });
    await writeFile(transcript, ran.output);
    return readTranscript(ran.output, ran);
}

/** The names of the checks that failed, from a `node --test` spec report. */
function failures(output: string): string[] {
    const at = output.indexOf("failing tests:");
    if (at < 0) return [];
    return [...output.slice(at).matchAll(/^✖ (.+?) \([\d.]+ms\)$/gm)].map((m) => m[1]!);
}

const isVoid = (r: Result) => r.agent?.outcome === "void";

function row(r: Result): string {
    const mark = (ok: boolean) => (ok ? "ok" : "FAIL");
    const g = r.grade;
    if (isVoid(r)) return `VOID  ${`${r.task}#${r.trial}`.padEnd(18)} ${r.agent!.stopped}`;
    const where = g.pass ? "" : !g.typecheck.ok && !g.build.ok ? "typecheck, build" : !g.typecheck.ok ? "typecheck" : !g.build.ok ? "build" : failures(g.behaviour.output).join("; ") || "behaviour";
    const a = r.agent;
    const agent = a ? `${String(a.turns ?? "?").padStart(3)} turns  ${a.costUsd === null ? "    ?" : `$${a.costUsd.toFixed(2)}`}  ${String(Math.round((a.durationMs ?? 0) / 1000)).padStart(4)}s  checks ${a.failedChecks}/${a.checks} failed  read ${a.read.docs.length} docs ${a.read.types.length} types ${a.read.source.length} source${a.outcome === "cut" ? `  (cut: ${a.stopped})` : ""}${a.denied ? `  (${a.denied} refused)` : ""}` : "";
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
            resume: { type: "boolean", default: false },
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
    // set when the API refuses for a reason that will not pass by itself: what is left would only fail the same way
    let halted: string | null = null;

    async function one({ task, trial }: { task: Task; trial: number }): Promise<void> {
        if (halted) return;
        const name = `${task.id}-${trial}`;
        if (values.resume) {
            const earlier = await readFile(join(results, `${name}.json`), "utf8").then((t) => JSON.parse(t) as Result, () => null);
            if (earlier && !isVoid(earlier)) return;
        }
        let workspace = join(work, "runs", values.label, name);
        let agent: AgentRun | null = null;
        if (values["grade-only"]) {
            // measured again from the transcript, so a change to what is measured reaches earlier runs; how the run
            // ended is kept, the transcript alone does not say that it ran out of time
            const earlier = await readFile(join(results, `${name}.json`), "utf8").then((t) => JSON.parse(t) as Result, () => null);
            // where the earlier run made it, whatever --work says now
            workspace = earlier?.workspace ?? workspace;
            const transcript = await readFile(join(results, `${name}.jsonl`), "utf8").catch(() => null);
            agent = transcript === null ? earlier?.agent ?? null : { ...readTranscript(transcript, { timedOut: false, code: 0 }), ...(earlier?.agent ? { outcome: earlier.agent.outcome, stopped: earlier.agent.stopped } : {}) };
        } else {
            await packedWorkspace(template, workspace, task, overlays);
            log(`${name}: agent started`);
            agent = await runAgent(task, workspace, values.model, values.budget, join(results, `${name}.jsonl`));
        }
        let graded: Grade;
        try {
            graded = await grade(workspace, task);
        } catch (e) {
            // the project can no longer be checked at all (its dependencies are gone): nothing to grade the agent on
            const none = { ok: false, output: "" };
            graded = { typecheck: none, build: none, behaviour: none, pass: false };
            const why = `the workspace could not be graded: ${(e as Error).message.split("\n")[0]}`;
            agent = agent ? { ...agent, outcome: "void", stopped: why } : null;
            log(`${name}: ${why}`);
        }
        const result: Result = { task: task.id, trial, model: values.model, workspace, agent, grade: graded };
        await writeFile(join(results, `${name}.json`), JSON.stringify(result, null, 4) + "\n");
        log(row(result));
        if (isVoid(result) && /API error (401|403|429)/.test(result.agent?.stopped ?? "")) halted = result.agent!.stopped;
    }

    const queue = [...jobs];
    await Promise.all(Array.from({ length: Math.max(1, Number(values.concurrency)) }, async () => {
        for (let job = queue.shift(); job; job = queue.shift()) await one(job);
    }));

    if (halted) log(`stopped early, the rest was not run: ${halted}`);

    // everything this label has, not only what this invocation ran
    const all: Result[] = [];
    for (const file of (await readdir(results)).filter((f) => f.endsWith(".json") && f !== "summary.json")) all.push(JSON.parse(await readFile(join(results, file), "utf8")) as Result);
    all.sort((a, b) => a.task.localeCompare(b.task) || a.trial - b.trial);
    const voided = all.filter(isVoid);
    const done = all.filter((r) => !isVoid(r));
    const passed = done.filter((r) => r.grade.pass).length;
    const count = (step: "typecheck" | "build" | "behaviour") => done.filter((r) => r.grade[step].ok).length;
    const sum = (of: (a: AgentRun) => number) => done.reduce((total, r) => total + (r.agent ? of(r.agent) : 0), 0);
    const cost = sum((a) => a.costUsd ?? 0);
    const summary = {
        label: values.label,
        model: values.model,
        packages: resolve(values.packages),
        overlay: values.overlay ? resolve(values.overlay) : null,
        runs: done.length,
        void: voided.map((r) => ({ task: r.task, trial: r.trial, stopped: r.agent?.stopped ?? null })),
        passed,
        typecheck: count("typecheck"),
        build: count("build"),
        behaviour: count("behaviour"),
        costUsd: Number(cost.toFixed(2)),
        turns: sum((a) => a.turns ?? 0),
        failedChecks: sum((a) => a.failedChecks),
        sourceRead: sum((a) => a.read.source.length),
        results: done.map((r) => ({ task: r.task, trial: r.trial, pass: r.grade.pass, typecheck: r.grade.typecheck.ok, build: r.grade.build.ok, behaviour: r.grade.behaviour.ok, failed: failures(r.grade.behaviour.output), turns: r.agent?.turns ?? null, costUsd: r.agent?.costUsd ?? null, seconds: r.agent?.durationMs == null ? null : Math.round(r.agent.durationMs / 1000), checks: r.agent?.checks ?? null, failedChecks: r.agent?.failedChecks ?? null, docsRead: r.agent?.read.docs.length ?? null, typesRead: r.agent?.read.types.length ?? null, sourceRead: r.agent?.read.source.length ?? null })),
    };
    await writeFile(join(results, "summary.json"), JSON.stringify(summary, null, 4) + "\n");
    process.stdout.write(`\n${all.map(row).join("\n")}\n\n${values.label} (${values.model}): ${passed}/${done.length} passed; typecheck ${summary.typecheck}, build ${summary.build}, behaviour ${summary.behaviour}; $${summary.costUsd}, ${summary.turns} turns, ${summary.failedChecks} failed checks, ${summary.sourceRead} source files read${voided.length ? `; ${voided.length} void, not counted: run them again` : ""}\n`);
}

await main();
