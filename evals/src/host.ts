// A host for one page, in node: what Kotlin is to the runtime, without Compose. It takes the patches the page ships
// and keeps the node tree they describe, answers the page's calls from what the test gives it, and delivers taps,
// input and timers the way the real host does: one entry, the microtasks it queued, then flush (docs/runtime-api.md §9).
//
// It imports nothing of TinyUI itself. The page under test brings its own runtime, the one installed next to it, and
// this file only talks to it over the bridge globals, so a page is graded against the packages it was written for.
import { readdir, readFile } from "node:fs/promises";
import { join } from "node:path";
import { pathToFileURL } from "node:url";

/** One node of the tree the page built, as the host holds it after the patches so far. */
export interface UINode {
    id: number;
    type: string;
    /** Props as last set; an event the page handles is `true` under its name (docs/patch-protocol.md §2). */
    props: Record<string, unknown>;
    children: UINode[];
    parent: UINode | null;
}

export interface HttpRequest {
    channel: string;
    method: string;
    url: string;
    body?: unknown;
    headers?: Record<string, string>;
}

/** What a rejected host call carries (docs/native-api.md §14). */
export class HostFailure extends Error {
    readonly code: string;
    readonly details: Record<string, unknown>;
    constructor(code: string, message = code, details: Record<string, unknown> = {}) {
        super(message);
        this.code = code;
        this.details = details;
    }
}

export interface OpenOptions {
    /** The props the page is opened with. */
    props?: Record<string, unknown>;
    /** The language the host is in; defaults to the package's `defaultLocale`, else "en". */
    locale?: string;
    /** What the package's storage holds before the page opens. */
    storage?: Record<string, unknown>;
    /** Answers `http` requests: the value is the response body (status 200), a thrown [HostFailure] the rejection. */
    http?: (request: HttpRequest) => unknown | Promise<unknown>;
    /** Answers `ui.confirm`; without it every confirm is accepted. */
    confirm?: (options: Record<string, unknown>) => boolean;
    /** Answers any other asynchronous capability by its bridge name (`host.call` names, `ui.pickDate`…). */
    calls?: Record<string, (args: Record<string, unknown>) => unknown | Promise<unknown>>;
    /** Start with [Page.holding] on: the calls the page makes while mounting stay unanswered until `settle()`. */
    holding?: boolean;
}

interface Bridge {
    mount(page: unknown, propsJson: string, hostJson: string): void;
    unmount(): void;
    dispatch(nodeId: number, event: string, payloadJson: string): void;
    resolve(cbId: number, resultJson: string): void;
    reject(cbId: number, errorJson: string): void;
    emit(topic: string, payloadJson: string): void;
    flush(): void;
}

// The runtime installs its host-backed timers only where there are none (the engine has none). Taking node's away
// before a runtime loads makes its page's setTimeout go through this host, where the test owns the clock; taking the
// last runtime's away does the same for the next one.
const g = globalThis as Record<string, unknown>;
const immediate = setImmediate;
function bareEngine(): void {
    for (const name of ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "__tinyui"]) delete g[name];
}

/** Everything queued by what just ran has run: promise callbacks, and the ones they queued. */
const drain = () => new Promise<void>((done) => immediate(done));

let opened = 0;
let live: Page | null = null;

export class Page {
    /** The root container, id 0; the page's one root node is its only child. */
    readonly container: UINode = { id: 0, type: "", props: {}, children: [], parent: null };
    /** Fire-and-forget messages the page sent, oldest first: `navigation.push`, `analytics.track`… */
    readonly sent: { name: string; args: Record<string, unknown> }[] = [];
    /** Asynchronous capabilities the page called, oldest first: `ui.toast`, `http.request`… */
    readonly calls: { name: string; args: Record<string, unknown> }[] = [];
    /** One-off commands the page sent to nodes (`ref.cmd`), oldest first. */
    readonly commands: { node: UINode; name: string; args: Record<string, unknown> }[] = [];
    /** What went wrong on the way: errors thrown by handlers (E1), by rendering (E2), and patches that made no sense (E5). */
    readonly errors: string[] = [];
    readonly storage = new Map<string, string>();
    /**
     * While true the host answers nothing by itself: what the page asked for stays on its way, so a test can look at
     * the page as it is while it waits (a loading indicator, a disabled button). `settle()` answers what is waiting.
     */
    holding: boolean;

