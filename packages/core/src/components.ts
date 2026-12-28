// Built-in component names and prop types come from schema/ (docs/components.md).
export * from "./generated/components.ts";
// The schema's `BottomSheet` is the node; pages get the component that builds its content per opening.
// So is `PullToRefresh`: the component ends the refresh when the page's handler has settled.
// And `AnimatedShow`: the component keeps the content until the node has hidden it.
export { AnimatedShow, BottomSheet, PullToRefresh } from "./control.ts";
export type { AnimatedShowProps, BottomSheetProps, PullToRefreshProps } from "./control.ts";

export interface ClickPayload {}
