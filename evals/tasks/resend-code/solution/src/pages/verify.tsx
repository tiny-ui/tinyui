import { Button, Column, onCleanup, signal } from "tinyui-core";
import { ui } from "tinyui-native";

const WAIT_SECONDS = 30;

export default function Verify() {
    const [left, setLeft] = signal(0);
    let timer: ReturnType<typeof setInterval> | undefined;

    function stop() {
        if (timer !== undefined) clearInterval(timer);
        timer = undefined;
    }
    onCleanup(stop);

    function send() {
        void ui.toast("Code sent");
        setLeft(WAIT_SECONDS);
        timer = setInterval(() => {
            setLeft(left() - 1);
            if (left() === 0) stop();
        }, 1000);
    }

    return (
        <Column width="fill" padding={16}>
            <Button text={left() > 0 ? `Resend in ${left()}s` : "Send code"} enabled={left() === 0} onClick={send} />
        </Column>
    );
}
