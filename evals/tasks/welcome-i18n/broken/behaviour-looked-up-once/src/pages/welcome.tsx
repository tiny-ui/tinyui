import { Button, Column, Text } from "tinyui-core";
import { i18n, navigation } from "tinyui-native";

export default function Welcome(props: { name: string; unread: number }) {
    const greeting = i18n.t("welcome.greeting", { name: props.name });
    const unread = i18n.t("welcome.unread", { count: props.unread });
    const next = i18n.t("welcome.continue");
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={greeting} style="headlineSmall" />
            <Text text={unread} />
            <Button text={next} onClick={() => navigation.pop()} />
        </Column>
    );
}
