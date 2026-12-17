import { Button, ref, Row, signal, TextField, type TextFieldCommands } from "tinyui-core";

export default function Example(props: { onSearch: (query: string) => void }) {
    // the field keeps its own text: the page hears about it in onChange and changes it with a command
    const [query, setQuery] = signal("");
    const field = ref<TextFieldCommands>();
    function clear() {
        field.cmd("setText", { text: "" });
        setQuery("");
    }
    return (
        <Row width="fill" padding={16} gap={8} align="center">
            <TextField
                ref={field} weight={1} placeholder="Search" size="small"
                onChange={(e) => setQuery(e.text)} onCommit={(e) => props.onSearch(e.text)}
            />
            <Button text="Clear" variant="text" enabled={query() !== ""} onClick={clear} />
        </Row>
    );
}
