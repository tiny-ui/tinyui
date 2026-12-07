import { Column, For, LazyColumn, PullToRefresh, signal, Text } from "tinyui-core";

const wait = (ms: number) => new Promise<void>((resolve) => setTimeout(resolve, ms));

/** Pull the list down to refresh it: the indicator stays for as long as `onRefresh` takes (docs/pull-to-refresh.md). */
export default function Refresh() {
    const [rows, setRows] = signal(Array.from({ length: 30 }, (_, i) => i + 1));
    const [times, setTimes] = signal(0);

    async function refresh() {
        // stands in for a request; the rows on screen stay until the new ones are here
        await wait(1500);
        setTimes(times() + 1);
        setRows([rows()[0]! - 1, ...rows()]);
    }

    return (
        <Column width="fill" height="fill">
            <Text text={`refreshed ${times()} times`} padding={16} />
            <PullToRefresh width="fill" weight={1} onRefresh={refresh}>
                <LazyColumn width="fill" height="fill">
                    <For each={rows()} key={(n) => n}>
                        {(n) => <Text text={`row #${n()}`} width="fill" padding={16} />}
                    </For>
                </LazyColumn>
            </PullToRefresh>
        </Column>
    );
}
