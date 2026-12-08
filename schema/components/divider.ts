import { color, defineComponent, dp } from "tinyui-cli/schema";

export default defineComponent("Divider", {
    doc: "M3 horizontal divider: a full-width line. Inset it with paddingHorizontal.",
    props: {
        thickness: dp({ default: 1 }),
        color: color({ default: "outlineVariant" }),
        dash: dp({ default: 0, doc: "length of each dash; 0 draws M3's solid line" }),
        dashGap: dp({ default: 0, doc: "space between dashes; 0 is as long as `dash`. Only read when `dash` is set" }),
    },
});
