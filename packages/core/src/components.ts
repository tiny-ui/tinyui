// Built-in component names and prop types come from schema/ (docs/components.md).
export * from "./generated/components.ts";
// The schema's `BottomSheet` and `Dialog` are the nodes; pages get the components that build their content per opening.
// So is `PullToRefresh`: the component ends the refresh when the page's handler has settled.
// And `AnimatedShow`: the component keeps the content until the node has hidden it.
export { AnimatedShow, BottomSheet, Dialog, PullToRefresh } from "./control.ts";
export type { AnimatedShowProps, BottomSheetProps, DialogProps, PullToRefreshProps } from "./control.ts";

export interface ClickPayload {}
