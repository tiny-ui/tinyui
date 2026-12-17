import { Button, Column, Text } from "tinyui-core";
import { navigation } from "tinyui-native";

export type Result = { added: string };

export default function Detail(props: { id: string; name: string }) {
    const add = () => navigation.pop({ added: props.id } satisfies Result);
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={props.name} style="headlineSmall" />
            <Text text={`Product ${props.id}`} color="onSurfaceVariant" />
            <Button text="Add to cart" width="fill" onClick={add} />
            <Button text="Back" width="fill" variant="text" onClick={() => navigation.pop()} />
        </Column>
    );
}
