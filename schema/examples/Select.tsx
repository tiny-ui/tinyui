import { Option, Select, signal } from "tinyui-core";

export default function Example() {
    const [language, setLanguage] = signal("");
    return (
        <Select width="fill" label="Language" placeholder="Choose" value={language()} onSelect={(e) => setLanguage(e.value)}>
            <Option value="en" text="English" />
            <Option value="zh" text="中文" />
        </Select>
    );
}
