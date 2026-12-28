import { boolean, defineComponent } from "tinyui-cli/schema";

export default defineComponent("AnimatedShow", {
    doc: "The node behind `AnimatedShow`: fades its one child in and out and grows and shrinks it, along the axis of the `Row` or `Column` it is in. Pages use the `AnimatedShow` component of tinyui-core, which builds the child and takes it away once it is hidden.",
    props: {
        visible: boolean({ required: true, doc: "true shows the child, false hides it; not animated when the node first appears" }),
    },
    events: { onHidden: {} },
    children: true,
    // no layout props: its child's count, as if the child stood here itself
    layout: false,
});