    #nodes = new Map<number, UINode>([[0, this.container]]);
    #fields = new Map<number, string>();
    #tabs = new Map<number, unknown>();
    #refreshing = new Set<number>();
    /** The open nodes of [MODAL], in the order they opened: the last one is on top. */
    #modals = new Set<UINode>();
    /** Those the user closed while the page still says `open`: the real ones stay away until `open` goes false and true. */
    #dismissed = new Set<UINode>();
    #queue: { name: string; cbId: number; args: Record<string, unknown> }[] = [];
    #timers: { cbId: number; at: number }[] = [];
    #now = 0;
    #strings: Record<string, Record<string, string>>;
    #defaultLocale: string;
    #locale: string;
    #options: OpenOptions;
    #bridge!: Bridge;

    constructor(options: OpenOptions, strings: Record<string, Record<string, string>>, defaultLocale: string) {
        this.#options = options;
        this.#strings = strings;
        this.#defaultLocale = defaultLocale;
        this.#locale = options.locale ?? defaultLocale;
        this.holding = options.holding ?? false;
        for (const [key, value] of Object.entries(options.storage ?? {})) this.storage.set(key, JSON.stringify(value));
    }

    /** Installs this page's side of the bridge; the runtime reads the globals at each call. */
    install(): void {
        g["__host_apply"] = (json: string) => this.#apply(JSON.parse(json) as unknown[][]);
        g["__host_call"] = (name: string, cbId: number, args: string) => {
            if (name === "timer.schedule") {
                this.#timers.push({ cbId, at: this.#now + Number((JSON.parse(args) as { ms?: number }).ms ?? 0) });
                return;
            }
            const parsed = JSON.parse(args) as Record<string, unknown>;
            this.calls.push({ name, args: parsed });
            this.#queue.push({ name, cbId, args: parsed });
        };
        g["__host_send"] = (name: string, args: string) => {
            const parsed = JSON.parse(args) as Record<string, unknown>;
            if (name === "timer.cancel") this.#timers = this.#timers.filter((t) => t.cbId !== parsed["cbId"]);
            else if (name === "storage.remove") this.storage.delete(String(parsed["key"]));
            else if (name === "storage.clear") this.storage.clear();
            else this.sent.push({ name, args: parsed });
        };
        g["__host_query"] = (name: string, args: string) => this.#query(name, JSON.parse(args || "{}") as Record<string, unknown>);
        g["__host_report"] = (kind: string, detail: string) => {
            const d = JSON.parse(detail) as { message?: string; stack?: string };
            this.errors.push(`${kind}: ${d.stack ?? d.message ?? detail}`);
        };
    }

