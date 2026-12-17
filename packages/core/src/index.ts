export { VERSION } from "./version.ts";
export { pageVisible, manifest } from "./page.ts";
export type { HostManifest } from "./page.ts";
export { signal, memo, effect, onCleanup, untrack } from "./reactive.ts";
export { observable, unwrap } from "./observable.ts";
export { h, Fragment, thunk, ref } from "./node.ts";
export type { Node, Children, Ref, Component } from "./node.ts";
export { For, Keyed, Show } from "./control.ts";
export type { ForProps, KeyedProps, ShowProps, Truthy } from "./control.ts";
export { resource } from "./resource.ts";
export type { ResourceActions, ResourceOptions } from "./resource.ts";
export { action, actionLock } from "./action.ts";
export type { ActionLock, ActionOptions } from "./action.ts";
export { HostError } from "./host.ts";
export type { HostErrorDetails } from "./host.ts";
export * as internal from "./internal.ts";
export * from "./components.ts";

// Globals the engine provides to page code; there is no DOM lib to declare them (docs/adr-005-engine.md).
declare global {
    interface ImportMeta {
        /** `tinyui:<module name>`, e.g. `tinyui:sample/home`. */
        readonly url: string;
    }
    /** Runs [fn] once after [ms], in a transaction of its own; gone with the page (docs/runtime-api.md §7). */
    function setTimeout(fn: () => void, ms?: number): number;
    function clearTimeout(id: number | undefined): void;
    /** Runs [fn] every [ms], each run in a transaction of its own, until cleared or the page is gone (docs/runtime-api.md §7). */
    function setInterval(fn: () => void, ms?: number): number;
    function clearInterval(id: number | undefined): void;
}
