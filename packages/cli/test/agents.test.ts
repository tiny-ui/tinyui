import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import { describe, it } from "node:test";
import { agentRules, BEGIN, END, withAgentRules } from "../src/agents.ts";

const docs = join(import.meta.dirname, "../../core/docs");
const RULES = "## TinyUI\n\nRead the guide.\n";

describe("the AGENTS.md block", () => {
    it("is the whole file when there is none, or the file is empty", () => {
        for (const current of [null, "", "\n"]) {
            const text = withAgentRules(current, RULES);
            assert.ok(text.startsWith(`${BEGIN}\n`) && text.endsWith(`${END}\n`), JSON.stringify(text));
            assert.match(text, /## TinyUI\n\nRead the guide\.\n<!-- END/);
        }
    });

    it("is appended after what the project wrote, which it keeps as it was", () => {
        const own = "# Shop pages\n\nAsk Ann before changing the checkout.\n";
        const text = withAgentRules(own, RULES);
        assert.ok(text.startsWith(`${own}\n${BEGIN}\n`));
        assert.equal(withAgentRules(text, RULES), text, "written again: the same file");
        // a hard line break (two trailing spaces), trailing blank lines: none of it is the writer's to tidy
        for (const ending of ["Last line  ", "Last line\n\n\n"]) assert.ok(withAgentRules(`# Notes\n${ending}`, RULES).startsWith(`# Notes\n${ending}\n`), JSON.stringify(ending));
    });

    it("replaces only what is between its markers", () => {
        const before = "# Shop pages\n\n";
        const after = "\n\n## Our conventions\n\nPages are named in kebab-case.\n";
        const text = `${before}${BEGIN}\nrules of an older tinyui\n${END}${after}`;
        const next = withAgentRules(text, RULES);
        assert.ok(next.startsWith(before) && next.endsWith(after));
        assert.doesNotMatch(next, /older tinyui/);
        assert.match(next, /Read the guide\./);
    });

    it("refuses markers it cannot tell apart, rather than guess what to replace", () => {
        for (const text of [`${BEGIN}\nonly a start`, `only an end\n${END}`, `${END}\n${BEGIN}`, `${BEGIN}\n${END}\n${BEGIN}\n${END}`]) {
            assert.throws(() => withAgentRules(text, RULES), /expected one <!-- BEGIN:tinyui-agent-rules --> followed by one <!-- END/, text);
        }
    });

    it("comes from the tinyui-core the project has installed", async () => {
        assert.equal(await agentRules(join(import.meta.dirname, "..")), await readFile(join(docs, "agents.md"), "utf8"));
        await assert.rejects(agentRules("/"), /tinyui-core is not installed in \//);
    });

    it("links only to sections the guide has, and to files tinyui-core ships", async () => {
        const rules = await readFile(join(docs, "agents.md"), "utf8");
        const guide = await readFile(join(docs, "guide.md"), "utf8");
        const anchor = (heading: string) => heading.toLowerCase().replace(/[^\p{L}\p{N} -]/gu, "").replaceAll(" ", "-");
        const anchors = new Set([...guide.matchAll(/^#{2,3} (.+)$/gm)].map((m) => anchor(m[1]!)));
        const links = [...rules.matchAll(/node_modules\/tinyui-core\/docs\/([\w.-]+)(?:#([\w-]+))?/g)];
        assert.ok(links.length >= 8, `${links.length} links`);
        for (const [link, file, section] of links) {
            await readFile(join(docs, file!));
            if (section !== undefined) assert.ok(file === "guide.md" && anchors.has(section), link);
        }
        assert.ok(rules.length < 2500, `${rules.length} bytes: the block is read in every session, keep it short`);
        assert.ok(!rules.includes(BEGIN) && !rules.includes(END), "the markers are the writer's");
    });
});
