import { Column, For, Row, signal, Text } from "tinyui-core";
import { navigation } from "tinyui-native";

const PRODUCTS = [
    { id: "p1", name: "Green tea" },
    { id: "p2", name: "Oat biscuits" },
    { id: "p3", name: "Honey" },
];

export default function Catalog() {
    const [inCart, setInCart] = signal(0);
    // every close of the product page arrives here; only one that added something counts
    navigation.onResult("shop/detail", (result) => {
        if (result !== null) setInCart(inCart() + 1);
    });

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <Text text={`Cart: ${inCart()}`} style="titleMedium" />
            <For each={PRODUCTS} key={(product) => product.id}>
                {(product) => (
                    <Row width="fill" paddingVertical={12} onClick={() => navigation.push("shop/detail", { id: product().id, name: product().name })}>
                        <Text text={product().name} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
