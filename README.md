# TinyUI

JS 写声明式组件、Compose Multiplatform 渲染的 UI 框架，引擎为 QuickJS（经 quickjs-kmp 接入）。Android / iOS 双端。

> 早期阶段。关键选型已定，M1 Counter 与 M2 列表页已在双端跑通（TSX → 模块字节码 → 引擎 → patch → Compose）；进度见 [docs/roadmap.md](./docs/roadmap.md)。

- 接入自己的 App：[docs/integration.md](./docs/integration.md)
- 设计文档与决策记录：[docs/](./docs/README.md)
- 响应式模型与引擎 benchmark：[bench/](./bench/README.md)
- 站点：tinyui.app（未上线）

## 目录

```
docs/        设计文档、ADR、roadmap
packages/    npm 包：tinyui-core · tinyui-native · tinyui-cli
compose/     KMP 库 app.tinyui:tinyui（Compose Multiplatform 侧）
updates/     KMP 库 app.tinyui:tinyui-updates（热下发：校验、落盘、选择、回退，见 docs/updates.md）
schema/      内置组件 schema（TS DSL），两侧契约的唯一真值，`pnpm schema` 生成
sample/      示例 App（sample/js 与 sample/js-extra 是两个包的页面源码，Gradle 构建时经 CLI 编成字节码打进资源）
bench/       响应式模型与引擎 benchmark
build-logic/ Gradle convention plugins
```

目录与命名依据见 [docs/README.md](./docs/README.md)。

## 安装

- Kotlin：`implementation("app.tinyui:tinyui:<version>")`（Maven Central；自带 `wang.harlon:quickjs-kmp`）；热下发另加 `app.tinyui:tinyui-updates` 与 Gradle 插件 `app.tinyui`（宿主构建时解析内置包），同版本号
- JS：`pnpm add tinyui-core tinyui-native` 与 `pnpm add -D tinyui-cli`，三包同版本号；`tinyui build` 用的 quickjs-kmp 宿主工具 `qjsc-kmp` 随 `tinyui-cli` 的依赖装好（macOS、Linux 预编译版）

版本号与 git tag 一致，不带 `v` 前缀，Maven 与 npm 三包同号同 tag 发：推 tag 触发 `publish.yml`，Maven 走 Sonatype，npm 走 trusted publishing（OIDC，无 token）。预发布版本的 Maven 产物可能只在 Central 的 snapshot 仓库（版本号多 `-SNAPSHOT`），见 [docs/integration.md](./docs/integration.md) §6。

从零接入的完整步骤（宿主、页面包、CI、日常操作）见 [docs/integration.md](./docs/integration.md)。

## 发布

版本号的真源是 `packages/core/package.json`：Kotlin 库的 `TinyUI.version` 由它生成，页面包的 `tinyui` 下限由它写入，所以源码构建与 Maven 产物报同一个数（docs/updates.md §1.1）。它另有四处镜像（native、cli 的 `package.json`，core 与 native 的 `VERSION` 导出），而 core 的 `VERSION` 会编进库内嵌的运行时字节码，所以改版本号一定伴随 `RuntimeBytecode.kt` 的重生成。只用脚本改：

1. `pnpm version:set <x.y.z>`：改五处并重生成字节码，提交为 `chore: 版本 <x.y.z>`，**直接推到 main，不开 PR**：这个提交是脚本生成的，没有可审的内容，要发的东西此前已各自走过 PR。没有 PR 的 CI 把关，推之前在本地跑过 `pnpm version:check <x.y.z>`、`pnpm runtime:check`、`pnpm test` 与 `./gradlew :compose:testAndroidHostTest :compose:apiCheck`（npm 与 Maven 两个 job 互不等待，Maven 这边测试失败时 npm 已经发出）
2. 在 main 的这个提交上打同号 tag 推送。`publish.yml` 先跑 `versions` job 核对五处等于 tag、字节码是最新的，不符则 Maven 与 npm 都不发
3. 想先看 npm 会发什么：Actions 里手动跑 `publish.yml`，只做 `--dry-run`
4. 预发布版本号带 `-`（如 `0.14.0-alpha01`）：npm 发到 dist-tag `next`（`latest` 留给正式版），GitHub Release 标成 prerelease；Maven 照常发同号版本，消费方显式写这个版本号才会用到
5. Maven Central 对每个组织有月度发布限额（Sonatype 的 Usage Center 看当前用量与上限；一次发版约 170 个文件，KMP 每个目标一组产物、每个产物再配签名与校验和）。超限后当月的正式发布被拒，`publish.yml` 的 `maven` job 失败而 npm 已发出。此时用 `snapshot.yml`（Actions 里手动触发，输入 tag）把同一个 tag 发到 Central 的 snapshot 仓库，版本号是 `<版本>-SNAPSHOT`；限额在下个自然月重置后重跑失败的 `maven` job 补上正式版本。alpha 阶段少发几次、攒着发，或直接只发 snapshot
6. GitHub Release 的「升级须知」「要点」由 `packages/cli/scripts/release-notes.ts` 调 OpenAI 起草（需仓库 secret `OPENAI_API_KEY`），排在自动生成的 PR 列表之前；没配 key 或调用失败就只有 PR 列表。发布后可在 Release 页上手改；本地预览：`node packages/cli/scripts/release-notes.ts <tag>`

## 构建

```sh
pnpm install                     # Node 22+，pnpm 10
./gradlew build                  # compose 库 + 测试（Android host / iOS simulator）+ sample APK + iOS framework；需要 JDK 25、Android SDK、Xcode
pnpm build && pnpm test          # 三个 npm 包
pnpm schema                      # 改了 schema/ 之后重新生成两侧代码
pnpm runtime                     # 改了 packages/core、packages/native 或升了 quickjs-kmp 之后，重新生成库内置的运行时字节码
```

sample 的 Gradle 构建会调 `tinyui embed` 把 `sample/js`、`sample/js-extra` 编成字节码并写成内置包，`qjsc-kmp` 来自 `pnpm install` 装好的 npm 包；Android host 测试还需要宿主 JNI 库。两种来源：

- 本地联调：`local.properties` 加 `quickjs-kmp.dir=<quickjs-kmp 仓路径>`，SDK 从源码构建（composite build），`qjsc-kmp` 与 JNI 库都由该仓的任务自动编出，零配置
- 否则：`TINYUI_QUICKJS_HOST_JNI` 指向含 `libquickjs_kmp` 的目录（CI 的做法见 `.github/workflows/build.yml`）；没有预编译 `qjsc-kmp` 的平台再用 `TINYUI_QJSC` 指向自己编的那份

## License

[MIT](./LICENSE)
