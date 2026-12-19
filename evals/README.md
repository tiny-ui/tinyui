# evals

量一件事：编码 Agent 拿到一个 TinyUI 页面工程和一句需求，能不能把页面写对。

改包内文档、类型注释、报错文案或 CLI 之前先跑一遍留底，改完再跑，对比的是通过率，不是感觉。Agent 对 TinyUI 的全部了解只来自工程里装着的东西（`node_modules/tinyui-*`、工程自带的文件），所以包里多带一份文档、报错多说一句改法，都会反映在结果里。

## 目录

```
evals/
├── starter/            每个工作区的起点：一个只有首页的页面工程
├── tasks/<id>/
│   ├── PROMPT.md       给 Agent 的需求，原样作为它的全部指令
│   ├── check.test.ts   判定页面行为的测试，Agent 看不到
│   ├── solution/       参考解，叠在 starter 上
│   ├── broken/<步骤>-<错在哪>/   必须被拦下的错误答案，目录名第一段是最早拦下它的那一步
│   └── starter/        （可选）这个任务在起点之外多给的文件
├── src/
│   ├── host.ts         Node 里的无头宿主：吃 patch、维护节点树、派发事件、应答宿主调用、掌管时钟
│   ├── check.ts        check.test.ts 的入口
│   ├── grade.ts        判分：类型检查 → 构建 → 行为
│   ├── workspace.ts    建工作区
│   └── run.ts          跑 Agent 并判分
└── test/tasks.test.ts  任务自检
```

## 判分

一个工作区过三步才算通过：

| 步骤 | 做什么 |
|---|---|
| typecheck | 工程自己的 `tsc --noEmit` |
| build | 工程自己的 `tinyui build --js-only`，JSX 规则在这一步报 |
| behaviour | 把构建出的页面在 Node 里挂到无头宿主上，跑任务的 `check.test.ts` |

行为测试只认用户看得到的结果：屏幕上有哪些文字、按钮能不能点、点了之后发出什么请求、弹了什么提示、跳去哪一页。不规定用哪个组件、状态怎么存。

无头宿主与真机的差别：

- 不渲染，不算布局。页面长什么样、间距对不对，这里量不出来。
- 不按 schema 校验 prop，拼错的 prop 名不会被拒（真机上是 E5）。类型检查那一步会拦下大多数。
- 宿主能力是替身：`http` 由测试给应答，`toast` 立即结束，`confirm` 默认确认，定时器由测试拨动。
- 每次 `open()` 都给页面一份全新的运行时，对应真机上每页一个引擎。

## 运行

任务自检，不需要 Agent，CI 里随 `pnpm test` 跑：

```sh
pnpm build
pnpm --filter tinyui-evals test
```

它对仓库当前的包验证三件事：每个参考解三步全过；没动过的 starter 不过；每个 `broken/` 都被目录名声明的那一步拦下，且之前的步骤放行。任务自检不过，说明任务本身会把 Agent 判错。

跑 Agent：

```sh
pnpm --filter tinyui-evals eval --label baseline
pnpm --filter tinyui-evals eval --label with-reference --packages ../tinyui-schema-reference
pnpm --filter tinyui-evals eval --label with-agents-md --overlay <放着 AGENTS.md 的目录>
pnpm --filter tinyui-evals eval --help
pnpm --filter tinyui-evals compare baseline with-reference
```

- `--packages` 指定从哪个 checkout 打三个 npm 包装进工作区，默认是本仓库。对比两个分支的包，就跑两次、给不同的 `--label`。
- `--overlay` 把一个目录叠进每个工作区，用来试「工程里多一份 `AGENTS.md`」这类条件。
- 结果写到 `evals/results/<label>/`（不入库）：每次运行一个 `.json`（判分与三步的输出）、一个 `.jsonl`（Agent 的完整过程），外加 `summary.json`。
- `--grade-only` 对已有工作区重新判分，改了检查之后用。
- `--resume` 只跑这个 label 还没有结果、或结果无效的那些，一批运行中断后用它接着跑。
- `compare` 把两个 label 的结果按任务并排：通过次数，以及每次运行平均的轮数、耗时、花费、检查失败次数和读了包里多少文档、类型、源码。
- 同一个 `--label` 的结果是累加的：只重跑几个任务（`--tasks a,b`）会替换它们的结果、保留其余的。
- Agent 被外因打断的运行（接口拒绝、额度用完、命令起不来）记为 `VOID`，不计入通过率，重跑即可；撞上自己的预算或时限的记为未通过。遇到额度或鉴权类拒绝时，剩下的任务不再启动。

前提与边界：

- 需要本机已登录的 `claude` 命令行。每次运行都在消耗额度，`--budget` 是单次运行的上限。
- 工作区建在仓库之外（默认 `~/.cache/tinyui-evals`），祖先目录里没有任何指令文件。Agent 以 `--setting-sources project,local` 启动，不带机器主人的个人指令、技能和 MCP 服务。
- Agent 能读写工程，shell 命令在 Claude Code 自带的沙箱里随便跑：写只能落在工作区内，网络一律不通，也没有联网工具。被拒绝的调用次数记在结果里。

## 读结果

- 样本小。十个任务各跑一次，差一两个任务不说明问题；要比较两个条件，加 `--trials`，看多次里的通过次数。
- 通过率之外，看失败落在哪一步、哪一条检查：那是文档和报错该补的地方。`.jsonl` 里能看到 Agent 读了哪些文件、在哪个报错上绕了几轮。
- 轮数、花费、耗时一起记着。两个条件通过率相同的时候，少绕路的那个更好。

## 加任务

- 需求只写行为和屏幕上的文字，不点名 TinyUI 的 API。用哪个组件、哪个函数，是要量的东西。
- 检查只断言用户可见的结果；同一个需求有几种合理做法时都要放行（见 `order-tabs` 里对标签行的处理）。
- 至少配一个 `broken/`，优先收 Agent 真的会写出来的错法：把别的框架的习惯带过来的、文档里没说清的。
- 示例数据用中性内容，不出现任何真实的产品、接口或域名。
