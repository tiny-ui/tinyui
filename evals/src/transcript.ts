// Reads what an agent did from its transcript (`claude -p --output-format stream-json`): how the run ended, what it
// cost, and how it got there. The last part is where two runs that both pass differ: how often the project's own
// checks sent the agent back, and whether it found what it needed in documentation or had to read the implementation.

export interface AgentRun {
    /**
     * How the agent's run ended. `finished`: it said it was done. `cut`: it ran out of the budget or the time this
     * harness gives it, which is a result. `void`: something outside it stopped it (the API refused, the command
     * could not start), which is not: the run says nothing about the agent and is left out of the totals.
     */
    outcome: "finished" | "cut" | "void";
    /** What stopped a run that is not `finished`. */
    stopped: string | null;
    turns: number | null;
    costUsd: number | null;
    durationMs: number | null;
    outputTokens: number | null;
    /** Tool calls the agent was refused: it asked for something outside what this harness allows. */
    denied: number;
    /** Times it ran the project's typecheck or build, and how many of those failed: each failure is a round trip. */
    checks: number;
    failedChecks: number;
    /** Files of the installed tinyui-* packages it looked at, by kind. `source` is compiled JavaScript: read when nothing else answered. */
    read: { docs: string[]; types: string[]; source: string[] };
    /** What the agent said last. */
    said: string;
}

interface ToolUse {
    id: string;
    name: string;
    input: Record<string, unknown>;
}

const CHECK = /\b(typecheck|tsc|tinyui\s+build|(run|pnpm|npm)\s+build)\b/;
const PACKAGE_FILE = /node_modules\/(?:\.pnpm\/[^/\s"']+\/node_modules\/)?(tinyui-(?:core|native|cli)\/[\w@./-]*\.(?:md|json|d\.ts|js|ts))/g;

/** A file named without a directory above it, as an argument of a command. */
const RELATIVE_FILE = /(?<=^|\s)((?:[\w@-][\w@.-]*\/)*[\w@-][\w@.-]*\.(?:md|json|d\.ts|js|ts))(?=\s|$|;|\|)/g;

export function readTranscript(output: string, ended: { timedOut: boolean; code: number | null }): AgentRun {
    let last: Record<string, unknown> | undefined;
    const uses: ToolUse[] = [];
    const failed = new Set<string>();
    for (const line of output.split("\n")) {
        if (!line.startsWith("{")) continue;
        let event: Record<string, unknown>;
        try {
            event = JSON.parse(line) as Record<string, unknown>;
        } catch {
            continue; // a line that is not an event
        }
        if (event["type"] === "result") last = event;
        const content = (event["message"] as { content?: unknown } | undefined)?.content;
        if (!Array.isArray(content)) continue;
        for (const part of content as Record<string, unknown>[]) {
            if (event["type"] === "assistant" && part["type"] === "tool_use") uses.push(part as unknown as ToolUse);
            if (event["type"] === "user" && part["type"] === "tool_result" && part["is_error"] === true) failed.add(String(part["tool_use_id"]));
        }
    }

    const denials = ((last?.["permission_denials"] as { tool_use_id?: string }[] | undefined) ?? []);
    const refused = new Set(denials.map((d) => d.tool_use_id));
    const checks = uses.filter((u) => u.name === "Bash" && !refused.has(u.id) && CHECK.test(String(u.input["command"] ?? "")));
    const read = { docs: new Set<string>(), types: new Set<string>(), source: new Set<string>() };
    const note = (file: string) => (file.endsWith(".d.ts") ? read.types : file.endsWith(".md") || file.includes("/docs/") ? read.docs : read.source).add(file);
    for (const use of uses) {
        if (refused.has(use.id) || use.name === "Write" || use.name === "Edit") continue;
        const text = use.name === "Bash" ? String(use.input["command"] ?? "") : JSON.stringify(use.input);
        for (const [, file] of text.matchAll(PACKAGE_FILE)) note(file!);
        // `cd node_modules/tinyui-core/dist && cat index.d.ts reactive.d.ts`: the names are relative to where it went
        const into = /\bcd\s+["']?\S*?node_modules\/(?:\.pnpm\/[^/\s"']+\/node_modules\/)?(tinyui-(?:core|native|cli)(?:\/[\w@.-]+)*)\/?["']?\s*(?:&&|;)/.exec(text);
        if (into) for (const [, file] of text.slice(into.index + into[0].length).matchAll(RELATIVE_FILE)) note(`${into[1]}/${file}`);
    }

    const usage = last?.["usage"] as { output_tokens?: number } | undefined;
    const apiError = last?.["terminal_reason"] === "api_error" || last?.["api_error_status"] != null;
    const outcome = ended.timedOut ? "cut"
        : !last || apiError ? "void"
        : last["subtype"] === "success" && last["is_error"] !== true ? "finished"
        : String(last["subtype"]).startsWith("error_max") ? "cut"
        : "void";
    const stopped = outcome === "finished" ? null
        : ended.timedOut ? "time limit"
        : apiError ? `API error ${String(last?.["api_error_status"] ?? "")}: ${String(last?.["result"] ?? "").slice(0, 200)}`
        : last ? String(last["subtype"])
        : `claude exited with ${ended.code}: ${output.slice(-300)}`;
    return {
        outcome,
        stopped,
        turns: (last?.["num_turns"] as number | undefined) ?? null,
        costUsd: (last?.["total_cost_usd"] as number | undefined) ?? null,
        durationMs: (last?.["duration_ms"] as number | undefined) ?? null,
        outputTokens: usage?.output_tokens ?? null,
        denied: denials.length,
        checks: checks.length,
        failedChecks: checks.filter((u) => failed.has(u.id)).length,
        read: { docs: [...read.docs].sort(), types: [...read.types].sort(), source: [...read.source].sort() },
        said: String(last?.["result"] ?? output.slice(-2000)),
    };
}
