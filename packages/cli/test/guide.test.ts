import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";
import { after, before, describe, it } from "node:test";
import { check } from "../src/check.ts";
import { GUIDE_SECTIONS } from "../src/transform.ts";
import { generateKeyPair } from "../src/keys.ts";

const guide = await readFile(join(import.meta.dirname, "../../core/docs/guide.md"), "utf8");

/** Each fenced block: its language, what follows the language on the fence line, and its text. */
const blocks = [...guide.matchAll(/^```(\w*)(?: (.+))?\n([\s\S]*?)^```$/gm)].map((m) => ({ lang: m[1]!, info: m[2]?.trim() ?? "", text: m[3]! }));

/** GitHub's anchor for a heading: lower case, punctuation dropped, spaces to hyphens. */
const anchor = (heading: string) => heading.toLowerCase().replace(/[^\p{L}\p{N} -]/gu, "").replaceAll(" ", "-");
const anchors = new Set([...guide.matchAll(/^#{2,3} (.+)$/gm)].map((m) => anchor(m[1]!)));

// The guide ships in tinyui-core (packages/core/docs/guide.md). Its examples are a page project of their own,
// checked here with this version's build and types: an example that stops compiling fails the release.
describe("the page guide", () => {
    let root: string;
    before(async () => {
        root = await mkdtemp(join(import.meta.dirname, ".guide-"));
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify({ name: "shop", publicKey: generateKeyPair().publicKey, defaultLocale: "en" }));
        await writeFile(join(root, "tsconfig.json"), JSON.stringify({
            compilerOptions: {
                strict: true, noEmit: true, target: "ES2025", lib: ["ES2025"], module: "esnext", moduleResolution: "bundler",
                exactOptionalPropertyTypes: true, noUncheckedIndexedAccess: true, skipLibCheck: true, types: [],
                jsx: "react-jsx", jsxImportSource: "tinyui-core",
            },
            include: ["src"],
        }));
    });
    after(() => rm(root, { recursive: true, force: true }));

    it("names the file of every TSX example, or marks it wrong", () => {
        const unnamed = blocks.filter((b) => b.lang === "tsx" && b.info === "").map((b) => b.text.split("\n")[0]);
        assert.deepEqual(unnamed, [], "a TSX example is either a file of the example project (```tsx src/pages/x.tsx) or ```tsx wrong");
        assert.ok(blocks.some((b) => b.info === "wrong"), "the wrong examples are recognised");
    });

    it("its examples build and type-check as one page project", async () => {
        const files = blocks.filter((b) => b.info !== "" && b.info !== "wrong");
        assert.ok(files.length >= 10, `${files.length} example files`);
        const paths = files.map((b) => b.info);
        assert.equal(new Set(paths).size, paths.length, "each example file is named once");
        for (const block of files) {
            await mkdir(dirname(join(root, block.info)), { recursive: true });
            await writeFile(join(root, block.info), block.text);
        }
        const { problems } = await check({ root });
        assert.deepEqual(problems, [], problems.map((p) => `${p.step}:\n${p.message}`).join("\n"));
    });

    it("has every section that its own links and the build's errors point to", () => {
        const linked = [...guide.matchAll(/\]\(#([^)]+)\)/g)].map((m) => m[1]!);
        for (const target of [...linked, ...Object.values(GUIDE_SECTIONS)]) assert.ok(anchors.has(target), `#${target}`);
    });
});
