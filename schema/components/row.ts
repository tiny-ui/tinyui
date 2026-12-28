import { boolean, defineComponent, dp, enumOf, string } from "tinyui-cli/schema";

export default defineComponent("Row", {
    doc: "Horizontal stack.",
    props: {
        gap: dp({ default: 0, doc: "space between children" }),
        align: enumOf(["start", "center", "end", "stretch"], { default: "start", doc: "cross axis; stretch gives every child without its own height the height of the tallest one" }),
        justify: enumOf(["start", "center", "end", "spaceBetween"], { default: "start", doc: "main axis" }),
        scroll: boolean({ default: false, doc: "scrolls along the main axis; padding stays outside the scrolling content" }),
        label: string({ doc: "what a screen reader says for the whole row, instead of its content: for a text put together from pieces. The content is out of its reach then, so put no button in such a row" }),
    },
    events: { onClick: {}, onLongPress: {} },
    children: true,
});
