// The TinyUI block of a page project's AGENTS.md (docs/build-chain.md §13): coding agents read that file before
// they start, and TinyUI is not in what they were trained on, so the rules they get wrong most and where the guide
// is go there. The text ships in tinyui-core (docs/agents.md), so the block matches the installed version.
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import { dirname, join } from "node:path";

export const AGENTS_FILE = "AGENTS.md";
export const BEGIN = "<!-- BEGIN:tinyui-agent-rules -->";
export const END = "<!-- END:tinyui-agent-rules -->";
const NOTE = "<!-- Kept by tinyui check and tinyui dev from tinyui-core; edits between these markers are replaced. -->";

/** The block's text, from the tinyui-core the project has installed. */
export async function agentRules(root: string): Promise<string> {
    let entry: string;
    try {
        entry = createRequire(join(root, "package.json")).resolve("tinyui-core");
    } catch {
        throw new Error(`${AGENTS_FILE}: tinyui-core is not installed in ${root}; install the project's dependencies first`);
    }
    // the entry is dist/index.js; the docs sit beside dist
    return readFile(join(dirname(dirname(entry)), "docs/agents.md"), "utf8");
}

/**
 * [current] (the file as it is, null when there is none) with the block made [rules]: the text between the markers
 * replaced and everything outside them kept; appended when the markers are not there yet.
 */
export function withAgentRules(current: string | null, rules: string): string {
    const block = `${BEGIN}\n${NOTE}\n\n${rules.trim()}\n${END}`;
    if (current === null || current.trim() === "") return `${block}\n`;
    const begins = current.split(BEGIN).length - 1;
    const ends = current.split(END).length - 1;
    // appended after the project's text byte for byte: a blank line between, whatever the file ends with
    if (begins === 0 && ends === 0) return `${current}${current.endsWith("\n") ? "\n" : "\n\n"}${block}\n`;
    const start = current.indexOf(BEGIN);
    const end = current.indexOf(END);
    if (begins !== 1 || ends !== 1 || end < start) {
        throw new Error(`${AGENTS_FILE}: expected one ${BEGIN} followed by one ${END}; fix the markers, or delete both to have the block appended again`);
    }
    return current.slice(0, start) + block + current.slice(end + END.length);
}
