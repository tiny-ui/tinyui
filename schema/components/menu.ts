import { boolean, defineComponent, field, icon, string } from "tinyui-cli/schema";

export default defineComponent("Menu", {
    doc: "M3 dropdown menu next to its parent, which is the anchor; the items are its `Option` children. Shown while `open`; a pick or a tap outside has already closed it when reported, and it stays closed until `open` goes false and true again. `onDismiss` reports both, so that is the one place to set `open` false; a pick reports `onSelect` first. With `value` it is a choice of one that shows the current pick; without, a list of actions.",
    props: {
        open: boolean({ required: true }),
        value: string({ doc: "value of the chosen Option, highlighted as M3 does; a value that no Option has highlights none (such as \"\" while nothing is chosen). Unset, the items are actions and none is ever chosen" }),
        selectedIcon: icon({ doc: "icon before the chosen Option, such as a check, on top of the highlight; the other options keep its room, so the texts line up. Only with `value`" }),
    },
    events: { onSelect: { value: field.string() }, onDismiss: {} },
    children: true,
    // floats next to the parent, not laid out in it
    layout: false,
});
