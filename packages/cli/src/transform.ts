import MagicString from "magic-string";
import { parseSync } from "oxc-parser";

/** Attributes the compiler never wraps: docs/jsx-transform.md §2. */
const NEVER_WRAP = /^(ref|key|children)$/;
const EVENT = /^on[A-Z]/;

export interface TransformResult {
    code: string;
    /** JSON source map, v3; `sources` holds the input path. */
    map: string;
}

export class TransformError extends Error {
    readonly file: string;
    readonly line: number;
    readonly column: number;
    constructor(file: string, line: number, column: number, message: string) {
        super(`${file}:${line}:${column}: ${message}`);
        this.file = file;
        this.line = line;
        this.column = column;
    }
}

/**
 * Wraps dynamic JSX attribute expressions in `thunk(() => …)` and rejects children shapes the
 * runtime cannot handle (docs/jsx-transform.md). JSX → `h()` and type erasure stay with esbuild.
 */
export function transformJsx(file: string, source: string): TransformResult {
    const { program, errors } = parseSync(file, source, { lang: "tsx" });
    if (errors.length > 0) {
        const e = errors[0]!;
        const at = e.labels?.[0]?.start ?? 0;
        const { line, column } = position(source, at);
        throw new TransformError(file, line, column, e.message);
    }
    const ms = new MagicString(source);
    const ctx: Ctx = { file, source, ms, ...coreImports(file, source, program as unknown as AnyNode) };
    walk(program as unknown as AnyNode, (node) => {
        if (FUNCTIONS.has(node.type)) {
            visitFunction(ctx, node);
        } else if (node.type === "MemberExpression" && isNamespaceThunk(ctx, node)) {
            fail(ctx, node, THUNK_MESSAGE, "thunk");
        } else if (node.type === "JSXElement") {
            for (const attr of (node["openingElement"] as AnyNode)["attributes"] as AnyNode[]) visitAttribute(ctx, attr);
            visitChildren(ctx, node["children"] as AnyNode[]);
        } else if (node.type === "JSXFragment") {
            visitChildren(ctx, node["children"] as AnyNode[]);
        }
    });
    return {
        code: ms.toString(),
        map: ms.generateMap({ source: file, includeContent: true, hires: "boundary" }).toString(),
    };
}

interface Ctx {
    file: string;
    source: string;
    ms: MagicString;
    /** Local names of the `tinyui-core` exports that render into a slot of the parent instead of one node. */
    slots: Map<string, string>;
    /** Local names of `import * as … from "tinyui-core"`. */
    namespaces: Set<string>;
}
type AnyNode = { type: string; start: number; end: number; [k: string]: unknown };

/** What these return is a slot in the parent's children, not a node: docs/jsx-transform.md §3. */
const SLOT_EXPORTS = new Set(["For", "Show", "Keyed", "Fragment"]);

const FUNCTIONS = new Set(["FunctionDeclaration", "FunctionExpression", "ArrowFunctionExpression"]);

const THUNK_MESSAGE = "thunk is inserted by the build around every dynamic prop; write the expression itself, as in text={count()}, and drop the import";

/** `ui.thunk` with `import * as ui from "tinyui-core"`: the same double wrap as importing it by name. */
function isNamespaceThunk(ctx: Ctx, node: AnyNode): boolean {
    const object = node["object"] as AnyNode;
    const property = node["property"] as AnyNode;
    return node["computed"] !== true && object.type === "Identifier" && ctx.namespaces.has(object["name"] as string) && property["name"] === "thunk";
}

/** Reads the file's imports of `tinyui-core`, rejecting `thunk`: the build inserts it, a hand-written one wraps twice. */
function coreImports(file: string, source: string, program: AnyNode): Pick<Ctx, "slots" | "namespaces"> {
    const slots = new Map<string, string>();
    const namespaces = new Set<string>();
    for (const statement of program["body"] as AnyNode[]) {
        if (statement.type !== "ImportDeclaration" || (statement["source"] as AnyNode)["value"] !== "tinyui-core") continue;
        for (const specifier of (statement["specifiers"] as AnyNode[] | null) ?? []) {
            const local = (specifier["local"] as AnyNode)["name"] as string;
            if (specifier.type === "ImportNamespaceSpecifier") {
                namespaces.add(local);
                continue;
            }
            if (specifier.type !== "ImportSpecifier") continue;
            const imported = specifier["imported"] as AnyNode;
            const name = (imported["name"] ?? imported["value"]) as string;
            if (name === "thunk" && statement["importKind"] !== "type" && specifier["importKind"] !== "type") {
                const { line, column } = position(source, specifier.start);
                throw new TransformError(file, line, column, withGuide(THUNK_MESSAGE, "thunk"));
            }
            if (SLOT_EXPORTS.has(name)) slots.set(local, name);
        }
    }
    return { slots, namespaces };
}