    async mount(page: unknown): Promise<void> {
        this.#bridge = g["__tinyui"] as Bridge;
        if (!this.#bridge) throw new Error("the page did not load the TinyUI runtime: nothing it imports is tinyui-core");
        const hostJson = JSON.stringify({ components: {}, capabilities: [] });
        await this.#entry(() => this.#bridge.mount(page, JSON.stringify(this.#options.props ?? {}), hostJson));
        await this.#rest();
    }

    /** The page's root node. */
    get root(): UINode {
        const root = this.container.children[0];
        if (!root) throw new Error("the page has no root node: it failed to mount" + (this.errors.length ? `\n${this.errors.join("\n")}` : ""));
        return root;
    }

    /**
     * Every node a user could see right now, in document order. Left out: `invisible` nodes, closed sheets, dialogs,
     * menus and popovers, the choices of a closed `Select`, and what is under the tabs of a `TabPager` that are not showing.
     */
    visible(): UINode[] {
        const out: UINode[] = [];
        const walk = (node: UINode) => {
            if (node.props["invisible"] === true) return;
            if (FLOATING.has(node.type) && !this.#showing(node)) return;
            if (node.type === "Option" && node.parent?.type === "Select") return;
            out.push(node);
            if (node.type === "Tab" && node.parent?.type === "TabPager" && this.showing(node.parent) !== node.props["value"]) return;
            node.children.forEach(walk);
        };
        this.container.children.forEach(walk);
        return out;
    }

    /** Whether a floating node is up: the page opened it, and the user has not closed it since. */
    #showing(node: UINode): boolean {
        return node.props["open"] === true && !this.#dismissed.has(node);
    }

    /** The value of the tab a `TabPager` is on: where the user or the page's `select` command last took it, else where it started. */
    showing(pager: UINode): unknown {
        const tabs = pager.children.filter((c) => c.type === "Tab").map((c) => c.props["value"]);
        const at = this.#tabs.get(pager.id) ?? pager.props["initialValue"];
        return tabs.includes(at) ? at : tabs[0];
    }

    /**
     * The user picks the choice labelled [text] in [container]: a tab of `Tabs` or `TabPager`, an item of an open
     * `Menu`, a choice of a `Select`. The page hears the value it gave that choice; a `Menu` then reports that it closed.
     */
    async choose(container: UINode, text: string): Promise<void> {
        const kind = container.type === "TabPager" ? "Tab" : "Option";
        const choice = container.children.find((c) => c.type === kind && c.props["text"] === text);
        if (!choice) throw new Error(`${container.type} #${container.id} has no ${kind} labelled ${JSON.stringify(text)}. On screen:\n${this.dump()}`);
        if (container.type === "Menu" && !this.#showing(container)) throw new Error(`Menu #${container.id} is closed: a user cannot pick from it`);
        const value = choice.props["value"];
        if (container.type === "TabPager") {
            this.#tabs.set(container.id, value);
            if (container.props["onChange"] === true) await this.fire(container, "onChange", { value });
        } else {
            // both leave the real menu at once, whatever the page does with the first
            const dismisses = container.type === "Menu" && container.props["onDismiss"] === true;
            if (container.type === "Menu") this.#dismissed.add(container);
            await this.fire(container, "onSelect", { value });
            if (dismisses) {
                await this.#entry(() => this.#bridge.dispatch(container.id, "onDismiss", "{}"));
                await this.#rest();
            }
        }
    }

    /** The visible nodes of [type], optionally only those [where] holds for. */
    all(type: string, where: (node: UINode) => boolean = () => true): UINode[] {
        return this.visible().filter((n) => n.type === type && where(n));
    }

    /** The one visible node of [type] that [where] holds for; none or several is an error that says what is there. */
    one(type: string, where: (node: UINode) => boolean = () => true): UINode {
        const found = this.all(type, where);
        if (found.length !== 1) throw new Error(`expected one ${type} here, found ${found.length}. On screen:\n${this.dump()}`);
        return found[0]!;
    }

    /** The words on screen, in order: every `Text`, and the labels of buttons, tabs and menu items. Field placeholders are not among them. */
    texts(): string[] {
        return this.visible().filter((n) => TEXTUAL.has(n.type) && typeof n.props["text"] === "string" && n.props["text"] !== "").map((n) => n.props["text"] as string);
    }

    /** The visible node of [type] (any type when omitted) whose `text` is [text] or matches it. */
    byText(text: string | RegExp, type?: string): UINode {
        const matches = (n: UINode) => typeof n.props["text"] === "string" && (typeof text === "string" ? n.props["text"] === text : text.test(n.props["text"] as string));
        const found = this.visible().filter((n) => (type === undefined || n.type === type) && matches(n));
        if (found.length !== 1) throw new Error(`expected one ${type ?? "node"} with text ${String(text)}, found ${found.length}. On screen:\n${this.dump()}`);
        return found[0]!;
    }

    /** Whether some visible text is [text] or matches it. */
    shows(text: string | RegExp): boolean {
        return this.texts().some((t) => (typeof text === "string" ? t === text : text.test(t)));
    }

    /**
     * What the user does to [node]: the event reaches the page only if the page handles it on that node, or, for a tap,
     * on the nearest ancestor that does, as a tap on a label inside a clickable row lands on the row.
     */
    async fire(node: UINode, event: string, payload: Record<string, unknown> = {}): Promise<void> {
        let target: UINode | null = node;
        if (event === "onClick") while (target && target.props[event] !== true) target = target.parent;
        if (!target || target.props[event] !== true) throw new Error(`${node.type} #${node.id} has no ${event} handler, so nothing would happen. On screen:\n${this.dump()}`);
        if (target.props["enabled"] === false) throw new Error(`${target.type} #${target.id} is disabled: a user cannot ${event} it`);
        const id = target.id;
        if (event === "onDismiss" && MODAL.has(target.type)) this.#dismissed.add(target);
        await this.#entry(() => this.#bridge.dispatch(id, event, JSON.stringify(payload)));
        await this.#rest();
    }

    /**
     * The user closes an open sheet, dialog or menu: a tap outside, a swipe, system back. It goes whatever the page does,
     * then says so (`onDismiss`) if the page listens. A page that leaves `open` true cannot open it again.
     */
    async dismiss(node: UINode): Promise<void> {
        if (!MODAL.has(node.type)) throw new Error(`${node.type} #${node.id} is not something a user can close`);
        if (!this.#showing(node)) throw new Error(`${node.type} #${node.id} is closed already. On screen:\n${this.dump()}`);
        if (node.props["onDismiss"] === true) await this.fire(node, "onDismiss");
        else this.#dismissed.add(node);
    }

    /** A tap. */
    click(node: UINode): Promise<void> {
        return this.fire(node, "onClick");
    }

    /**
     * The user types [text] into a field, replacing what it held. The field keeps the text itself (docs/adr-004), so
     * this works whether or not the page listens: `onChange` goes out if the page handles it, and a `CodeField` filled
     * to its last cell reports `onComplete`.
     */
    async type(node: UINode, text: string): Promise<void> {
        if (node.type !== "TextField" && node.type !== "CodeField") throw new Error(`${node.type} #${node.id} is not a field a user can type into`);
        if (node.props["enabled"] === false) throw new Error(`${node.type} #${node.id} is disabled: a user cannot type into it`);
        this.#fields.set(node.id, text);
        if (node.props["onChange"] === true) await this.fire(node, "onChange", { text });
        if (node.type === "CodeField" && text.length === Number(node.props["length"] ?? 6) && node.props["onComplete"] === true) await this.fire(node, "onComplete", { text });
    }

    /** The user presses the keyboard's action key in a `TextField`: `onCommit` with what the field holds. */
    async commit(node: UINode): Promise<void> {
        if (node.props["onCommit"] === true) await this.fire(node, "onCommit", { text: this.fieldText(node) });
    }

    /**
     * The user presses system back. True when the page took it: an open sheet, dialog or menu closes, the one opened
     * last if there are several, and says so (`onDismiss`); else an enabled `BackHandler` is listening (the last one, of
     * several) and its `onBack` ran. False when nothing in the page holds it back: the host closes the page.
     */
    async back(): Promise<boolean> {
        const visible = this.visible();
        const modal = [...this.#modals].filter((n) => visible.includes(n)).at(-1);
        if (modal) {
            await this.dismiss(modal);
            return true;
        }
        const handler = visible.filter((n) => n.type === "BackHandler" && n.props["enabled"] !== false && n.props["onBack"] === true).at(-1);
        if (!handler) return false;
        await this.fire(handler, "onBack");
        return true;
    }

    /** The user pulls a `PullToRefresh` down past its threshold: `onRefresh`, and the indicator shows until the page's `finish`. */
    async pull(node: UINode): Promise<void> {
        if (node.type !== "PullToRefresh") throw new Error(`${node.type} #${node.id} is not a PullToRefresh`);
        if (node.props["enabled"] === false) throw new Error(`PullToRefresh #${node.id} is disabled: a pull does nothing`);
        this.#refreshing.add(node.id);
        await this.fire(node, "onRefresh");
    }

    /** Whether a `PullToRefresh` is showing its indicator: pulled, and not yet told to `finish`. */
    refreshing(node: UINode): boolean {
        return this.#refreshing.has(node.id);
    }

    /** What a field holds right now: what was typed, or set by the page's `setText` / `clear` command, else its `initialText`. */
    fieldText(node: UINode): string {
        return this.#fields.get(node.id) ?? String(node.props["initialText"] ?? "");
    }

    /** Lets [ms] of the page's time pass, running the timers that come due in order, each as its own entry. */
    async advance(ms: number): Promise<void> {
        const until = this.#now + ms;
        for (;;) {
            const due = this.#timers.filter((t) => t.at <= until).sort((a, b) => a.at - b.at)[0];
            if (!due) break;
            this.#timers = this.#timers.filter((t) => t !== due);
            this.#now = Math.max(this.#now, due.at);
            await this.#entry(() => this.#bridge.resolve(due.cbId, ""));
            await this.#rest();
        }
        this.#now = until;
    }

    /** Timers the page has armed and not cancelled. */
    get pendingTimers(): number {
        return this.#timers.length;
    }

    async #rest(): Promise<void> {
        if (!this.holding) await this.settle();
    }

    /** Answers every host call the page is waiting on, and the ones those answers lead to. */
    async settle(): Promise<void> {
        for (let rounds = 0; this.#queue.length > 0; rounds++) {
            if (rounds > 1000) throw new Error("the page keeps calling the host in a loop");
            const { name, cbId, args } = this.#queue.shift()!;
            let outcome: { ok: true; value: unknown } | { ok: false; error: HostFailure };
            try {
                outcome = { ok: true, value: await this.#answer(name, args) };
            } catch (e) {
                outcome = { ok: false, error: e instanceof HostFailure ? e : new HostFailure("E_HOST", (e as Error).message) };
            }
            await this.#entry(() => {
                if (outcome.ok) this.#bridge.resolve(cbId, outcome.value === undefined ? "" : JSON.stringify(outcome.value));
                else this.#bridge.reject(cbId, JSON.stringify({ code: outcome.error.code, message: outcome.error.message, ...outcome.error.details }));
            });
        }
    }

    /** The host tells the page something: a topic the page subscribed to (`events`, `navigation.result`, `store:<key>`). */
    async emit(topic: string, payload: unknown): Promise<void> {
        await this.#entry(() => this.#bridge.emit(topic, JSON.stringify(payload)));
        await this.#rest();
    }

    /** The App's language changes while the page is open, as when the user picks another in the settings. */
    async setLocale(locale: string): Promise<void> {
        this.#locale = locale;
        await this.emit("i18n.locale", { locale });
    }

    /** A page this one opened closed, handing back [result]: `null` when it closed with nothing (system back). */
    closed(from: string, result: unknown = null): Promise<void> {
        return this.emit("navigation.result", { result, from });
    }

    /** The visible tree as indented text, for a failure message. */
    dump(): string {
        const visible = new Set(this.visible());
        const lines: string[] = [];
        const walk = (node: UINode, depth: number) => {
            if (!visible.has(node)) return;
            const props = Object.entries(node.props).map(([k, v]) => (v === true ? k : `${k}=${JSON.stringify(v)}`)).join(" ");
            lines.push(`${"  ".repeat(depth)}<${node.type}${props ? " " + props : ""}>`);
            node.children.forEach((c) => walk(c, depth + 1));
        };
        this.container.children.forEach((c) => walk(c, 0));
        return lines.join("\n") || "(nothing)";
    }

    close(): void {
        this.#bridge?.unmount();
        if (live === this) live = null;
    }

    /** One K entry as Kotlin makes it: the entry, the microtasks it queued, then flush. A flush that throws is a page that failed (E2). */
    async #entry(fn: () => void): Promise<void> {
        try {
            fn();
            await drain();
            this.#bridge.flush();
            // nothing is animated here: what an `AnimatedShow` hides is gone at once, and the page takes it away as on a phone
            const hidden = [...this.#nodes.values()].filter((n) => n.type === "AnimatedShow" && n.props["visible"] !== true && n.children.length > 0);
            if (hidden.length === 0) return;
            for (const n of hidden) this.#bridge.dispatch(n.id, "onHidden", "{}");
            await drain();
            this.#bridge.flush();
        } catch (e) {
            const err = e as Error;
            this.errors.push(`E2: ${err.stack ?? err.message}`);
            throw new Error(`the page failed while rendering: ${err.message}`, { cause: e });
        }
    }

    async #answer(name: string, args: Record<string, unknown>): Promise<unknown> {
        const custom = this.#options.calls?.[name];
        if (custom) return custom(args);
        switch (name) {
            case "http.request": {
                if (!this.#options.http) throw new HostFailure("E_NETWORK", "this test gives the page no network");
                const body = await this.#options.http(args as unknown as HttpRequest);
                return { status: 200, headers: {}, body };
            }
            case "ui.toast": return "dismissed";
            case "ui.alert": return undefined;
            case "ui.confirm": return this.#options.confirm ? this.#options.confirm(args) : true;
            case "linking.openUrl":
            case "clipboard.setText": return undefined;
            default: throw new HostFailure("E_UNSUPPORTED", `the host has no ${name}`);
        }
    }

    #query(name: string, args: Record<string, unknown>): string {
        const locale = this.#locale;
        switch (name) {
            case "i18n.locale": return JSON.stringify(locale);
            case "i18n.timeZone": return JSON.stringify("UTC");
            case "i18n.zoneOffset": return "0";
            case "i18n.locales": return JSON.stringify(Object.keys(this.#strings));
            case "i18n.t": {
                const key = String(args["key"]);
                return JSON.stringify(this.#strings[locale]?.[key] ?? this.#strings[this.#defaultLocale]?.[key] ?? key);
            }
            case "storage.get": return this.storage.get(String(args["key"])) ?? "null";
            case "storage.set": this.storage.set(String(args["key"]), String(args["value"])); return "null";
            default: return "null";
        }
    }

    #apply(ops: unknown[][]): void {
        for (const op of ops) {
            const [kind, a, b, c] = op as [string, number, unknown, unknown];
            if (kind === "c") {
                this.#nodes.set(a, { id: a, type: String(b), props: {}, children: [], parent: null });
                continue;
            }
            if (kind === "i" || kind === "m") {
                const parent = this.#nodes.get(a);
                const node = this.#nodes.get(b as number);
                if (!parent || !node) { this.errors.push(`E5: ${JSON.stringify(op)} names a node that does not exist`); continue; }
                if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1);
                parent.children.splice(c as number, 0, node);
                node.parent = parent;
                continue;
            }
            const node = this.#nodes.get(a);
            if (!node) { this.errors.push(`E5: ${JSON.stringify(op)} names a node that does not exist`); continue; }
            if (kind === "p") {
                if (c === null) delete node.props[String(b)];
                else node.props[String(b)] = c;
                if (b === "open" && MODAL.has(node.type)) {
                    if (c === true) this.#modals.add(node);
                    else for (const set of [this.#modals, this.#dismissed]) set.delete(node);
                }
            } else if (kind === "r") {
                if (node.parent) node.parent.children.splice(node.parent.children.indexOf(node), 1);
                const drop = (n: UINode) => { this.#nodes.delete(n.id); this.#modals.delete(n); this.#dismissed.delete(n); n.children.forEach(drop); };
                drop(node);
            } else if (kind === "x") {
                const args = (c ?? {}) as Record<string, unknown>;
                this.commands.push({ node, name: String(b), args });
                if (b === "setText") this.#fields.set(node.id, String(args["text"] ?? ""));
                else if (b === "clear") this.#fields.set(node.id, "");
                else if (b === "select" && node.type === "TabPager") this.#tabs.set(node.id, args["value"]);
                else if (b === "finish") this.#refreshing.delete(node.id);
            } else {
                this.errors.push(`E5: unknown op ${JSON.stringify(op)}`);
            }
        }
    }
}

/** Nodes that float over the page and exist in the tree while closed. */
const FLOATING = new Set(["BottomSheet", "Dialog", "Popover", "Menu"]);
/** Those of them that system back closes before anything else hears of it. Not `Popover`: it never takes the focus. */
const MODAL = new Set(["BottomSheet", "Dialog", "Menu"]);
/** Nodes whose `text` is words on screen. */
const TEXTUAL = new Set(["Text", "Button", "Option", "Tab"]);

/**
 * Opens page [name] of the package built and linked into `<workspace>/.eval` (see grade.ts), as a host would. One
 * page at a time: opening another closes the one before, and each opening loads the page and its runtime anew, as a
 * new engine does.
 */
export async function openPage(workspace: string, name: string, options: OpenOptions = {}): Promise<Page> {
    live?.close();
    const config = JSON.parse(await readFile(join(workspace, "tinyui.config.json"), "utf8")) as { defaultLocale?: string; i18n?: string };
    const strings: Record<string, Record<string, string>> = {};
    const dir = join(workspace, config.i18n ?? "i18n");
    for (const file of await readdir(dir).catch(() => [] as string[])) {
        if (file.endsWith(".json")) strings[file.slice(0, -5)] = JSON.parse(await readFile(join(dir, file), "utf8")) as Record<string, string>;
    }
    const page = new Page(options, strings, config.defaultLocale ?? "en");
    page.install();
    live = page;
    bareEngine();
    const url = `${pathToFileURL(join(workspace, ".eval", "linked", `${name}.js`)).href}?open=${++opened}`;
    const module = (await import(url)) as { default?: unknown };
    if (typeof module.default !== "function") throw new Error(`page ${name} has no default export that is a function`);
    await page.mount(module.default);
    return page;
}
