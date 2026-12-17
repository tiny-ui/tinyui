import { Checkbox, Row, signal, Text } from "tinyui-core";

export default function Example() {
    const [agreed, setAgreed] = signal(false);
    return (
        // the row is the control: it takes the tap and tells a screen reader what it is
        <Row align="center" gap={4} role="checkbox" selected={agreed()} onClick={() => setAgreed(!agreed())}>
            <Checkbox checked={agreed()} />
            <Text text="Remember this device" />
        </Row>
    );
}