/**
 * A component, a page and the render function of `Show` / `For` / `Keyed` / `AnimatedShow` / `BottomSheet` / `Dialog` must each give back
 * exactly one node; the runtime finds out only when it mounts them. Any function returning JSX is one of those: JSX
 * is accepted nowhere else a function's result could go (§3, children positions).
 */
function visitFunction(ctx: Ctx, fn: AnyNode) {
    const { jsx, others } = returned(fn);
    if (jsx.length === 0) return;
    if (fn["async"] === true) {
        fail(ctx, jsx[0]!, "an async function cannot return JSX: a component is built synchronously, and an async one hands back a Promise; load data with resource() and show it with <Show>", "async");
    }
    for (const node of jsx) {
        const slot = node.type === "JSXFragment" ? "Fragment" : slotName(ctx, (node["openingElement"] as AnyNode)["name"] as AnyNode);
        if (slot === undefined) continue;
        const what = node.type === "JSXFragment" ? "<>…</> is several nodes" : `<${slot}> places its content in the parent's children and is not a node itself`;
        fail(ctx, node, `${what}; a component, a page and the render function of Show / For / Keyed / AnimatedShow / BottomSheet / Dialog return exactly one node: wrap it in a container such as <Column>`, "oneNode");
    }
    for (const { node, what } of others) {
        fail(ctx, node, `this function returns JSX, but ${what} here; a component, a page and the render function of Show / For / Keyed / AnimatedShow / BottomSheet / Dialog return exactly one node on every path: show or hide a part with <Show>, a list with <For>`, "oneNode");
    }
}

/**
 * What a function gives back, through conditionals, casts and `await`: the JSX, and what is certainly not one node
 * (a literal, an array, a bare `return`, the falsy side of `&&`). Anything else, such as a variable or a call, is not
 * followed. Nested functions are visited on their own.
 */
function returned(fn: AnyNode): { jsx: AnyNode[]; others: { node: AnyNode; what: string }[] } {
    const jsx: AnyNode[] = [];
    const others: { node: AnyNode; what: string }[] = [];
    const collect = (expr: AnyNode) => {
        switch (expr.type) {
            case "JSXElement":
            case "JSXFragment":
                jsx.push(expr);
                return;
            case "ParenthesizedExpression":
            case "TSAsExpression":
            case "TSSatisfiesExpression":
            case "TSNonNullExpression":
                return collect(expr["expression"] as AnyNode);
            case "AwaitExpression":
                return collect(expr["argument"] as AnyNode);
            case "ConditionalExpression":
                collect(expr["consequent"] as AnyNode);
                return collect(expr["alternate"] as AnyNode);
            case "LogicalExpression":
                if (expr["operator"] === "&&") others.push({ node: expr, what: "`… && …` gives back the falsy left side when it is false" });
                // a literal on the left of || / ?? decides the branch rather than being returned: only follow it otherwise
                else if (!isLiteral(expr["left"] as AnyNode)) collect(expr["left"] as AnyNode);
                return collect(expr["right"] as AnyNode);
            case "SequenceExpression":
                return collect((expr["expressions"] as AnyNode[]).at(-1)!);
            case "Literal":
                return void others.push({ node: expr, what: `it returns ${ctxText(expr)}` });
            case "TemplateLiteral":
                return void others.push({ node: expr, what: "it returns a string" });
            case "ArrayExpression":
                // an array of JSX is a function returning JSX too, the usual way several roots are attempted
                for (const element of expr["elements"] as (AnyNode | null)[]) if (element?.type === "JSXElement" || element?.type === "JSXFragment") jsx.push(element);
                return void others.push({ node: expr, what: "it returns an array (wrap the nodes in one container)" });
            case "Identifier":
                if (expr["name"] === "undefined") others.push({ node: expr, what: "it returns undefined" });
                return;
        }
    };
    const body = fn["body"] as AnyNode | null;
    if (!body) return { jsx, others };
    if (fn["expression"] === true || body.type !== "BlockStatement") {
        collect(body);
        return { jsx, others };
    }
    const statements = (node: AnyNode) => {
        if (FUNCTIONS.has(node.type) || node.type === "ClassDeclaration" || node.type === "ClassExpression") return;
        if (node.type === "ReturnStatement") {
            const argument = node["argument"] as AnyNode | null;
            return argument ? collect(argument) : void others.push({ node, what: "a bare `return` gives back undefined" });
        }
        for (const value of Object.values(node)) {
            if (Array.isArray(value)) {
                for (const item of value) if (isNode(item)) statements(item);
            } else if (isNode(value)) {
                statements(value);
            }
        }
    };
    for (const statement of body["body"] as AnyNode[]) statements(statement);
    return { jsx, others };
}

