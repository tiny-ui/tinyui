# tinyui-core

[TinyUI](https://github.com/tiny-ui/tinyui) 的 JS 运行时：signal / memo / effect / resource / action / observable、`h` / `For` / `Show` / `Keyed`、内置组件及其 TSX 类型。页面里 `import { signal, Column, Text } from "tinyui-core"`，经 `tinyui-cli` 编成 QuickJS 模块字节码后由 Compose Multiplatform 侧（Maven `app.tinyui:tinyui`）渲染。

内置组件的参考随包发布：`docs/components.md`（每个组件的 prop、事件、命令与示例），同目录的 `components.json` 是它的数据形态，都与装的版本一致。运行时 API 见仓库 `docs/runtime-api.md`；三包与 Maven 库同版本号。
