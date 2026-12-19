import { Button, Column, For, Row, Show, signal, Text, TextField } from "tinyui-core";

export default function Todos() {
    const [tasks, setTasks] = signal<string[]>([]);
    const [draft, setDraft] = signal("");

    function add() {
        if (draft().trim() === "") return;
        setTasks([...tasks(), draft().trim()]);
        setDraft("");
    }

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <TextField width="fill" placeholder="New task" initialText={draft()} onChange={(e) => setDraft(e.text)} onCommit={() => add()} />
            <Show when={tasks().length > 0} fallback={() => <Text text="Nothing to do" />}>
                {() => (
                    <Column width="fill" gap={8}>
                        <For each={tasks()} key={(task) => task}>
                            {(task) => (
                                <Row width="fill" align="center" gap={8}>
                                    <Text text={task()} weight={1} />
                                    <Button text="Delete" variant="text" onClick={() => setTasks(tasks().filter((t) => t !== task()))} />
                                </Row>
                            )}
                        </For>
                    </Column>
                )}
            </Show>
        </Column>
    );
}