function isLiteral(expr: AnyNode): boolean {
    if (expr.type === "ParenthesizedExpression") return isLiteral(expr["expression"] as AnyNode);
    return expr.type === "Literal" || expr.type === "TemplateLiteral" || (expr.type === "Identifier" && expr["name"] === "undefined");
}

/** A literal as the source writes it, shortened. */
function ctxText(literal: AnyNode): string {
    const raw = literal["raw"];
    if (typeof raw === "string") return raw.length > 20 ? `${raw.slice(0, 20)}…` : raw;
    return String(literal["value"]);
}

/** `Show`, or `ui.Show` with `import * as ui from "tinyui-core"`, under whatever local name it was imported as. */
function slotName(ctx: Ctx, name: AnyNode): string | undefined {
    if (name.type === "JSXIdentifier") return ctx.slots.get(name["name"] as string);
    if (name.type === "JSXMemberExpression") {
        const object = name["object"] as AnyNode;
        const property = (name["property"] as AnyNode)["name"] as string;
        if (object.type === "JSXIdentifier" && ctx.namespaces.has(object["name"] as string) && SLOT_EXPORTS.has(property)) return property;
    }
    return undefined;
}

function visitAttribute(ctx: Ctx, attr: AnyNode) {
    if (attr.type === "JSXSpreadAttribute") {
        fail(ctx, attr, "spread attributes are not supported: spreading evaluates getters into a snapshot; list the props explicitly", "props");
    }
    const name = attributeName(attr);
    const value = attr["value"] as AnyNode | null;
    if (!value || value.type !== "JSXExpressionContainer") return;
    const expr = value["expression"] as AnyNode;
    if (expr.type === "JSXEmptyExpression") return;
    if (NEVER_WRAP.test(name)) return;
    if (!isDynamic(expr)) return;
    // a call that makes the handler (`debounce(save)`) runs once: a component reading its prop again must get the same function
    if (EVENT.test(name) && isCall(expr)) return;
    // parenthesised: an object literal would otherwise read as the arrow's block body, a sequence as two arguments
    ctx.ms.prependLeft(expr.start, "thunk(() => (");
    ctx.ms.appendRight(expr.end, "))");
}

function visitChildren(ctx: Ctx, children: AnyNode[]) {
    for (const child of children) {
        if (child.type === "JSXText") {
            if ((ctx.source.slice(child.start, child.end)).trim() !== "") {
                fail(ctx, child, "text children are not supported; pass text through a prop such as text=\"…\"", "children");
            }
        } else if (child.type === "JSXExpressionContainer") {
            const expr = child["expression"] as AnyNode;
            if (expr.type === "JSXEmptyExpression") continue;
            if (expr.type !== "ArrowFunctionExpression" && expr.type !== "FunctionExpression" && !isForwardedChildren(expr)) {
                fail(ctx, child, conditionalChild(expr) ?? "dynamic children are not supported; use <Show> for conditions, <For> for lists, and a text prop for text ({props.children} is the one expression allowed)", "children");
            }
        }
    }
}

/** For `cond ? <A /> : <B />` and `cond && <A />` as a child, the message with the `<Show>` to write instead; undefined for anything else. */
function conditionalChild(expr: AnyNode): string | undefined {
    const inner = unwrapped(expr);
    let written: string, show: string;
    if (inner.type === "LogicalExpression" && inner["operator"] === "&&" && isJsxBranch(inner["right"] as AnyNode)) {
        written = "{cond && <A />}";
        show = "<Show when={cond}>{() => <A />}</Show>";
    } else if (inner.type === "ConditionalExpression") {
        const yes = inner["consequent"] as AnyNode, no = inner["alternate"] as AnyNode;
        if (isJsxBranch(yes) && isNothing(no)) {
            written = "{cond ? <A /> : null}";
            show = "<Show when={cond}>{() => <A />}</Show>";
        } else if (isNothing(yes) && isJsxBranch(no)) {
            written = "{cond ? null : <A />}";
            show = "<Show when={!cond}>{() => <A />}</Show>";
        } else if (isJsxBranch(yes) && isJsxBranch(no)) {
            written = "{cond ? <A /> : <B />}";
            show = "<Show when={cond} fallback={() => <B />}>{() => <A />}</Show>";
        } else {
            return undefined;
        }
    } else {
        return undefined;
    }
    return `${written} is not supported as a child: children are built once and would not follow the condition; write ${show}`;
}

