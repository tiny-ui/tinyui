import { Button, Column, signal, Text } from "tinyui-core";

export default function Counter() {
    const [count, setCount] = signal(0);
    const value = count();
    const label = `Count: ${value}`;
    const canReset = value > 0;
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={label} style="titleLarge" />
            <Button text="Add" onClick={() => setCount(count() + 1)} />
            <Button text="Reset" variant="outlined" enabled={canReset} onClick={() => setCount(0)} />
        </Column>
    );
}
