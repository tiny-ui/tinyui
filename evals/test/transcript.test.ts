import assert from "node:assert/strict";
import { test } from "node:test";
import { readTranscript } from "../src/transcript.ts";

const line = (event: unknown) => JSON.stringify(event);
const use = (id: string, name: string, input: Record<string, unknown>) => line({ type: "assistant", message: { content: [{ type: "tool_use", id, name, input }] } });
const result = (id: string, failed: boolean) => line({ type: "user", message: { content: [{ type: "tool_result", tool_use_id: id, is_error: failed, content: "…" }] } });
const end = (fields: Record<string, unknown>) => line({ type: "result", subtype: "success", is_error: false, num_turns: 7, total_cost_usd: 0.12, duration_ms: 4200, usage: { output_tokens: 900 }, result: "Done.", permission_denials: [], ...fields });

test("counts the project's checks, the failed ones, and what was read of the packages", () => {
    const run = readTranscript([
        "not an event",
        use("a", "Read", { file_path: "/w/node_modules/tinyui-core/README.md" }),
        use("b", "Bash", { command: "cd /w/node_modules/tinyui-core/dist && cat index.d.ts generated/components.d.ts; cat page.js" }),
        use("c", "Bash", { command: "cat node_modules/.pnpm/tinyui-cli@file+x/node_modules/tinyui-cli/dist/transform.js" }),
        use("d", "Write", { file_path: "/w/src/pages/counter.tsx", content: "import 'node_modules/tinyui-core/dist/nothing.js'" }),
        use("e", "Bash", { command: "pnpm run typecheck && pnpm run build" }),
        result("e", true),
        use("f", "Bash", { command: "cd /w && pnpm typecheck" }),
        result("f", false),
        use("g", "Bash", { command: "curl https://example.com/build" }),
        result("g", true),
        end({ permission_denials: [{ tool_name: "Bash", tool_use_id: "g" }] }),
    ].join("\n"), { timedOut: false, code: 0 });

    assert.equal(run.outcome, "finished");
    assert.equal(run.stopped, null);
    assert.deepEqual([run.turns, run.costUsd, run.durationMs, run.outputTokens], [7, 0.12, 4200, 900]);
    assert.equal(run.denied, 1);
    assert.deepEqual([run.checks, run.failedChecks], [2, 1], "a refused command is not a check");
    assert.deepEqual(run.read, {
        docs: ["tinyui-core/README.md"],
        types: ["tinyui-core/dist/generated/components.d.ts", "tinyui-core/dist/index.d.ts"],
        source: ["tinyui-cli/dist/transform.js", "tinyui-core/dist/page.js"],
    });
});

test("tells a run something outside stopped from one that ran out of what it was given", () => {
    const limit = readTranscript(end({ is_error: true, terminal_reason: "api_error", api_error_status: 429, result: "limit reached" }), { timedOut: false, code: 1 });
    assert.equal(limit.outcome, "void");
    assert.match(limit.stopped!, /^API error 429: limit reached/);

    assert.equal(readTranscript(end({ subtype: "error_max_budget_usd", is_error: true }), { timedOut: false, code: 1 }).outcome, "cut");
    assert.equal(readTranscript(end({}), { timedOut: true, code: null }).outcome, "cut");

    const never = readTranscript("command not found", { timedOut: false, code: 127 });
    assert.equal(never.outcome, "void");
    assert.match(never.stopped!, /exited with 127/);
});
