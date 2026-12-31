import { boolean, color, defineComponent, enumOf, field, number, sp, string, TEXT_STYLES } from "tinyui-cli/schema";

export default defineComponent("Text", {
    props: {
        text: string({ required: true, doc: "shown exactly as given unless `markup` is set" }),
        markup: boolean({ default: false, doc: "true reads the inline marks in `text`: `**bold**` spans render bold, `[label](id)` spans render as links that report onLinkClick. Flat, no nesting; stray marks stay literal. Leave it off for text that is data (a name, a masked address), where `**` is content" }),
        style: enumOf(TEXT_STYLES, { doc: "Material 3 text style; fontSize / fontWeight override its fields" }),
        color: color(),
        fontSize: sp(),
        minFontSize: sp({ doc: "a text too long for its line shrinks to fit, down to this size; unset, it never shrinks. `fontSize` (or the size of `style`) is the largest it gets, so for text as big as it can be, write a big one. `maxLines` is 1 unless set. What is still too long at this size ends in an ellipsis. In a Row, add `weight={1} weightFill={false}`, or a long text leaves no room for what follows it" }),
        fontWeight: enumOf(["normal", "medium", "semibold", "bold"], { doc: "400 / 500 / 600 / 700" }),
        tabularNums: boolean({ default: false, doc: "digits of equal width (CSS font-variant-numeric: tabular-nums), so a number does not shift as it changes and columns line up. No effect with a font that lacks the feature" }),
        maxLines: number({ doc: "0 = unlimited; 1 when `minFontSize` is set and this is not", default: 0 }),
        align: enumOf(["start", "center", "end"], { default: "start" }),
        contentTransition: enumOf(["rollUp", "rollDown"], { doc: "how the whole text changes when `text` does: the new one slides in from below (rollUp) or above (rollDown) while the old one slides out; unset, it is replaced at once. Keep it set: a text that changes together with it being set is replaced at once too. The speed is the host theme's" }),
    },
    events: {
        onClick: {},
        onLongPress: {},
        onLinkClick: { id: field.string("the `(id)` of the tapped link; links exist only with `markup` set") },
    },
});
