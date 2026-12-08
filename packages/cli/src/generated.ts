// What `tinyui i18n` and `tinyui routes` write into a page project: computed here, so `tinyui dev` keeps the same
// files current with the same content (docs/build-chain.md §8, §10).
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join, resolve } from "node:path";
import { discoverPages } from "./build.ts";
import { CONFIG_FILE, HOST_SNAPSHOTS, loadConfig } from "./config.ts";
import { contractsFile, pageContracts } from "./contracts.ts";
import { pageDeclarations } from "./declarations.ts";
import { i18nTypes, loadI18n } from "./i18n.ts";
import { routesTypes } from "./routes.ts";
import { parseHostSnapshot } from "./snapshot.ts";

/** A file a command generates: where it goes and what it holds. */
export interface GeneratedFile {
    file: string;
    content: string;
}

/** The `I18nKeys` augmentation for [ts]; null when the project has no strings. */
export async function i18nFile(root: string, ts: string): Promise<GeneratedFile | null> {
    const strings = await loadI18n(root, await loadConfig(root));
    return strings ? { file: resolve(ts), content: i18nTypes(strings) } : null;
}

/** The `Routes` augmentation for [ts], then the contracts for [schema] when one is asked for. */
export async function routesFiles(root: string, ts: string, schema?: string): Promise<GeneratedFile[]> {
    const out = resolve(ts);
    const config = await loadConfig(root);
    // the host the package is written for: its native routes are typed from the snapshot kept in the project
    let hostRoutes: ReturnType<typeof parseHostSnapshot>["routes"] | undefined;
    if (config.hostVersion !== undefined) {
        const file = join(root, HOST_SNAPSHOTS, `${config.hostVersion}.txt`);
        const text = await readFile(file, "utf8").catch(() => {
            throw new Error(`routes: ${CONFIG_FILE} says hostVersion ${config.hostVersion}, but ${file} does not exist; run tinyui hosts download, or copy the host's snapshot there`);
        });
        const snapshot = parseHostSnapshot(text);
        if (snapshot.hostVersion !== config.hostVersion) throw new Error(`routes: ${file} is the snapshot of host version ${snapshot.hostVersion}`);
        hostRoutes = snapshot.routes;
    }
    const pages = await discoverPages(config.name, join(root, config.pages));
    if (pages.size === 0) throw new Error(`routes: no pages found under ${join(root, config.pages)}`);
    const results = new Set<string>();
    for (const [name, file] of pages) if (pageDeclarations(file, await readFile(file, "utf8")).result) results.add(name);
    const files = [{ file: out, content: routesTypes(config.name, pages, out, results, hostRoutes) }];
    if (schema) files.push({ file: resolve(schema), content: contractsFile(await pageContracts(root, pages, results)) });
    return files;
}

/** Whether [file] already holds its content. */
export async function upToDate(file: GeneratedFile): Promise<boolean> {
    return (await readFile(file.file, "utf8").catch(() => null)) === file.content;
}

export async function writeGenerated(file: GeneratedFile): Promise<void> {
    await mkdir(dirname(file.file), { recursive: true });
    await writeFile(file.file, file.content);
}
