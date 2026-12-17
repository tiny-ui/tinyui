import { Button, Column, ref, Row, signal, Text, TextField, type TextFieldCommands } from "tinyui-core";

export default function Todos() {
    const [tasks, setTasks] = signal<string[]>([]);
    const field = ref<TextFieldCommands>();

    function add(text: string) {
        if (text.trim() === "") return;
        setTasks([...tasks(), text.trim()]);
        field.cmd("setText", { text: "" });
    }

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <TextField ref={field} width="fill" placeholder="New task" onCommit={(e) => add(e.text)} />
            {tasks().length === 0 ? <Text text="Nothing to do" /> : (
                <Column width="fill" gap={8}>
                    {tasks().map((task) => (
                        <Row width="fill" align="center" gap={8}>
                            <Text text={task} weight={1} />
                            <Button text="Delete" variant="text" onClick={() => setTasks(tasks().filter((t) => t !== task))} />
                        </Row>
                    ))}
                </Column>
            )}
        </Column>
    );
}
