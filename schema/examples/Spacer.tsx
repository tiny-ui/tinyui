import { Column, Row, Spacer, Text } from "tinyui-core";

export default function Example() {
    return (
        <Column width="fill" padding={16}>
            <Row width="fill">
                <Text text="Subtotal" />
                {/* takes what is left, pushing the amount to the end */}
                <Spacer weight={1} />
                <Text text="42.00" />
            </Row>
            <Spacer height={24} />
            <Text text="Prices include tax" style="bodySmall" color="onSurfaceVariant" />
        </Column>
    );
}
