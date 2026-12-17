import { Button, Column, signal, Text } from "tinyui-core";

export default function Counter() {
    const [count, setCount] = signal(0);
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text>Count: {count()}</Text>
            <Button onClick={() => setCount(count() + 1)}>Add</Button>
            <Button enabled={count() > 0} onClick={() => setCount(0)}>Reset</Button>
        </Column>
    );
}
