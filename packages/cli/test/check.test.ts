import assert from "node:assert/strict";
import { mkdir, mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { after, before, describe, it } from "node:test";
import { check } from "../src/check.ts";
import { generateKeyPair } from "../src/keys.ts";

// inside the repo, not the system temp directory: the project's own `typescript` and `tinyui-core` are found from its root
describe("tinyui check", () => {
    let root: string;
    const page = (name: string, source: string) => writeFile(join(root, "src/pages", name), source);
    const HOME = `import { Column, Text } from "tinyui-core";\n\nexport default function Home() {\n    return (\n        <Column>\n            <Text text="Home" />\n        </Column>\n    );\n}\n`;

    before(async () => {
        root = await mkdtemp(join(import.meta.dirname, ".check-"));
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify({ name: "shop", publicKey: generateKeyPair().publicKey, defaultLocale: "en" }));
        await writeFile(join(root, "tsconfig.json"), JSON.stringify({
            compilerOptions: {
                strict: true, noEmit: true, target: "ES2025", lib: ["ES2025"], module: "esnext", moduleResolution: "bundler",
                skipLibCheck: true, types: [], jsx: "react-jsx", jsxImportSource: "tinyui-core",
            },
            include: ["src"],
        }));
        await mkdir(join(root, "src/pages"), { recursive: true });
        await mkdir(join(root, "i18n"));
        await writeFile(join(root, "i18n/en.json"), JSON.stringify({ "home.title": "Home" }));
        await page("home.tsx", HOME);
    });
    after(() => rm(root, { recursive: true, force: true }));

    it("writes the generated files, then passes; a second run writes nothing", async () => {
        assert.deepEqual(await check({ root }), { written: ["src/generated/i18n.ts", "src/generated/routes.ts", "AGENTS.md"], removed: [], problems: [] });
        assert.match(await readFile(join(root, "src/generated/i18n.ts"), "utf8"), /"home\.title": never;/);
        assert.match(await readFile(join(root, "src/generated/routes.ts"), "utf8"), /"shop\/home": PageProps/);
        assert.deepEqual(await check({ root }), { written: [], removed: [], problems: [] });
    });

    it("removes the i18n types once the strings are gone, so keys that are gone stop type-checking", async () => {
        const config = JSON.parse(await readFile(join(root, "tinyui.config.json"), "utf8")) as Record<string, unknown>;
        const { defaultLocale: _, ...withoutStrings } = config;
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify(withoutStrings));
        await rm(join(root, "i18n"), { recursive: true });
        try {
            assert.deepEqual(await check({ root }), { written: [], removed: ["src/generated/i18n.ts"], problems: [] });
            await assert.rejects(readFile(join(root, "src/generated/i18n.ts")), { code: "ENOENT" });
            assert.deepEqual(await check({ root }), { written: [], removed: [], problems: [] });
        } finally {
            await writeFile(join(root, "tinyui.config.json"), JSON.stringify(config));
            await mkdir(join(root, "i18n"));
            await writeFile(join(root, "i18n/en.json"), JSON.stringify({ "home.title": "Home" }));
            await check({ root });
        }
    });

    it("reports what the build rejects and what tsc rejects in one run", async () => {
        await page("list.tsx", `import { Show, Text } from "tinyui-core";\n\nexport default function List() {\n    return <Show when={true}>{() => <Text text="x" />}</Show>;\n}\n`);
        await page("typo.tsx", `import { Text } from "tinyui-core";\n\nexport default function Typo() {\n    const n: number = "one";\n    return <Text text={String(n)} />;\n}\n`);
        try {
            const { written, problems } = await check({ root });
            assert.deepEqual(written, ["src/generated/routes.ts"], "the new pages are in the routes before the types are checked");
            assert.deepEqual(problems.map((p) => p.step), ["build", "typecheck"]);
            assert.match(problems[0]!.message, /^src\/pages\/list\.tsx:4:11: .*<Show> places its content in the parent's children/m);
            assert.match(problems[1]!.message, /src\/pages\/typo\.tsx.*Type 'string' is not assignable to type 'number'/);
        } finally {
            await rm(join(root, "src/pages/list.tsx"));
            await rm(join(root, "src/pages/typo.tsx"));
        }
    });

    it("stops at the generated files when they cannot be made", async () => {
        const config = JSON.parse(await readFile(join(root, "tinyui.config.json"), "utf8")) as Record<string, unknown>;
        await writeFile(join(root, "tinyui.config.json"), JSON.stringify({ ...config, hostVersion: "3" }));
        try {
            const { problems } = await check({ root });
            assert.deepEqual(problems.map((p) => p.step), ["generate"]);
            assert.match(problems[0]!.message, /tinyui-host\/3\.txt does not exist; run tinyui hosts download/);
        } finally {
            await writeFile(join(root, "tinyui.config.json"), JSON.stringify(config));
        }
    });
});