/** JSX, or a further condition that ends in JSX. */
function isJsxBranch(expr: AnyNode): boolean {
    const inner = unwrapped(expr);
    if (inner.type === "ConditionalExpression") return isJsxBranch(inner["consequent"] as AnyNode) || isJsxBranch(inner["alternate"] as AnyNode);
    if (inner.type === "LogicalExpression") return isJsxBranch(inner["right"] as AnyNode);
    return inner.type === "JSXElement" || inner.type === "JSXFragment";
}

/** What a branch that shows nothing is written as. */
function isNothing(expr: AnyNode): boolean {
    const inner = unwrapped(expr);
    return (inner.type === "Literal" && (inner["value"] === false || inner["raw"] === "null")) || (inner.type === "Identifier" && inner["name"] === "undefined");
}

function unwrapped(expr: AnyNode): AnyNode {
    return expr.type === "ParenthesizedExpression" ? unwrapped(expr["expression"] as AnyNode) : expr;
}

/** `props.children`, a plain name and the property `children`: a component handing its children on. Nothing computed gets through. */
function isForwardedChildren(expr: AnyNode): boolean {
    if (expr.type !== "MemberExpression" || expr["computed"] === true) return false;
    const property = expr["property"] as AnyNode;
    return (expr["object"] as AnyNode).type === "Identifier" && property.type === "Identifier" && property["name"] === "children";
}

function attributeName(attr: AnyNode): string {
    const n = attr["name"] as AnyNode;
    if (n.type === "JSXNamespacedName") return `${(n["namespace"] as AnyNode)["name"]}:${(n["name"] as AnyNode)["name"]}`;
    return n["name"] as string;
}

/** Whether the whole expression is one call, seen through parentheses, `?.` and type syntax. */
function isCall(node: AnyNode): boolean {
    switch (node.type) {
        case "CallExpression":
            return true;
        case "ChainExpression":
        case "ParenthesizedExpression":
        case "TSAsExpression":
        case "TSSatisfiesExpression":
        case "TSNonNullExpression":
            return isCall(node["expression"] as AnyNode);
    }
    return false;
}

/** True when the expression can read a signal: it contains a call or a property access outside any function body. */
function isDynamic(node: AnyNode): boolean {
    switch (node.type) {
        case "CallExpression":
        case "MemberExpression":
        case "ChainExpression":
        case "NewExpression":
        case "TaggedTemplateExpression":
            return true;
        case "ArrowFunctionExpression":
        case "FunctionExpression":
        case "JSXElement":
        case "JSXFragment":
        case "Literal":
        case "Identifier":
        case "ThisExpression":
            return false;
    }
    for (const value of Object.values(node)) {
        if (Array.isArray(value)) {
            for (const item of value) if (isNode(item) && isDynamic(item)) return true;
        } else if (isNode(value) && isDynamic(value)) {
            return true;
        }
    }
    return false;
}

function walk(node: AnyNode, visit: (n: AnyNode) => void) {
    visit(node);
    for (const value of Object.values(node)) {
        if (Array.isArray(value)) {
            for (const item of value) if (isNode(item)) walk(item, visit);
        } else if (isNode(value)) {
            walk(value, visit);
        }
    }
}

function isNode(v: unknown): v is AnyNode {
    return typeof v === "object" && v !== null && typeof (v as AnyNode).type === "string" && typeof (v as AnyNode).start === "number";
}

/**
 * The section of the page guide each error is explained in: it ships in tinyui-core, so the path is one a page
 * project has, and the version matches the build that reported it. Kept in step with the headings by a test.
 */
export const GUIDE_SECTIONS = {
    props: "props-are-live",
    children: "children-never-change",
    oneNode: "exactly-one-node",
    async: "loading-data",
    thunk: "coming-from-react-or-solid",
} as const;

function withGuide(message: string, section: keyof typeof GUIDE_SECTIONS): string {
    return `${message} (see node_modules/tinyui-core/docs/guide.md#${GUIDE_SECTIONS[section]})`;
}

function fail(ctx: Ctx, node: AnyNode, message: string, section?: keyof typeof GUIDE_SECTIONS): never {
    if (section) message = withGuide(message, section);
    const { line, column } = position(ctx.source, node.start);
    throw new TransformError(ctx.file, line, column, message);
}

function position(source: string, offset: number): { line: number; column: number } {
    let line = 1, last = 0;
    for (let i = 0; i < offset; i++) if (source.charCodeAt(i) === 10) { line++; last = i + 1; }
    return { line, column: offset - last + 1 };
}
