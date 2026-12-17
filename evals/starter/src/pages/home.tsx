import { Column, Text } from "tinyui-core";

export default function Home() {
    return (
        <Column width="fill" height="fill" padding={16} gap={8}>
            <Text text="Shop" style="headlineSmall" />
            <Text text="Pages of the shop go in this directory, one file each." style="bodyMedium" color="onSurfaceVariant" />
        </Column>
    );
}
