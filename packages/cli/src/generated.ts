// What `tinyui check` and `tinyui dev` keep current in a page project: computed here, so both write the same
// files with the same content (docs/build-chain.md §8, §10).
import { mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { AGENTS_FILE, agentRules, withAgentRules } from "./agents.ts";
import { discoverPages } from "./build.ts";
import { CONFIG_FILE, HOST_SNAPSHOTS, loadConfig } from "./config.ts";
import { contractsFile, pageContracts } from "./contracts.ts";
import { pageDeclarations } from "./declarations.ts";
import { i18nTypes, loadI18n } from "./i18n.ts";
import { routesTypes } from "./routes.ts";
import { parseHostSnapshot } from "./snapshot.ts";

/** Where the type augmentations go, relative to the project root: one place, so nothing has to say where. */
export const GENERATED_DIR = "src/generated";
export const I18N_TYPES = `${GENERATED_DIR}/i18n.ts`;
export const ROUTES_TYPES = `${GENERATED_DIR}/routes.ts`;

/** A generated file: where it goes and what it holds; null when it must not exist. */
export interface GeneratedFile {
    file: string;
    content: string | null;
}

/**
 * Every file the project's sources generate: the `I18nKeys` augmentation when it has strings (and its absence when
 * it has none: a file left over would keep keys that are gone type-checking), the `Routes` augmentation, and the
 * contracts when `tinyui.config.json` names a `contracts` file, and the TinyUI block of `AGENTS.md` (agents.ts). Read
 * afresh each time: the config may have changed.
 */
export async function generatedFiles(root: string): Promise<GeneratedFile[]> {
    const config = await loadConfig(root);
    const files: GeneratedFile[] = [];
    const strings = await loadI18n(root, config);
    files.push({ file: join(root, I18N_TYPES), content: strings ? i18nTypes(strings) : null });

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
    const routes = join(root, ROUTES_TYPES);
    files.push({ file: routes, content: routesTypes(config.name, pages, routes, results, hostRoutes) });
    if (config.contracts !== undefined) files.push({ file: join(root, config.contracts), content: contractsFile(await pageContracts(root, pages, results)) });
    const agents = join(root, AGENTS_FILE);
    files.push({ file: agents, content: withAgentRules(await readFile(agents, "utf8").catch(() => null), await agentRules(root)) });
    return files;
}

/** Whether [file] already holds its content, or is absent as it should be. */
export async function upToDate(file: GeneratedFile): Promise<boolean> {
    return (await readFile(file.file, "utf8").catch(() => null)) === file.content;
}

export async function writeGenerated(file: GeneratedFile): Promise<void> {
    if (file.content === null) return rm(file.file, { force: true });
    await mkdir(dirname(file.file), { recursive: true });
    await writeFile(file.file, file.content);
}

/** Writes (or removes) those of [files] that are out of date; the ones it changed. */
export async function writeStale(files: GeneratedFile[]): Promise<GeneratedFile[]> {
    const changed: GeneratedFile[] = [];
    for (const file of files) {
        if (await upToDate(file)) continue;
        await writeGenerated(file);
        changed.push(file);
    }
    return changed;
}
