import { Button, Column, signal, Text } from "tinyui-core";

export default function Counter() {
    const [count, setCount] = signal(0);
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={`Count: ${count()}`} style="titleLarge" />
            <Button text="Add" onClick={() => setCount(count() + 1)} />
            <Button text="Reset" variant="outlined" enabled={count() > 0} onClick={() => setCount(0)} />
        </Column>
    );
}
