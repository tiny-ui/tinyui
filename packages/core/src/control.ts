// For / Show / Keyed / AnimatedShow / BottomSheet / Dialog / PullToRefresh: docs/runtime-api.md §4; slot mechanics in node.ts.
import { disposeOwner, effect, onCleanup, signal, untrack, type Owner } from "./reactive.ts";
import { CONTROL, forward, h, ref, renderInOwner, Slot, thunk, type Children, type Node, type Props } from "./node.ts";
import type { LayoutProps, PullToRefreshCommands } from "./generated/components.ts";

/** `T` without its falsy values: what a condition holds while it is true. */
export type Truthy<T> = Exclude<T, false | null | undefined | 0 | "">;

export interface ShowProps<T> {
    when: T;
    /** Gets `when` as an accessor: it follows the value while the branch stays, and is never falsy in it. */
    children: (value: () => Truthy<T>) => Node;
    fallback?: () => Node;
}

type Control<F> = F & { [CONTROL]: true };

export const Show: Control<<T>(props: ShowProps<T>) => Node> = Object.assign(function Show<T>(props: ShowProps<T>): Node {
    const slot = new Slot();
    let current: { owner: Owner; node: number } | null = null;
    let shown: boolean | undefined;
    // the last truthy `when`: what the branch reads, so it never sees the falsy value that is about to remove it
    const [value, setValue] = signal<unknown>(undefined);
    effect(() => {
        const when = props.when;
        const truthy = !!when;
        untrack(() => {
            if (truthy) setValue(() => when);
            if (truthy === shown) return;
            shown = truthy;
            if (current) {
                disposeOwner(current.owner);
                slot.remove(current.node);
                current = null;
            }
            const render = truthy ? () => props.children(value as () => Truthy<T>) : props.fallback;
            if (render) {
                current = renderInOwner(render, truthy ? "<Show> children" : "<Show> fallback");
                slot.insert(current.node, 0);
            }
        });
    });
    onCleanup(() => { if (current) disposeOwner(current.owner); });
    return slot as unknown as Node;
}, { [CONTROL]: true as const });

export interface ForProps<T> {
    each: T[];
    key: (item: T, index: number) => string | number;
    children: (item: () => T, index: () => number) => Node;
}

interface Row<T> {
    owner: Owner;
    node: number;
    setItem: (v: T) => void;
    setIndex: (i: number) => void;
}

export const For: Control<<T>(props: ForProps<T>) => Node> = Object.assign(function For<T>(props: ForProps<T>): Node {
    const slot = new Slot();
    const rows = new Map<string | number, Row<T>>();
    let order: (string | number)[] = [];
    effect(() => {
        const list = props.each ?? [];
        const keys: (string | number)[] = [];
        const seen = new Set<string | number>();
        for (let i = 0; i < list.length; i++) {
            const k = props.key(list[i]!, i);
            if (seen.has(k)) throw new Error(`<For> duplicate key ${String(k)}`);
            seen.add(k);
            keys.push(k);
        }
        untrack(() => {
            for (const k of order) {
                if (!seen.has(k)) {
                    const row = rows.get(k)!;
                    disposeOwner(row.owner);
                    slot.remove(row.node);
                    rows.delete(k);
                }
            }
            for (let i = 0; i < keys.length; i++) {
                const k = keys[i]!, item = list[i]!;
                const row = rows.get(k);
                if (row) {
                    row.setItem(item);
                    row.setIndex(i);
                    if (slot.nodes[i] !== row.node) slot.move(row.node, i);
                } else {
                    const [getItem, setItem] = signal<T>(item);
                    const [getIndex, setIndex] = signal(i);
                    const { owner, node } = renderInOwner(() => props.children(getItem, getIndex), "<For> row");
                    rows.set(k, { owner, node, setItem, setIndex });
                    slot.insert(node, i);
                }
            }
            order = keys;
        });
    });
    onCleanup(() => { for (const row of rows.values()) disposeOwner(row.owner); });
    return slot as unknown as Node;
}, { [CONTROL]: true as const });

