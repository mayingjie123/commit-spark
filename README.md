# Commit Spark

WebStorm / IntelliJ 平台的 Git 提交信息生成插件，绑火山方舟（或任意 OpenAI 兼容接口）。

## 为什么单独做一个

- 直接用**文件所属仓库根目录**取 diff：多仓库工作区（如 `yonwork/` 下挂 8 个独立 repo）不会再报 `Could not access 'HEAD'`。
- 模型、提示词、语言全部在设置里可改，不依赖 Marketplace 插件。
- 只依赖 IDE 自带 API，不走 Gradle、不联网也能编译。

## 目录

```
ark-commit-plugin/
├── build.sh                 # 用本机 WebStorm 的 jar 直接编译，不需要 Gradle
├── install.sh               # 装到 WebStorm 2024.3 插件目录
├── src/main/resources/META-INF/plugin.xml
└── src/main/java/com/ma/arkcommit/
    ├── GenerateAction.java        # 提交工具栏按钮
    ├── GitDiff.java               # 按仓库分组取 diff（核心修复点）
    ├── ArkClient.java             # 调用 /chat/completions
    ├── MiniJson.java              # 极简 JSON，避免依赖第三方库
    ├── ArkSettings.java           # 持久化配置
    └── ArkSettingsConfigurable.java  # 设置页 UI
```

## 用

1. `./build.sh` 编译打包（产物 `build/ark-commit.jar`）。
2. `./install.sh` 安装。
3. 重启 WebStorm。
4. `Settings | Tools | Ark Commit`：填接口地址、模型、API Key。默认值已经是方舟的
   `https://ark.cn-beijing.volces.com/api/v3/chat/completions` + `deepseek-v4-flash`。
5. 打开提交窗口，勾选文件，点工具栏上的“生成提交信息”按钮，结果直接写进提交信息框。

## 配置项

| 项 | 说明 |
| --- | --- |
| 接口地址 | 可只填到 `/api/v3` 或 `/api/plan/v3`，插件按格式自动补全后缀 |
| API 格式 | `OpenAI Chat Completions`（默认）/ `OpenAI Responses` |
| 模型 | 方舟的模型名或推理接入点 ID（`ep-` 开头） |
| API Key | 方舟 API Key，明文存在 `arkCommit.xml`（文件名是历史遗留，不影响使用） |
| 提交信息语言 | 替换模板里的 `{{language}}` |
| 提示词模板 | 支持 `{{language}}`、`{{diff}}`；没写 `{{diff}}` 时自动把 diff 追加到末尾 |
| 测试连接 | 真发一次最短请求，确认地址 + Key + 模型三件套 |
| 关闭深度思考 | 请求带 `"thinking":{"type":"disabled"}`，首字延迟从数秒降到 1 秒级；模型不支持时自动重试一次 |

### 流式生成

生成时走 SSE，增量直接写进提交信息框（80ms 节流合并），不用等整段返回：

- `data:` 行里的 `choices[0].delta.content` 增量累加
- `reasoning_content`（思考过程）不写入结果，只把进度条文字刷成“模型思考中…”
- 点进度条的取消按钮可中断；已经写进去的部分保留
- 网关忽略 `stream` 参数（返回整段 JSON）时自动退回整体解析

### 方舟必看：`/api/v3` 与 `/api/plan/v3` 不通用

资源包 / 特惠版 Key 只在 `/api/plan/v3` 下有效，标准版 Key 只在 `/api/v3` 下有效。
用错前缀会返回 `401 AuthenticationError: The API key ... is missing or invalid`，看起来像 Key 坏了，其实是前缀错了。

## 实现要点

- 变更来自 `VcsDataKeys.COMMIT_WORKFLOW_UI` 的 `getIncludedChanges()` / `getIncludedUnversionedFiles()`，
  即“提交窗口里勾选了什么就生成什么”。
- 每个文件用 `GitUtil.getRepositoryForFile(project, filePath)` 找到所属仓库，按仓库根目录分组，
  再在该目录下执行 `git diff HEAD --no-ext-diff -- <相对路径…>`。
- `HEAD` 不存在（仓库还没有第一次提交）时，自动退回 `git diff` / `git diff --cached`。
- 未跟踪文件用 `git diff --no-index -- /dev/null <file>` 生成新增文件的 diff。
- diff 总长度超过 60000 字符会截断，避免 prompt 过大。
- 生成过程在后台任务里跑，完成后 `invokeLater` 写入 `CommitMessageUi`。

## 已知限制

- 按钮挂在 `ChangesView.CommitToolbar` 动作组上，这是 IDE 开放的唯一提交工具栏扩展点。
- API Key 存的是明文 XML（`~/Library/Application Support/JetBrains/WebStorm2024.3/options/arkCommit.xml`），
  与大多数同类插件一致；介意的话可以改成 `CredentialStore`。
- 只适配 2024.3（build 243）。升级 IDE 后需要把 `plugin.xml` 里 `since-build` 调大并重新编译。