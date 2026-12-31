import assert from "node:assert/strict";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { describe, it } from "node:test";
import { boolean, color, defineComponent, dp, enumOf, field, string, TEXT_STYLES } from "../src/schema/index.ts";
import { generateKt, generateTs } from "../src/schema/generate.ts";
import { loadExamples } from "../src/schema/load.ts";
import { generateJson, generateMd } from "../src/schema/reference.ts";

const card = defineComponent("acme.Card", {
    props: { title: string({ required: true }), tint: color({ default: "primary" }), style: enumOf(TEXT_STYLES) },
    events: {},
});

describe("schema generator", () => {
    it("types color props as ColorValue; host packages import it from core, core defines it", () => {
        const host = generateTs([card]);
        assert.match(host, /import type \{ Children, ColorValue, Ref \} from "tinyui-core"/);
        assert.match(host, /tint\?: ColorValue;/);
        assert.doesNotMatch(host, /export type ColorValue/);
        assert.doesNotMatch(host, /children\?:/, "a component without children declares none");
        assert.match(generateTs([defineComponent("acme.Panel", { children: true })]), /children\?: Children;/, "what a component forwards is what a built-in takes");
        const core = generateTs([card], "../node.ts");
        assert.match(core, /export type ColorValue = `#\$\{string\}` \| ColorToken;/);
        assert.match(core, /export type ColorToken = "primary" \|/);
    });

    it("groups host components under their prefix and augments the JSX namespace", () => {
        const host = generateTs([card]);
        assert.match(host, /export const acme = \{ Card: "acme\.Card" \} as const;/);
        assert.match(host, /declare module "tinyui-core\/jsx-runtime" \{\n    namespace JSX \{\n        interface IntrinsicElements \{\n            "acme\.Card": AcmeCardProps;/);
        assert.doesNotMatch(generateTs([card], "../node.ts"), /declare module/);
    });

    it("emits the token name sets only for the built-in object", () => {
        const builtin = generateKt([card], "x", "BuiltinSchemas");
        assert.match(builtin, /val colorTokens: Set<String> = setOf\("primary"/);
        assert.match(builtin, /val textStyles: Set<String> = setOf\("displayLarge"/);
        assert.match(builtin, /"tint" to PropSpec\.ColorSpec\(default = "primary"/);
        assert.doesNotMatch(generateKt([card], "x", "HostSchemas"), /colorTokens/);
    });

    it("puts what the type cannot say into the prop's comment: the doc, the default, and that it is read once", () => {
        const ts = generateTs([field_]);
        assert.match(ts, /    \/\*\* share of the parent's remaining main-axis space; only as a direct child of Row \/ Column \*\/\n    weight\?: number;/, "layout props carry their docs");
        assert.match(ts, /    \/\*\*\n     \* space around the text\n     \* @default 8\n     \*\/\n    inset\?: number;/, "a tag starts its own line, or TypeScript reads it as text");
        assert.match(ts, /    \/\*\* @default "text" \*\/\n    keyboard\?: "text" \| "number";/);
        assert.match(ts, /    \/\*\*\n     \* Read once, when the node is created; later values are ignored\.\n     \* @default ""\n     \*\/\n    initialText\?: string;/);
        assert.match(ts, /\n    label: string;/, "a prop with nothing to say gets no comment");
    });
});

const field_ = defineComponent("acme.Field", {
    doc: "One line of input.",
    props: {
        label: string({ required: true }),
        initialText: string({ initial: true, default: "" }),
        inset: dp({ default: 8, doc: "space around the text" }),
        keyboard: enumOf(["text", "number"], { default: "text" }),
    },
    events: { onChange: { text: field.string("what the field holds now") }, onClear: {} },
    commands: { focus: {} },
});
const note = defineComponent("acme.Note", { props: { open: boolean({ required: true }) }, children: true, layout: false });

describe("component reference", () => {
    const examples = new Map([["acme.Field", 'import { acme } from "./generated.ts";\n\nexport default () => <acme.Field label="Name" />;\n']]);

    it("writes each component as a section: what it is, its props, events, commands and its example", () => {
        const md = generateMd([field_, note], examples);
        assert.match(md, /\n## acme\.Field\n\nOne line of input\.\n\nTakes no children\. Takes the \[layout props\]\(#layout-props\)\.\n/);
        assert.match(md, /\| `label` \| `string` \| \*\*required\*\* \|  \|/);
        assert.match(md, /\| `initialText` \| `string` \| `""` \| \*initial\* \|/);
        assert.match(md, /\| `inset` \| `number` dp \| `8` \| space around the text \|/);
        assert.match(md, /\| `keyboard` \| `"text" \\\| "number"` \| `"text"` \|  \|/, "a bar inside a cell is escaped, or it ends the cell");
        assert.match(md, /\| `onChange` \| `\{ text: string \}` \| `text`: what the field holds now \|/);
        assert.match(md, /\| `onClear` \|  \|  \|/);
        assert.match(md, /\| Command \| Arguments \|  \|\n\| --- \| --- \| --- \|\n\| `focus` \|  \|  \|/);
        assert.match(md, /\n```tsx\nimport \{ acme \} from "\.\/generated\.ts";\n\nexport default \(\) => <acme\.Field label="Name" \/>;\n```\n/);
        assert.match(md, /\n## acme\.Note\n\nTakes children\. \*No layout props\.\*\n/);
        assert.match(md, /## Layout props\n[\s\S]*\| `weight` \| `number` \|  \| share of the parent's/);
        assert.match(md, /Colour tokens, for any `ColorValue`: `primary`, /);
    });

    it("gives the same reference as data", () => {
        const json = JSON.parse(generateJson([field_, note], examples)) as { layoutProps: Record<string, unknown>; colorTokens: string[]; textStyles: string[]; components: Record<string, unknown>[] };
        assert.deepEqual(json.components.map((c) => c["name"]), ["acme.Field", "acme.Note"]);
        assert.deepEqual((json.components[0]!["props"] as Record<string, unknown>)["inset"], { kind: "dp", default: 8, doc: "space around the text" });
        assert.equal(json.components[0]!["example"], examples.get("acme.Field"));
        assert.ok(!("example" in json.components[1]!), "no example was given for it");
        assert.ok("weight" in json.layoutProps && "weightFill" in json.layoutProps);
        assert.ok(json.colorTokens.includes("primary") && json.textStyles.includes("bodyMedium"));
    });

    it("takes one example per component, and holds each to the JSX rules of a page", async () => {
        const dir = await mkdtemp(join(tmpdir(), "tinyui-examples-"));
        try {
            await writeFile(join(dir, "acme.Field.tsx"), examples.get("acme.Field")!);
            await assert.rejects(loadExamples(dir, [field_, note]), /acme\.Note\.tsx is missing/);
            await writeFile(join(dir, "acme.Note.tsx"), "export default () => <acme.Note open>hello</acme.Note>;\n");
            await assert.rejects(loadExamples(dir, [field_, note]), /acme\.Note\.tsx:1:\d+: text children are not supported/);
            await writeFile(join(dir, "acme.Note.tsx"), "export default () => <acme.Note open />;\n");
            assert.deepEqual([...(await loadExamples(dir, [field_, note])).keys()], ["acme.Field", "acme.Note"]);
            await writeFile(join(dir, "acme.Gone.tsx"), "export default () => null;\n");
            await assert.rejects(loadExamples(dir, [field_, note]), /acme\.Gone\.tsx is no component's/);
            await assert.rejects(loadExamples(join(dir, "nowhere"), [field_]), /is not a directory/);
        } finally {
            await rm(dir, { recursive: true, force: true });
        }
    });
});
