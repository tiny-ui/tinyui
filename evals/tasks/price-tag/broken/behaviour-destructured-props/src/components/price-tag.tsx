import { Text } from "tinyui-core";

export function PriceTag({ label, amount, currency }: { label: string; amount: number; currency: string }) {
    return <Text text={`${label}: ${amount} ${currency}`} style="titleMedium" />;
}
