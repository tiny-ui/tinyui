import { Button, Column, Text } from "tinyui-core";
import { i18n, navigation } from "tinyui-native";

export default function Welcome(props: { name: string; unread: number }) {
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={i18n.t("welcome.greeting", { name: props.name })} style="headlineSmall" />
            <Text text={i18n.t("welcome.unread", { count: props.unread })} />
            <Button text={i18n.t("welcome.continue")} onClick={() => navigation.pop()} />
        </Column>
    );
}
