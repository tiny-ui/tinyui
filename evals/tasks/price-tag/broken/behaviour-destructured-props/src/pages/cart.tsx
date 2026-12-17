import { Button, Column, Row, signal, Text } from "tinyui-core";
import { PriceTag } from "../components/price-tag.tsx";

const UNIT_PRICE = 5;

export default function Cart() {
    const [quantity, setQuantity] = signal(1);
    return (
        <Column width="fill" padding={16} gap={12}>
            <Text text={`Quantity: ${quantity()}`} />
            <PriceTag label="Total" amount={quantity() * UNIT_PRICE} currency="USD" />
            <Row gap={8}>
                <Button text="Less" variant="outlined" enabled={quantity() > 1} onClick={() => setQuantity(quantity() - 1)} />
                <Button text="More" onClick={() => setQuantity(quantity() + 1)} />
            </Row>
        </Column>
    );
}
