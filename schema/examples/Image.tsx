import { Image } from "tinyui-core";

export default function Example(props: { url: string }) {
    // an https URL here; a picture of the package is `import cover from "./cover.png"` and `src={cover}`
    return <Image src={props.url} width="fill" height={180} contentScale="crop" cornerRadius={12} label="Cover photo" />;
}
