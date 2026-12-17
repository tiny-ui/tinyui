// What a task's check.test.ts starts from: the workspace being graded.
import { strict as assert } from "node:assert";
import { openPage, type OpenOptions, type Page } from "./host.ts";

export * from "./host.ts";

const workspace = process.env["TINYUI_EVAL_WORKSPACE"];

/** Opens page [name] of the workspace being graded. */
export function open(name: string, options: OpenOptions = {}): Promise<Page> {
    if (!workspace) throw new Error("TINYUI_EVAL_WORKSPACE is not set: a check runs through grade(), not on its own");
    return openPage(workspace, name, options);
}

/** The workspace being graded, for a check that looks at its files. */
export function workspaceDir(): string {
    if (!workspace) throw new Error("TINYUI_EVAL_WORKSPACE is not set");
    return workspace;
}

/** Nothing went wrong behind what the page shows: no handler threw, no patch was refused. */
export function clean(page: Page): void {
    assert.deepEqual(page.errors, [], "the page reported errors");
}