export interface KeyedProps<T> {
    /** Any value, falsy ones included; a different one (`!==`) rebuilds the content. */
    by: T;
    /** Builds the content with the value `by` had at that moment; it is fixed for the life of that content. */
    children: (value: T) => Node;
}

/** One node that is rebuilt from scratch whenever `by` changes: what resets the state inside it. */
export const Keyed: Control<<T>(props: KeyedProps<T>) => Node> = Object.assign(function Keyed<T>(props: KeyedProps<T>): Node {
    const slot = new Slot();
    let current: { owner: Owner; node: number } | null = null;
    let last: unknown;
    effect(() => {
        const by = props.by;
        if (current && by === last) return;
        last = by;
        untrack(() => {
            if (current) {
                disposeOwner(current.owner);
                slot.remove(current.node);
                current = null;
            }
            current = renderInOwner(() => props.children(by), "<Keyed> children");
            slot.insert(current.node, 0);
        });
    });
    onCleanup(() => { if (current) disposeOwner(current.owner); });
    return slot as unknown as Node;
}, { [CONTROL]: true as const });

export interface AnimatedShowProps<T> {
    /** Truthy fades and grows the content in, falsy the other way; what is there when the page opens does not play. */
    when: T;
    /**
     * Gets `when` as an accessor: it follows the value while that is truthy, and keeps the last such value while the
     * content goes. Read this and not `when`'s own source: the content is still there when that has become empty.
     */
    children: (value: () => Truthy<T>) => Node;
}

/**
 * `Show` with an animation both ways (docs/animation.md §6). The content outlives `when`: it is disposed when the native
 * side has hidden it. Shown again before that, it is the same content, turning back from where it is.
 */
export function AnimatedShow<T>(props: AnimatedShowProps<T>): Node {
    const render = props.children;
    if (typeof render !== "function") throw new Error("<AnimatedShow> children must be a function: {(value) => <Content />}");
    const slot = new Slot();
    let current: { owner: Owner; node: number } | null = null;
    const [value, setValue] = signal<unknown>(undefined);
    effect(() => {
        const when = props.when;
        if (!when) return;
        untrack(() => {
            setValue(() => when);
            if (current) return;
            current = renderInOwner(() => render(value as () => Truthy<T>), "<AnimatedShow> children");
            slot.insert(current.node, 0);
        });
    });
    onCleanup(() => { if (current) disposeOwner(current.owner); });
    const hidden = (): void => {
        // shown again while the event was on its way: the content stays
        if (!current || props.when) return;
        disposeOwner(current.owner);
        slot.remove(current.node);
        current = null;
    };
    return h("AnimatedShow", { visible: thunk(() => !!props.when), onHidden: hidden }, slot);
}

export interface BottomSheetProps<T = boolean> {
    /** Truthy slides the sheet in, falsy animates it out. Pass the data the sheet is about to get it as a snapshot in `children`. */
    open: T;
    /** Fires after the user swiped, tapped the scrim or pressed back; make `open` falsy in it. */
    onDismiss?: () => void;
    /**
     * Cap on the sheet's height as a share of the window's, in (0, 1]: content that fills stops there, leaving scrim
     * above. A cap, not a height. Unset, the host's cap, else none (docs/components.md §3).
     */
    maxHeightFraction?: number;
    /** Builds the content, once per opening, with the value `open` had at that moment. */
    children: (value: Truthy<T>) => Node;
}

/**
 * M3 modal bottom sheet over the page (docs/components.md §3). Its content is built anew each time it opens, so
 * what the user typed last time is gone on both sides of the bridge; nothing is built while it has never been open.
 * Closing keeps the content for the hide animation: it is disposed at the next opening or with the page.
 */
export function BottomSheet<T>(props: BottomSheetProps<T>): Node {
    const content = contentPerOpening("BottomSheet", props);
    // bound whenever the page passes it, even unset at first: a later value must still reach the node (unset again: null, the host's)
    const cap = "maxHeightFraction" in props ? { maxHeightFraction: thunk(() => props.maxHeightFraction) } : {};
    return h("BottomSheet", { open: thunk(() => !!props.open), ...cap, onDismiss: forward(props, "onDismiss") }, content);
}

