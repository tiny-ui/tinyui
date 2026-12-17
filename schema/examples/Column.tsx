import { Column, Text } from "tinyui-core";

export default function Example() {
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text="Delivery" style="titleMedium" />
            <Text text="Arrives in two to three days" style="bodyMedium" color="onSurfaceVariant" />
        </Column>
    );
}
