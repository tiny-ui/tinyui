// A throwaway workspace for the tests of the stand-in host. One page to a test file: the runtime loads once per process.
import { mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after } from "node:test";

const dirs: string[] = [];
after(() => Promise.all(dirs.map((d) => rm(d, { recursive: true, force: true }))));

/** A workspace whose one page is [source], plain JS that calls `core`. */
export async function workspace(source: string): Promise<string> {
    const dir = await mkdtemp(join(tmpdir(), "tinyui-host-"));
    dirs.push(dir);
    await mkdir(join(dir, ".eval", "linked"), { recursive: true });
    await writeFile(join(dir, "tinyui.config.json"), "{}");
    await writeFile(join(dir, ".eval", "linked", "page.js"), `import * as core from ${JSON.stringify(import.meta.resolve("tinyui-core"))};\n${source}`);
    return dir;
}
