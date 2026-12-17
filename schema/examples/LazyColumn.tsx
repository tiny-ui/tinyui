import { Button, Column, For, LazyColumn, ref, signal, Text, type LazyColumnCommands } from "tinyui-core";

export default function Example() {
    const [rows, setRows] = signal(Array.from({ length: 30 }, (_, i) => i + 1));
    const list = ref<LazyColumnCommands>();
    const more = () => setRows([...rows(), ...Array.from({ length: 30 }, (_, i) => rows().length + i + 1)]);
    return (
        <Column width="fill" height="fill">
            <Button text="Back to top" variant="text" onClick={() => list.cmd("scrollTo", { index: 0 })} />
            <LazyColumn ref={list} width="fill" weight={1} gap={4} onReachEnd={more}>
                <For each={rows()} key={(n) => n}>
                    {(n) => <Text text={`Row ${n()}`} width="fill" padding={16} />}
                </For>
            </LazyColumn>
        </Column>
    );
}
