import { Button, Column, signal, Text } from "tinyui-core";

export default function Example() {
    const [count, setCount] = signal(0);
    return (
        <Column padding={16} gap={12}>
            <Text text={`Count: ${count()}`} />
            <Button text="Add one" onClick={() => setCount(count() + 1)} />
            <Button text="Reset" variant="text" enabled={count() > 0} onClick={() => setCount(0)} />
        </Column>
    );
}
