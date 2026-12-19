import { Column, For, RadioButton, Row, signal, Text } from "tinyui-core";

const PLANS = [
    { id: "monthly", label: "Monthly" },
    { id: "yearly", label: "Yearly" },
];

export default function Example() {
    const [plan, setPlan] = signal("monthly");
    return (
        <Column width="fill" padding={16} gap={8}>
            <For each={PLANS} key={(p) => p.id}>
                {(p) => (
                    // the row is the control: it takes the tap and tells a screen reader what it is
                    <Row width="fill" align="center" gap={8} role="radio" selected={plan() === p().id} onClick={() => setPlan(p().id)}>
                        <RadioButton selected={plan() === p().id} />
                        <Text text={p().label} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
