import { Button, Column, For, Loading, resource, Row, Show, Text } from "tinyui-core";

interface Product {
    id: string;
    name: string;
    price: number;
}

export default function Products() {
    const [products, { loading, error, refetch }] = resource(async () => {
        const response = await fetch("/products");
        return ((await response.json()) as { items: Product[] }).items;
    });
    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <Show when={loading()}>{() => <Loading />}</Show>
            <Show when={!loading() && error() !== undefined}>
                {() => (
                    <Column width="fill" gap={8}>
                        <Text text="Could not load products" />
                        <Button text="Retry" onClick={() => void refetch().catch(() => {})} />
                    </Column>
                )}
            </Show>
            <Show when={!loading() && error() === undefined ? products() : undefined}>
                {(items) => (
                    <Column width="fill" gap={8}>
                        <For each={items()} key={(item) => item.id}>
                            {(item) => (
                                <Row width="fill" align="center" gap={8}>
                                    <Text text={item().name} weight={1} />
                                    <Text text={`$${item().price}`} />
                                </Row>
                            )}
                        </For>
                    </Column>
                )}
            </Show>
        </Column>
    );
}
