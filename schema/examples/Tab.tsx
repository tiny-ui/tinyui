import { For, LazyColumn, Tab, TabPager, Text } from "tinyui-core";

const STATUSES = [
    { value: "all", text: "All" },
    { value: "unpaid", text: "Unpaid" },
    { value: "done", text: "Done" },
];

export default function Example() {
    return (
        <TabPager width="fill" height="fill">
            <For each={STATUSES} key={(s) => s.value}>
                {(s) => (
                    // one tab and the content under it; each keeps its own scroll position
                    <Tab value={s().value} text={s().text}>
                        <Orders status={s().value} />
                    </Tab>
                )}
            </For>
        </TabPager>
    );
}

function Orders(props: { status: string }) {
    const rows = Array.from({ length: 40 }, (_, i) => i + 1);
    return (
        <LazyColumn width="fill" height="fill">
            <For each={rows} key={(n) => n}>
                {(n) => <Text text={`${props.status} order ${n()}`} width="fill" padding={16} />}
            </For>
        </LazyColumn>
    );
}
