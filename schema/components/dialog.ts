import { boolean, defineComponent } from "tinyui-cli/schema";

export default defineComponent("Dialog", {
    doc: "The node behind `Dialog`: an M3 dialog centred over the page, with content of the page's own, shown while `open`. Pages use the `Dialog` component of tinyui-core, which builds the content anew at every opening. For a plain-text question, `ui.alert` / `ui.confirm` of tinyui-native.",
    props: {
        open: boolean({ required: true, doc: "true shows it, false takes it away" }),
    },
    events: { onDismiss: {} },
    children: true,
    // floats over the page, not laid out in its parent
    layout: false,
});
