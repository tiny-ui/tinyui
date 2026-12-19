import { Column, Text } from "tinyui-core";
import { linking } from "tinyui-native";

const LINKS: Record<string, string> = { terms: "https://example.com/terms", privacy: "https://example.com/privacy" };

export default function Example(props: { total: string }) {
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text="Order placed" style="titleMedium" />
            <Text text={`Total ${props.total}`} style="bodyMedium" color="onSurfaceVariant" maxLines={1} />
            <Text
                markup style="bodySmall"
                text="By paying you accept the [Terms](terms) and the [Privacy Policy](privacy). **No refunds.**"
                onLinkClick={(e) => void linking.openUrl(LINKS[e.id] ?? "https://example.com")}
            />
        </Column>
    );
}
