import { Column, Row, Text } from "tinyui-core";
import { linking } from "tinyui-native";

const LINKS: Record<string, string> = { terms: "https://example.com/terms", privacy: "https://example.com/privacy" };

export default function Example(props: { total: string; balance: string }) {
    return (
        <Column width="fill" padding={16} gap={8}>
            <Text text="Order placed" style="titleMedium" />
            <Text text={`Total ${props.total}`} style="bodyMedium" color="onSurfaceVariant" maxLines={1} />
            {/* an amount is never to be cut: it shrinks, and weightFill={false} keeps the currency right after a short one and in view after a long one */}
            <Row width="fill" gap={4} align="end">
                <Text text={props.balance} style="headlineMedium" minFontSize={14} weight={1} weightFill={false} />
                <Text text="CNY" />
            </Row>
            <Text
                markup style="bodySmall"
                text="By paying you accept the [Terms](terms) and the [Privacy Policy](privacy). **No refunds.**"
                onLinkClick={(e) => void linking.openUrl(LINKS[e.id] ?? "https://example.com")}
            />
        </Column>
    );
}
