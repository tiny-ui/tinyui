import { Button, Column, For, LazyColumn, ref, Row, signal, Tab, TabPager, Text, type TabPagerCommands } from "tinyui-core";

const statuses = [
    { value: "all", text: "All" },
    { value: "unpaid", text: "Unpaid" },
    { value: "done", text: "Done" },
];
// more than fit side by side: with `scrollable` the tabs keep their width and the row scrolls
const more = [
    { value: "shipped", text: "Shipped" },
    { value: "refunded", text: "Refunded" },
    { value: "cancelled", text: "Cancelled" },
    { value: "archived", text: "Archived" },
];

/** Tabs over content that swipes: each tab keeps its own scroll position, and the page only hears which one is showing (docs/tab-pager.md). */
export default function Tabs() {
    // where the pager is, as the page last heard it; the pager itself owns it
    const [tab, setTab] = signal("all");
    const pager = ref<TabPagerCommands>();
    const [many, setMany] = signal(false);

    return (
        <Column width="fill" height="fill">
            <Row width="fill" padding={16} gap={12} align="center">
                <Text text={`showing: ${tab()}`} weight={1} />
                <Button text={many() ? "3 tabs" : "7 tabs"} variant="text" onClick={() => setMany(!many())} />
                <Button text="Go to Done" variant="outlined" onClick={() => pager.cmd("select", { value: "done" })} />
            </Row>
            <TabPager ref={pager} width="fill" weight={1} scrollable={many()} onChange={(e) => setTab(e.value)}>
                <For each={many() ? [...statuses, ...more] : statuses} key={(s) => s.value}>
                    {(s) => (
                        <Tab value={s().value} text={s().text}>
                            <Orders status={s().value} />
                        </Tab>
                    )}
                </For>
            </TabPager>
        </Column>
    );
}

function Orders(props: { status: string }) {
    const rows = Array.from({ length: 40 }, (_, i) => i + 1);
    return (
        <LazyColumn width="fill" height="fill">
            <For each={rows} key={(n) => n}>
                {(n) => <Text text={`${props.status} order #${n()}`} width="fill" padding={16} />}
            </For>
        </LazyColumn>
    );
}
