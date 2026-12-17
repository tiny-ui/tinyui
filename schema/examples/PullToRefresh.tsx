import { For, LazyColumn, PullToRefresh, signal, Text } from "tinyui-core";
import { ui } from "tinyui-native";

export default function Example(props: { load: () => Promise<string[]> }) {
    const [rows, setRows] = signal<string[]>([]);
    // the indicator stays until this settles; the rows on screen stay until the new ones are here
    async function refresh() {
        try {
            setRows(await props.load());
        } catch {
            // a failure is this handler's to show
            void ui.toast("Could not refresh");
        }
    }
    return (
        <PullToRefresh width="fill" height="fill" onRefresh={refresh}>
            <LazyColumn width="fill" height="fill">
                <For each={rows()} key={(row) => row}>
                    {(row) => <Text text={row()} width="fill" padding={16} />}
                </For>
            </LazyColumn>
        </PullToRefresh>
    );
}
