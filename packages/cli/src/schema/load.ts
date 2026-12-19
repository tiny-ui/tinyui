import { build as esbuild } from "esbuild";
import { mkdtemp, readdir, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { pathToFileURL } from "node:url";
import type { ComponentDef } from "./dsl.ts";
import { TransformError, transformJsx } from "../transform.ts";
import { identOf } from "./generate.ts";
import { exampleFile, type Examples } from "./reference.ts";

/** Bundles a schema entry (TS) and imports it; the entry's default export is the component list. */
export async function loadSchema(entry: string): Promise<ComponentDef[]> {
    const dir = await mkdtemp(join(tmpdir(), "tinyui-schema-"));
    try {
        const outfile = join(dir, "schema.mjs");
        await esbuild({ entryPoints: [resolve(entry)], bundle: true, format: "esm", platform: "node", target: "node22", outfile, logLevel: "silent" });
        const mod = (await import(pathToFileURL(outfile).href)) as { default?: unknown };
        const list = mod.default;
        if (!Array.isArray(list) || list.some((c) => typeof c !== "object" || typeof (c as ComponentDef).name !== "string")) {
            throw new Error(`${entry} must default-export an array of defineComponent() results`);
        }
        const names = new Set<string>();
        const idents = new Map<string, string>();
        for (const c of list as ComponentDef[]) {
            if (names.has(c.name)) throw new Error(`duplicate component ${c.name}`);
            names.add(c.name);
            const id = identOf(c.name);
            const other = idents.get(id);
            if (other) throw new Error(`components ${other} and ${c.name} both generate the identifier ${id}`);
            idents.set(id, c.name);
        }
        return list as ComponentDef[];
    } finally {
        await rm(dir, { recursive: true, force: true });
    }
}

/**
 * The examples of [components] from [dir], one `<Component>.tsx` each. Every component has one and every file is one
 * component's, so a reference never shows a component without its use or the use of a component that is gone. Each
 * is held to the JSX rules `tinyui build` holds a page to; its types are the project's own `tsc` to check.
 */
export async function loadExamples(dir: string, components: ComponentDef[]): Promise<Examples> {
    const root = resolve(dir);
    const present = new Set((await readdir(root).catch(() => { throw new Error(`examples: ${dir} is not a directory`); })).filter((f) => f.endsWith(".tsx")));
    const wanted = new Map(components.map((c) => [exampleFile(c.name), c.name]));
    const missing = [...wanted.keys()].filter((f) => !present.has(f));
    const stray = [...present].filter((f) => !wanted.has(f));
    const problems = [...missing.map((f) => `${f} is missing`), ...stray.map((f) => `${f} is no component's`)];
    const examples = new Map<string, string>();
    for (const [file, name] of wanted) {
        if (!present.has(file)) continue;
        const path = join(root, file);
        const source = await readFile(path, "utf8");
        try {
            transformJsx(path, source);
        } catch (e) {
            if (!(e instanceof TransformError)) throw e;
            problems.push(e.message);
            continue;
        }
        examples.set(name, source);
    }
    if (problems.length) throw new Error(`examples in ${dir}:\n${problems.map((p) => `  ${p}`).join("\n")}`);
    return examples;
}
