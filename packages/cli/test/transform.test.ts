import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { transformJsx, TransformError } from "../src/transform.ts";

const t = (jsx: string) => transformJsx("page.tsx", `export default () => ${jsx};`).code;

describe("thunk wrapping", () => {
    it("wraps calls and member access, leaves identifiers and literals", () => {
        assert.match(t(`<Text text={"n: " + count()} />`), /text=\{thunk\(\(\) => \("n: " \+ count\(\)\)\)\}/);
        assert.match(t(`<Text text={props.title} />`), /thunk\(\(\) => \(props\.title\)\)/);
        assert.match(t(`<Text text={items()!} />`), /thunk\(\(\) => \(items\(\)!\)\)/);
        assert.doesNotMatch(t(`<Text text={label} size={14} flag={a && b} />`), /thunk/);
        assert.doesNotMatch(t("<Text text={`${a} / ${b}`} />"), /thunk/);
    });
    it("descends into conditionals, templates and object literals but not function bodies", () => {
        assert.match(t(`<Text text={ok ? a() : "b"} />`), /thunk/);
        assert.match(t("<Text text={`${x()}`} />"), /thunk/);
        assert.match(t(`<Row style={{ padding: gap() }} />`), /style=\{thunk\(\(\) => \(\{ padding: gap\(\) \}\)\)\}/);
        assert.doesNotMatch(t(`<Row style={{ padding: 8 }} />`), /thunk/);
        assert.doesNotMatch(t(`<Row format={(n) => fmt(n)} />`), /thunk/);
    });
    it("keeps an object literal an expression, not the arrow's block body", () => {
        const code = t(`<Row style={{ padding: gap(), margin: 4 } as Style} />`);
        assert.match(code, /thunk\(\(\) => \(\{ padding: gap\(\), margin: 4 \} as Style\)\)/);
    });
    it("never wraps ref, key and children", () => {
        const code = t(`<For each={items()} key={(it) => it.id} ref={r()} />`);
        assert.match(code, /each=\{thunk/);
        assert.doesNotMatch(code, /key=\{thunk|ref=\{thunk/);
    });
    it("wraps a handler that can come and go", () => {
        assert.match(t(`<Row onClick={ok() ? tap : undefined} />`), /onClick=\{thunk\(\(\) => \(ok\(\) \? tap : undefined\)\)\}/);
        assert.match(t(`<Row onClick={p.value === "" ? undefined : () => copy(p.value)} />`), /onClick=\{thunk/);
        assert.match(t(`<Row onClick={p.onClick} />`), /onClick=\{thunk\(\(\) => \(p\.onClick\)\)\}/);
        assert.match(t(`<TodoRow onRemove={p.onRemove!} />`), /onRemove=\{thunk/);
    });
    it("leaves a handler that stays: a function, a name, or the call that makes it", () => {
        for (const e of ["() => save(p.id)", "async () => { await save(); }", "save", "cond ? save : undefined",
            "debounce(save)", "debounce(() => save(p.id))", "(debounce(save))", "debounce(save)!", "debounce(save) as Tap", "make?.(save)", "handlers.get()"]) {
            assert.doesNotMatch(t(`<Row onClick={${e}} />`), /thunk/, e);
        }
    });
    it("applies to components the same way", () => {
        assert.match(t(`<TodoRow todo={todo()} />`), /todo=\{thunk\(\(\) => \(todo\(\)\)\)\}/);
    });
});

describe("rejected shapes", () => {
    const rejects = (jsx: string, re: RegExp) =>
        assert.throws(() => t(jsx), (e: unknown) => e instanceof TransformError && re.test(e.message));
    it("spread attributes", () => rejects(`<Text {...props} />`, /spread/));
    it("expression children", () => {
        rejects(`<Column>{list.map((x) => <A />)}</Column>`, /dynamic children/);
        rejects(`<Column>{value}</Column>`, /dynamic children/);
    });
    it("conditional children, with the Show to write instead", () => {
        const both = /write <Show when=\{cond\} fallback=\{\(\) => <B \/>\}>\{\(\) => <A \/>\}<\/Show> \(see .*#children-never-change\)$/;
        rejects(`<Column>{cond ? <A /> : <B />}</Column>`, both);
        rejects(`<Column>{(cond() ? (<A />) : (<B />))}</Column>`, both);
        rejects(`<Column><>{cond ? <A /> : <B />}</></Column>`, both);
        rejects(`<Column>{a ? <A /> : b ? <B /> : <C />}</Column>`, both);
        const one = /write <Show when=\{cond\}>\{\(\) => <A \/>\}<\/Show> \(/;
        rejects(`<Column>{cond && <A />}</Column>`, one);
        rejects(`<Column>{a && (b && <A />)}</Column>`, one);
        for (const nothing of ["null", "undefined", "false"]) rejects(`<Column>{cond ? <A /> : ${nothing}}</Column>`, one);
        rejects(`<Column>{cond ? null : <A />}</Column>`, /write <Show when=\{!cond\}>\{\(\) => <A \/>\}<\/Show> \(/);
    });
    it("conditional text and values keep the general message", () => {
        rejects(`<Text>{cond ? "a" : "b"}</Text>`, /dynamic children.*text prop/);
        rejects(`<Text>{cond && label()}</Text>`, /dynamic children.*text prop/);
        rejects(`<Column>{a ? null : undefined}</Column>`, /dynamic children/);
        rejects(`<Column>{a ? <A /> : "b"}</Column>`, /dynamic children.*text prop/);
        rejects(`<Column>{a ? <A /> : list.map((x) => <B />)}</Column>`, /dynamic children.*<For>/);
        rejects(`<Column>{node ?? <A />}</Column>`, /dynamic children/);
    });
    it("text children", () => rejects(`<Text>hi</Text>`, /text children/));
    it("allows a render function child and whitespace", () => {
        assert.doesNotThrow(() => t(`<Show when={x()}>\n    {() => <A />}\n</Show>`));
    });
    it("allows a component to hand its children on", () => {
        assert.doesNotThrow(() => t(`<Column><Text text="a" />{props.children}</Column>`));
        rejects(`<Column>{props["children"]}</Column>`, /dynamic children/);
        rejects(`<Column>{props.children ?? <A />}</Column>`, /dynamic children/);
        rejects(`<Column>{makeProps().children}</Column>`, /dynamic children/);
        rejects(`<Column>{(a ? p1 : p2).children}</Column>`, /dynamic children/);
        rejects(`<Column>{props.slots.children}</Column>`, /dynamic children/);
    });
    it("reports the location", () => {
        try { transformJsx("p.tsx", "const a = 1;\nconst b = <Text>hi</Text>;"); assert.fail(); }
        catch (e) { assert.equal((e as TransformError).message.slice(0, 9), "p.tsx:2:1"); }
    });
});

describe("what a function returns", () => {
    const CORE = `import { For, Fragment, Keyed, Show, Column, Text } from "tinyui-core";\n`;
    const source = (body: string) => () => transformJsx("page.tsx", CORE + body);
    const rejects = (body: string, re: RegExp) =>
        assert.throws(source(body), (e: unknown) => e instanceof TransformError && re.test(e.message), body);
    const SLOT = /places its content in the parent's children and is not a node itself; .* wrap it in a container such as <Column>/;

    it("rejects a page, a component or a render function that gives back a slot", () => {
        rejects(`export default () => <For each={a()} key={(x) => x}>{() => <Text />}</For>;`, /^page\.tsx:2:22: <For> places/);
        rejects(`export default function Page() { if (a) return <Column />; return (<Show when={a()}>{() => <Text />}</Show>); }`, SLOT);
        rejects(`export const Row = () => (a ? <Text /> : <Keyed by={b()}>{() => <Text />}</Keyed>);`, /<Keyed> places/);
        rejects(`export default () => <Column><Show when={a()}>{(v) => <Show when={v()}>{() => <Text />}</Show>}</Show></Column>;`, SLOT);
        rejects(`export default () => <Column><Show when={a()} fallback={() => <For each={b()} key={(x) => x}>{() => <Text />}</For>}>{() => <Text />}</Show></Column>;`, SLOT);
        rejects(`export default () => <><Text /><Text /></>;`, /<>…<\/> is several nodes/);
        rejects(`export default () => <Fragment><Text /></Fragment>;`, /<Fragment> places/);
    });
    it("follows the import: a renamed one, a namespace, and not a local of the same name", () => {
        assert.throws(() => transformJsx("p.tsx", `import { Show as When } from "tinyui-core";\nexport default () => <When when={a()}>{() => <A />}</When>;`), /<Show> places/);
        assert.throws(() => transformJsx("p.tsx", `import * as ui from "tinyui-core";\nexport default () => <ui.For each={a()} key={(x) => x}>{() => <A />}</ui.For>;`), /<For> places/);
        assert.doesNotThrow(() => transformJsx("p.tsx", `import { Show } from "./show";\nexport default () => <Show />;`));
    });
    it("allows a slot inside a container, and a nested function judged on its own", () => {
        assert.doesNotThrow(source(`export default () => <Column><Show when={a()}>{() => <Text />}</Show><For each={b()} key={(x) => x}>{() => <Column><Text /></Column>}</For></Column>;`));
        assert.doesNotThrow(source(`export default () => <Column><Text /></Column>;\nconst helper = () => { const f = () => 1; return <Column />; };`));
    });
    it("rejects an async function that gives back JSX, not an async handler", () => {
        rejects(`export default async function Page() { const d = await load(); return <Text text={d} />; }`, /^page\.tsx:2:\d+: an async function cannot return JSX: .* with resource\(\)/);
        assert.doesNotThrow(source(`export default () => <Column><Text onClick={async () => { await save(); }} /></Column>;`));
    });
    it("rejects a path that gives back something that is certainly not one node", () => {
        rejects(`export default () => (a() ? <Text /> : null);`, /^page\.tsx:2:\d+: this function returns JSX, but it returns null here/);
        rejects(`export const Row = () => a() && <Text />;`, /`… && …` gives back the falsy left side/);
        rejects(`export default function P() { if (!a()) return; return <Text />; }`, /a bare `return` gives back undefined/);
        rejects(`export default () => [<Text />, <Text />];`, /it returns an array/);
        rejects(`export default async function P() { return await (<Text />); }`, /an async function cannot return JSX/);
        assert.doesNotThrow(source(`export default () => props.icon ?? <Text />;\nexport const A = () => null ?? <Text />;\nexport const B = () => (undefined || <Text />);\nconst label = () => (a() ? "x" : null);\nexport const Row = () => (a() ? <Text /> : fallback());`), "a value it cannot judge, and a function that returns no JSX");
    });
    it("rejects importing thunk: the build inserts it", () => {
        assert.throws(() => transformJsx("p.tsx", `import { Column, thunk } from "tinyui-core";\nexport default () => <Column />;`), (e: unknown) => e instanceof TransformError && /^p\.tsx:1:18: thunk is inserted by the build/.test(e.message));
        assert.throws(() => transformJsx("p.tsx", `import * as ui from "tinyui-core";\nexport default () => <ui.Text text={ui.thunk(() => a())} />;`), /^Error: p\.tsx:2:\d+: thunk is inserted by the build/);
        assert.doesNotThrow(() => transformJsx("p.tsx", `import type { thunk } from "tinyui-core";\nimport { type thunk as T, Column } from "tinyui-core";\nexport default () => <Column />;`), "a type-only import does not wrap anything");
    });
});

describe("source map", () => {
    it("maps back to the tsx file with content", () => {
        const { map } = transformJsx("pages/home.tsx", `export default () => <Text text={count()} />;`);
        const parsed = JSON.parse(map);
        assert.deepEqual(parsed.sources, ["pages/home.tsx"]);
        assert.ok(parsed.sourcesContent[0].includes("count()"));
    });
});
