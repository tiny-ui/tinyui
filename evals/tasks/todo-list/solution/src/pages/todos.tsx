import { Button, Column, For, ref, Row, Show, signal, Text, TextField, type TextFieldCommands } from "tinyui-core";

interface Task {
    id: number;
    text: string;
}

export default function Todos() {
    const [tasks, setTasks] = signal<Task[]>([]);
    const field = ref<TextFieldCommands>();
    let nextId = 1;

    function add(text: string) {
        const trimmed = text.trim();
        if (trimmed === "") return;
        setTasks([...tasks(), { id: nextId++, text: trimmed }]);
        field.cmd("setText", { text: "" });
    }

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <TextField ref={field} width="fill" placeholder="New task" onCommit={(e) => add(e.text)} />
            <Show when={tasks().length > 0} fallback={() => <Text text="Nothing to do" color="onSurfaceVariant" />}>
                {() => (
                    <Column width="fill" gap={8}>
                        <For each={tasks()} key={(task) => task.id}>
                            {(task) => (
                                <Row width="fill" align="center" gap={8}>
                                    <Text text={task().text} weight={1} />
                                    <Button text="Delete" variant="text" onClick={() => setTasks(tasks().filter((t) => t.id !== task().id))} />
                                </Row>
                            )}
                        </For>
                    </Column>
                )}
            </Show>
        </Column>
    );
}
