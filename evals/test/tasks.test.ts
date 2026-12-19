// Checks the tasks themselves, against this repository's packages: every reference solution passes all three
// steps, and every wrong answer is rejected by the step its name says. A task that fails here would grade agents wrong.
import assert from "node:assert/strict";
import { join } from "node:path";
import { describe, it } from "node:test";
import { grade, type Grade } from "../src/grade.ts";
import { brokenAnswers, loadTasks } from "../src/tasks.ts";
import { localWorkspace } from "../src/workspace.ts";

const only = process.env["TINYUI_EVAL_TASKS"]?.split(",");
const report = (g: Grade) => (["typecheck", "build", "behaviour"] as const).map((s) => `--- ${s}: ${g[s].ok ? "ok" : "FAILED"}\n${g[s].output}`).join("\n");

for (const task of await loadTasks(only)) {
    describe(task.id, { concurrency: true }, async () => {
        it("the reference solution passes", async () => {
            const result = await grade(await localWorkspace(task, "solution", [join(task.dir, "solution")]), task);
            assert.ok(result.pass, report(result));
        });
        it("the starter alone does not pass", async () => {
            const result = await grade(await localWorkspace(task, "starter"), task);
            assert.ok(!result.pass, "the check passes on a project nobody has touched");
        });
        for (const broken of await brokenAnswers(task)) {
            it(`${broken.name} is rejected by ${broken.step}`, async () => {
                const result = await grade(await localWorkspace(task, broken.name, [broken.dir]), task);
                assert.ok(!result[broken.step].ok, `${broken.step} accepted it\n${report(result)}`);
                // what the name claims is the first step to object
                const before = { typecheck: [], build: ["typecheck"], behaviour: ["typecheck", "build"] } as const;
                for (const earlier of before[broken.step]) assert.ok(result[earlier].ok, `${earlier} already rejects it, so the name should say ${earlier}\n${report(result)}`);
            });
        }
    });
}
