import { Column, Option, Show, signal, Tabs, Text } from "tinyui-core";

export default function Example() {
    const [method, setMethod] = signal("email");
    return (
        <Column width="fill" gap={16}>
            {/* the row only reports the tap; what shows under it is the page's choice */}
            <Tabs width="fill" value={method()} onSelect={(e) => setMethod(e.value)}>
                <Option value="email" text="Email" />
                <Option value="phone" text="Phone" />
            </Tabs>
            <Show when={method() === "email"} fallback={() => <Text text="Sign in with your phone number" padding={16} />}>
                {() => <Text text="Sign in with your email address" padding={16} />}
            </Show>
        </Column>
    );
}
