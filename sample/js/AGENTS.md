<!-- BEGIN:tinyui-agent-rules -->
<!-- Kept by tinyui check and tinyui dev from tinyui-core; edits between these markers are replaced. -->

## TinyUI

The pages in this project use TinyUI. It looks like React or Solid and is neither: what you know from them is wrong here. Before writing or changing a page, read [the page guide](node_modules/tinyui-core/docs/guide.md); it matches the installed version.

- A component runs once. Read state in the JSX, `text={count()}`, never into a variable in the body. ([guide](node_modules/tinyui-core/docs/guide.md#components-run-once))
- Never destructure props or `For` rows: `props.title`, `item().title`. ([guide](node_modules/tinyui-core/docs/guide.md#props-are-live))
- Children never change: `<Show>` and `<For>` instead of `&&`, `?:` or `.map`; text goes in a prop, `<Text text="…" />`. ([guide](node_modules/tinyui-core/docs/guide.md#children-never-change))
- A page, a component and the function given to `Show` / `For` return exactly one node. ([guide](node_modules/tinyui-core/docs/guide.md#exactly-one-node))
- No `async` components and no `fetch`: load with `resource()` and `http` from `tinyui-native`. ([guide](node_modules/tinyui-core/docs/guide.md#loading-data))
- `TextField` has no `value`: hear it in `onChange`, change it with `setText` through a ref. ([guide](node_modules/tinyui-core/docs/guide.md#text-fields))
- Page names are full, `"<package>/<path>"`: `navigation.push("shop/detail", { id })`. ([guide](node_modules/tinyui-core/docs/guide.md#navigation))

After every change, run `tinyui check`; the work is done when it passes.

Components: `node_modules/tinyui-core/docs/components.md`. What the host provides (`http`, `navigation`, `i18n`, `ui`, `storage`): `node_modules/tinyui-native/dist/*.d.ts`.
<!-- END:tinyui-agent-rules -->
