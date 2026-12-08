package com.ma.arkcommit;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jetbrains.annotations.NotNull;

@State(name = "ArkCommitSettings", storages = @Storage("arkCommit.xml"))
public class ArkSettings implements PersistentStateComponent<ArkSettings.State> {

    public static final String DEFAULT_ENDPOINT = "https://ark.cn-beijing.volces.com/api/plan/v3";
    public static final String DEFAULT_MODEL = "deepseek-v4-flash";
    public static final String DEFAULT_LANGUAGE = "中文";
    public static final String DEFAULT_FORMAT = "chat";

    public static final String FORMAT_CHAT = "chat";
    public static final String FORMAT_RESPONSES = "responses";

    public static final String DEFAULT_PROMPT =
            "请根据下面的代码差异生成 Git 提交信息，并严格使用以下格式：\n" +
            "\n" +
            "type(scope): ✨ 简洁的提交摘要\n" +
            "\n" +
            "- 🍰 具体变更一\n" +
            "- 🔧 具体变更二\n" +
            "- 📝 具体变更三\n" +
            "\n" +
            "要求：\n" +
            "1. 第一行遵循 Conventional Commits，冒号后依次为一个 emoji 和 description。\n" +
            "2. emoji 必须与 type 和变更内容匹配，例如 feat 使用 ✨、fix 使用 🐛、docs 使用 📝、refactor 使用 ♻️、" +
            "test 使用 ✅、chore 使用 🔧、style 使用 💄、perf 使用 ⚡️、ci 使用 🚀、build 使用 📦、revert 使用 ⏪。\n" +
            "3. 只输出提交信息本身，不要解释、不要代码块包裹。\n" +
            "4. 语言使用 {{language}}。";

    /** 字段留空表示“使用默认值”，这样用户改过的项才会被写进 xml。 */
    public static class State {
        public String endpoint;
        public String model;
        public String apiKey;
        public String language;
        public String prompt;
        public String format;
        public Boolean disableThinking;
    }

    private State state = new State();

    public static ArkSettings getInstance() {
        return ApplicationManager.getApplication().getService(ArkSettings.class);
    }

    @Override
    public @NotNull State getState() {
        return state;
    }

    @Override
    public void loadState(@NotNull State state) {
        this.state = state;
    }

    private static String or(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    public String getEndpoint() { return or(state.endpoint, DEFAULT_ENDPOINT); }
    public String getModel() { return or(state.model, DEFAULT_MODEL); }
    public String getApiKey() { return state.apiKey == null ? "" : state.apiKey; }
    public String getLanguage() { return or(state.language, DEFAULT_LANGUAGE); }
    public String getPrompt() { return or(state.prompt, DEFAULT_PROMPT); }
    public String getFormat() { return or(state.format, DEFAULT_FORMAT); }

    public void setEndpoint(String value) { state.endpoint = value; }
    public void setModel(String value) { state.model = value; }
    public void setApiKey(String value) { state.apiKey = value; }
    public void setLanguage(String value) { state.language = value; }
    public void setPrompt(String value) { state.prompt = value; }
    public void setFormat(String value) { state.format = value; }

    /** 默认关闭深度思考，首字延迟更低；模型不支持时 ArkClient 会自动回退。 */
    public boolean isDisableThinking() {
        return state.disableThinking == null || state.disableThinking;
    }

    public void setDisableThinking(boolean value) { state.disableThinking = value; }

    /** 模板里没写 {{diff}} 时自动把 diff 追加到末尾。 */
    public String buildPrompt(String diff) {
        String text = getPrompt();
        text = text.replace("{{language}}", getLanguage());
        if (text.contains("{{diff}}")) {
            return text.replace("{{diff}}", diff);
        }
        return text + "\n\n```diff\n" + diff + "\n```";
    }
}