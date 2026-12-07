// Built-in component names and prop types come from schema/ (docs/components.md).
export * from "./generated/components.ts";
// The schema's `BottomSheet` is the node; pages get the component that builds its content per opening.
// So is `PullToRefresh`: the component ends the refresh when the page's handler has settled.
export { BottomSheet, PullToRefresh } from "./control.ts";
export type { BottomSheetProps, PullToRefreshProps } from "./control.ts";

export interface ClickPayload {}
