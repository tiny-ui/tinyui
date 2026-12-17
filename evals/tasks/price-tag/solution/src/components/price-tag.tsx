import { Text } from "tinyui-core";

export function PriceTag(props: { label: string; amount: number; currency: string }) {
    return <Text text={`${props.label}: ${props.amount} ${props.currency}`} style="titleMedium" />;
}
