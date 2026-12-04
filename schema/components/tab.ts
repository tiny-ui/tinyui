import { defineComponent, string } from "tinyui-cli/schema";

export default defineComponent("Tab", {
    doc: "One tab of its parent TabPager: `text` on the tab row, the children as what shows under it. Renders nothing anywhere else.",
    props: {
        value: string({ required: true, doc: "names this tab in `initialValue`, `onChange` and `select`; unique within its TabPager" }),
        text: string({ required: true }),
    },
    children: true,
    // laid out by its TabPager, in the room under the tab row
    layout: false,
});
