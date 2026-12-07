import { boolean, defineComponent, field, string } from "tinyui-cli/schema";

export default defineComponent("TabPager", {
    doc: "A row of tabs over the content they switch between, which also follows a sideways swipe (docs/tab-pager.md). Each `Tab` child is one tab and its content. Which tab is showing lives on the Kotlin side: the page names where to start, hears `onChange` and sends `select`.",
    props: {
        initialValue: string({ initial: true, doc: "value of the Tab to start at; unset or unmatched starts at the first" }),
        scrollable: boolean({ default: false, doc: "tabs as wide as their labels in a row that scrolls, for more tabs than fit side by side; off, they share the width equally" }),
        swipe: boolean({ default: true, doc: "off for content with a sideways gesture of its own: the tabs and `select` still switch" }),
    },
    events: { onChange: { value: field.string("of the Tab now showing; once it has come to rest, not while it slides") } },
    commands: { select: { value: field.string() } },
    children: true,
    // a pager is a lazy layout, which cannot answer intrinsic measurements
    intrinsics: false,
});
