import { Button, Column, Text } from "tinyui-core";
import { i18n, navigation } from "tinyui-native";

export default function Welcome(props: { name: string; unread: number }) {
    const spanish = () => i18n.locale() === "es";
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={spanish() ? `¡Hola, ${props.name}!` : `Welcome, ${props.name}!`} style="headlineSmall" />
            <Text text={spanish() ? `Tienes ${props.unread} mensajes nuevos` : `You have ${props.unread} new messages`} />
            <Button text={spanish() ? "Continuar" : "Continue"} onClick={() => navigation.pop()} />
        </Column>
    );
}
