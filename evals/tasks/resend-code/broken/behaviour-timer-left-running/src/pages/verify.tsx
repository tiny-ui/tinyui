import { Button, Column, signal } from "tinyui-core";
import { ui } from "tinyui-native";

export default function Verify() {
    const [left, setLeft] = signal(0);

    function send() {
        void ui.toast("Code sent");
        setLeft(30);
        setInterval(() => {
            if (left() > 0) setLeft(left() - 1);
        }, 1000);
    }

    return (
        <Column width="fill" padding={16}>
            <Button text={left() > 0 ? `Resend in ${left()}s` : "Send code"} enabled={left() === 0} onClick={send} />
        </Column>
    );
}
