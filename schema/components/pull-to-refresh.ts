import { boolean, defineComponent } from "tinyui-cli/schema";

export default defineComponent("PullToRefresh", {
    doc: "The node behind `PullToRefresh`: an M3 pull-to-refresh around scrolling content. A pull past the threshold shows the indicator and fires `onRefresh`; the indicator stays until the `finish` command. Pages use the `PullToRefresh` component of tinyui-core, which sends `finish` when what `onRefresh` returned has settled.",
    props: {
        enabled: boolean({ default: true, doc: "false ignores the pull; a refresh already running goes on" }),
    },
    events: { onRefresh: {} },
    commands: { finish: {} },
    children: true,
});
