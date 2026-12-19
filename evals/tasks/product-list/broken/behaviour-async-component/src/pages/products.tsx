import { Column, For, Row, Text } from "tinyui-core";
import { http } from "tinyui-native";

interface Product {
    id: string;
    name: string;
    price: number;
}

export default async function Products() {
    const items = (await http.get<{ items: Product[] }>("/products")).body.items;
    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <For each={items} key={(item) => item.id}>
                {(item) => (
                    <Row width="fill" align="center" gap={8}>
                        <Text text={item().name} weight={1} />
                        <Text text={`$${item().price}`} />
                    </Row>
                )}
            </For>
        </Column>
    );
}