export interface DialogProps<T = boolean> {
    /** Truthy shows the dialog, falsy takes it away. Pass the data the dialog is about to get it as a snapshot in `children`. */
    open: T;
    /** Fires after the user tapped the scrim or pressed back; make `open` falsy in it. */
    onDismiss?: () => void;
    /** Builds the content, once per opening, with the value `open` had at that moment. */
    children: (value: Truthy<T>) => Node;
}

/**
 * M3 dialog centred over the page, with content of the page's own (docs/components.md §3): built anew each time it
 * opens and kept while it closes, as a `BottomSheet`'s. A plain-text question is `ui.alert` / `ui.confirm`.
 */
export function Dialog<T>(props: DialogProps<T>): Node {
    const content = contentPerOpening("Dialog", props);
    return h("Dialog", { open: thunk(() => !!props.open), onDismiss: forward(props, "onDismiss") }, content);
}

/**
 * The content of a surface over the page: built when `open` becomes truthy or another truthy value, after disposing the
 * one before. Going falsy disposes nothing, so the surface has something to show while it animates out.
 */
function contentPerOpening<T>(name: string, props: { open: T; children: (value: Truthy<T>) => Node }): Slot {
    const render = props.children;
    if (typeof render !== "function") throw new Error(`<${name}> children must be a function: {() => <Content />}`);
    const slot = new Slot();
    let current: { owner: Owner; node: number } | null = null;
    let last: unknown = undefined;
    effect(() => {
        const value = props.open;
        const opened = !!value && value !== last;
        last = value;
        if (!opened) return;
        untrack(() => {
            if (current) {
                disposeOwner(current.owner);
                slot.remove(current.node);
                current = null;
            }
            current = renderInOwner(() => render(value as Truthy<T>), `<${name}> children`);
            slot.insert(current.node, 0);
        });
    });
    onCleanup(() => { if (current) disposeOwner(current.owner); });
    return slot;
}

export interface PullToRefreshProps extends LayoutProps {
    /** False ignores the pull; a refresh already running goes on. */
    enabled?: boolean;
    /**
     * Fires when a pull is let go past the threshold. The indicator stays until what this returns has settled, either
     * way; returning nothing ends it at once. A failure is the handler's to show: one it lets out is an unhandled rejection.
     */
    onRefresh?: () => Promise<unknown> | void;
    /** The scrolling content, usually one `LazyColumn`; content that cannot scroll cannot be pulled. */
    children?: Children;
}

/**
 * M3 pull-to-refresh around scrolling content (docs/pull-to-refresh.md). Whether a refresh is running is the native
 * side's: the pull starts it there, and this ends it when the page's `onRefresh` has settled. There is no `refreshing`
 * for the page to keep in step.
 */
export function PullToRefresh(props: PullToRefreshProps): Node {
    const node = ref<PullToRefreshCommands>();
    let disposed = false;
    onCleanup(() => { disposed = true; });
    // a refresh that outlives the node (the page left, a Show took it away) has nothing to end
    const finish = (): void => { if (!disposed) node.cmd("finish"); };
    const forwarded: Props = {};
    for (const key of Object.keys(props)) {
        if (key === "children" || key === "onRefresh" || key === "ref") continue;
        forwarded[key] = forward(props, key);
    }
    const refresh = (): void => {
        let result: Promise<unknown> | void;
        try {
            result = props.onRefresh?.();
        } catch (e) {
            finish();
            throw e;
        }
        if (result instanceof Promise) void result.then(finish, (e: unknown) => { finish(); throw e; });
        else finish();
    };
    // while the page gives no handler the node has no `onRefresh`, and does not answer the pull at all
    return h("PullToRefresh", { ...forwarded, ref: node, onRefresh: thunk(() => props.onRefresh && refresh) }, props.children);
}
