import { Button, Column, For, LazyColumn, Loading, resource, Row, Show, Text } from "tinyui-core";
import { http } from "tinyui-native";

interface Product {
    id: string;
    name: string;
    price: number;
}

export default function Products() {
    const [products, { loading, error, refetch }] = resource(async () => (await http.get<{ items: Product[] }>("/products")).body.items);
    // the failure stays in error(); the rejection of this call has nobody else to go to
    const retry = () => void refetch().catch(() => {});

    return (
        <Column width="fill" height="fill" padding={16} gap={12}>
            <Show when={loading()}>{() => <Loading />}</Show>
            <Show when={!loading() && error() !== undefined}>
                {() => (
                    <Column width="fill" gap={8}>
                        <Text text="Could not load products" />
                        <Button text="Retry" onClick={retry} />
                    </Column>
                )}
            </Show>
            <Show when={!loading() && error() === undefined ? products() : undefined}>
                {(items) => (
                    <Show when={items().length > 0} fallback={() => <Text text="No products" color="onSurfaceVariant" />}>
                        {() => (
                            <LazyColumn width="fill" weight={1} gap={8}>
                                <For each={items()} key={(item) => item.id}>
                                    {(item) => (
                                        <Row width="fill" align="center" gap={8}>
                                            <Text text={item().name} weight={1} />
                                            <Text text={`$${item().price}`} />
                                        </Row>
                                    )}
                                </For>
                            </LazyColumn>
                        )}
                    </Show>
                )}
            </Show>
        </Column>
    );
}
