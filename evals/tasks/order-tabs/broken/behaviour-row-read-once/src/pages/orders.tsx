import { Button, Column, For, memo, Option, Row, Show, signal, Tabs, Text } from "tinyui-core";

type Status = "open" | "done";
type Filter = "all" | Status;

interface Order {
    id: number;
    title: string;
    status: Status;
}

const ORDERS: Order[] = [
    { id: 1, title: "Desk lamp", status: "open" },
    { id: 2, title: "Notebook", status: "done" },
    { id: 3, title: "Coffee beans", status: "open" },
    { id: 4, title: "Phone case", status: "open" },
];

export default function Orders() {
    const [orders, setOrders] = signal(ORDERS);
    const [filter, setFilter] = signal<Filter>("all");
    const shown = memo(() => orders().filter((order) => filter() === "all" || order.status === filter()));
    const finish = (id: number) => setOrders(orders().map((order) => (order.id === id ? { ...order, status: "done" as const } : order)));

    return (
        <Column width="fill" height="fill">
            <Tabs width="fill" value={filter()} onSelect={(e) => setFilter(e.value as Filter)}>
                <Option value="all" text="All" />
                <Option value="open" text="Open" />
                <Option value="done" text="Done" />
            </Tabs>
            <Column width="fill" padding={16} gap={12}>
                <Text text={shown().length === 1 ? "1 order" : `${shown().length} orders`} color="onSurfaceVariant" />
                <For each={shown()} key={(order) => order.id}>
                    {(order) => {
                        const { id, title, status } = order();
                        const open = status === "open";
                        return (
                            <Row width="fill" align="center" gap={8}>
                                <Text text={title} weight={1} />
                                <Show when={open}>
                                    {() => <Button text="Mark done" variant="text" onClick={() => finish(id)} />}
                                </Show>
                            </Row>
                        );
                    }}
                </For>
            </Column>
        </Column>
    );
}
