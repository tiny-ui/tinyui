import { boolean, defineComponent, enumOf, field, icon, string } from "tinyui-cli/schema";

export default defineComponent("Select", {
    doc: "M3 exposed dropdown; the choices are its `Option` children. The selection is the page's: `onSelect` reports the pick, `value` shows it. With `onClick` a tap is the page's too: the menu does not open, the page shows the choices its own way (a sheet) and sets `value`.",
    props: {
        value: string({ doc: "value of the chosen Option; unset or unmatched shows the placeholder (not `selected`, the common selectable-container prop)" }),
        selectedIcon: icon({ doc: "icon before the chosen Option in the open menu, such as a check, on top of M3's highlight; the other options keep its room, so the texts line up" }),
        placeholder: string({ default: "" }),
        label: string(),
        enabled: boolean({ default: true }),
        size: enumOf(["small"], { doc: "the host's smaller field (TinyUIDefaults.smallTextField: a search field shorter than the form fields); unset, the host's field (TinyUIDefaults.textField). Height and padding go together, the page writes no number" }),
    },
    events: { onSelect: { value: field.string() }, onClick: {} },
    children: true,
});
