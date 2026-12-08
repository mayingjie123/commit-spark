# Commit Spark

<p align="center">
  <img src="docs/icon-preview.png" width="360" alt="Commit Spark 图标">
</p>

给提交窗口加一颗按钮：勾选文件，点一下，AI 把 diff 读成一条规范的 commit message，直接流式写进提交信息框。

默认对接**火山方舟**，也可以指向任何 OpenAI 兼容接口（DeepSeek 官方、OpenAI、Ollama、自建网关都行）。

## 为什么单独做一个

- **多仓库工作区不会挂**：直接用「文件所属仓库」的根目录取 diff。像 `yonwork/` 下挂 8 个独立 repo 这种母目录，Marketplace 上的插件会拿母目录当仓库根跑 `git diff HEAD`，直接报 `Could not access 'HEAD'`；本插件按文件分组取 diff，从根上避开。
- **模型和提示词都是你的**：接口地址、模型、语言、提示词模板全在设置里改，不绑死某家。
- **不依赖 Gradle**：用本机 IDE 自带的 jar 直接 `javac`，离线也能编译。

## 安装

方式一（推荐）：`Settings | Plugins | ⚙ | Install Plugin from Disk`，选 `dist/commit-spark-1.0.0.zip`，重启 IDE。

方式二（开发用）：

```bash
./build.sh      # 产物 build/ark-commit.jar
./install.sh    # 装到 ~/Library/Application Support/JetBrains/WebStorm2024.3/plugins/CommitSpark/
```

## 用

1. 重启后打开 `Settings | Tools | Commit Spark`，填接口地址、模型、API Key，点「测试连接」确认三件套没问题。
2. 打开提交窗口（`⌘K`），勾选要提交的文件。
3. 点工具栏上那颗星芒按钮 → 生成过程实时写进提交信息框，不想等就点取消。
4. 生成完自己再改两笔，提交。

## 配置项

| 项 | 说明 |
| --- | --- |
| 接口地址 | 可只填到 `/api/v3` 或 `/api/plan/v3`，插件按 API 格式自动补全后缀 |
| API 格式 | `OpenAI Chat Completions`（默认）/ `OpenAI Responses` |
| 模型 | 方舟模型名或推理接入点 ID（`ep-` 开头） |
| API Key | 明文存在 `arkCommit.xml`（文件名是历史遗留，不影响使用） |
| 提交信息语言 | 替换模板里的 `{{language}}` |
| 提示词模板 | 支持 `{{language}}`、`{{diff}}`；没写 `{{diff}}` 时自动把 diff 追加到末尾 |
| 测试连接 | 真发一次最短请求，确认地址 + Key + 模型三件套 |
| 关闭深度思考 | 请求带 `"thinking":{"type":"disabled"}`，首字延迟从十几秒降到 1 秒级；模型不支持时自动重试一次 |

### 方舟必看：`/api/v3` 与 `/api/plan/v3` 不通用

资源包 / 特惠版 Key 只在 `/api/plan/v3` 下有效，标准版 Key 只在 `/api/v3` 下有效。用错前缀会返回
`401 AuthenticationError: The API key ... is missing or invalid`，看着像 Key 坏了，其实只是前缀错了。
默认值给的是 `/api/plan/v3`，标准 Key 用户自己改成 `/api/v3` 即可。

## 实现要点

- 变更来自 `VcsDataKeys.COMMIT_WORKFLOW_UI` 的 `getIncludedChanges()` / `getIncludedUnversionedFiles()`，即「提交窗口里勾了什么就生成什么」。
- 每个文件用 `GitUtil.getRepositoryForFile(project, filePath)` 找到所属仓库，按仓库根目录分组后再执行 `git diff HEAD --no-ext-diff -- <相对路径…>`。
- `HEAD` 不存在（仓库还没有第一次提交）时自动退回 `git diff` / `git diff --cached`；未跟踪文件用 `git diff --no-index -- /dev/null <file>`。
- 生成走 SSE 流式（80ms 节流合并再写回 UI）：`choices[0].delta.content` 增量累加，`reasoning_content` 只用来刷「模型思考中…」不写入结果；网关忽略 `stream` 返回整段 JSON 时自动退回整体解析。
- diff 超过 60000 字符会截断，避免 prompt 过大。
- 全过程在后台任务里跑，写回 UI 用 `invokeLater`。

## 目录

```
commit-spark/
├── build.sh                          # 用本机 IDE 的 jar 直接编译，不需要 Gradle
├── install.sh                        # 装到 WebStorm 2024.3 插件目录
├── docs/icon-preview.png
├── src/main/resources/META-INF/plugin.xml
└── src/main/java/com/ma/arkcommit/
    ├── GenerateAction.java           # 提交工具栏按钮
    ├── GitDiff.java                  # 按仓库分组取 diff（核心修复点）
    ├── ArkClient.java                # 调用接口 + SSE 流式
    ├── MiniJson.java                 # 极简 JSON，避免依赖第三方库
    ├── ArkSettings.java              # 持久化配置与默认提示词
    ├── ArkSettingsConfigurable.java  # 设置页 UI
    └── ArkIcons.java                 # 自绘星芒图标
```

包名保持 `com.ma.arkcommit` 是历史遗留（插件最初叫 Ark Commit），改名会丢已有配置，故保留。

## 已知限制

- 按钮挂在 `ChangesView.CommitToolbar` 动作组上，这是 IDE 开放的唯一提交工具栏扩展点，位置无法精确落在「提交信息框上方」那一格。
- API Key 存明文 XML（`~/Library/Application Support/JetBrains/WebStorm2024.3/options/arkCommit.xml`），与多数同类插件一致；介意可改成 `CredentialStore`。
- 只适配 2024.3（build 243）。换 IDE 版本需改 `plugin.xml` 的 `since-build` 后重新编译。

## License

[MIT](LICENSE)