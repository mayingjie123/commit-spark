package com.ma.arkcommit;

import com.intellij.openapi.progress.ProgressIndicator;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/** 调用 OpenAI 兼容接口：支持 Chat Completions / Responses，默认流式。 */
final class ArkClient {

    private ArkClient() {
    }

    static class ArkException extends Exception {
        final int status;

        ArkException(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    /** 允许用户只填到 /api/v3 或 /api/plan/v3，自动补全到具体端点。 */
    static String resolveEndpoint(String endpoint, String format) {
        String base = endpoint == null ? "" : endpoint.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.endsWith("/chat/completions") || base.endsWith("/responses")) return base;
        return base + (ArkSettings.FORMAT_RESPONSES.equals(format) ? "/responses" : "/chat/completions");
    }

    /**
     * 流式生成：每段正文增量回调 onDelta，思考过程中的增量回调 onReasoning。
     * disableThinking=true 时请求关闭深度思考；模型不支持该参数会 400，此时自动重试一次。
     */
    static String stream(String endpoint, String model, String apiKey, String format, String prompt,
                         boolean disableThinking, ProgressIndicator indicator,
                         Consumer<String> onDelta, Consumer<String> onReasoning) throws Exception {
        try {
            return streamOnce(endpoint, model, apiKey, format, prompt, disableThinking,
                    indicator, onDelta, onReasoning);
        } catch (ArkException e) {
            if (disableThinking && e.status == 400) {
                return streamOnce(endpoint, model, apiKey, format, prompt, false,
                        indicator, onDelta, onReasoning);
            }
            throw e;
        }
    }

    private static String streamOnce(String endpoint, String model, String apiKey, String format, String prompt,
                                     boolean disableThinking, ProgressIndicator indicator,
                                     Consumer<String> onDelta, Consumer<String> onReasoning) throws Exception {
        boolean responses = ArkSettings.FORMAT_RESPONSES.equals(format);
        String thinking = disableThinking && !responses ? ",\"thinking\":{\"type\":\"disabled\"}" : "";
        String body = responses
                ? "{"
                    + "\"model\":" + MiniJson.quote(model) + ","
                    + "\"input\":" + MiniJson.quote(prompt) + ","
                    + "\"stream\":true"
                    + "}"
                : "{"
                    + "\"model\":" + MiniJson.quote(model) + ","
                    + "\"messages\":[{\"role\":\"user\",\"content\":" + MiniJson.quote(prompt) + "}],"
                    + "\"temperature\":0.3,"
                    + "\"stream\":true"
                    + thinking
                    + "}";

        String url = resolveEndpoint(endpoint, format);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();

        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer " + apiKey.trim())
                .timeout(Duration.ofMinutes(5))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<Stream<String>> response =
                client.send(request, HttpResponse.BodyHandlers.ofLines());

        if (response.statusCode() / 100 != 2) {
            StringBuilder errorBody = new StringBuilder();
            try (Stream<String> lines = response.body()) {
                lines.limit(40).forEach(line -> errorBody.append(line).append('\n'));
            }
            throw new ArkException(response.statusCode(), explain(response.statusCode(), errorBody.toString()));
        }

        StringBuilder raw = new StringBuilder();
        StringBuilder acc = new StringBuilder();
        boolean sawEventStream = false;

        try (Stream<String> lines = response.body()) {
            Iterator<String> iterator = lines.iterator();
            while (iterator.hasNext()) {
                if (indicator != null && indicator.isCanceled()) break;
                String line = iterator.next();
                if (line == null) continue;

                if (line.startsWith("data:")) {
                    sawEventStream = true;
                    String payload = line.substring(5).trim();
                    if (payload.isEmpty() || "[DONE]".equals(payload)) continue;
                    handleEvent(payload, acc, onDelta, onReasoning);
                    continue;
                }
                if (line.startsWith("event:") || line.startsWith(":") || line.isBlank()) continue;
                raw.append(line).append('\n');
            }
        }

        // 服务端没按 SSE 返回（部分网关忽略 stream 参数），退回整体解析。
        if (!sawEventStream) {
            return parseFull(raw.toString());
        }
        if (acc.length() == 0) {
            throw new ArkException(0, "流式响应里没有正文内容，检查模型是否支持 stream 或 thinking 参数");
        }
        return acc.toString();
    }

    /** 处理一条 SSE 事件：正文写进 acc，思考内容只回调不写入结果。 */
    private static void handleEvent(String payload, StringBuilder acc,
                                    Consumer<String> onDelta, Consumer<String> onReasoning) {
        Object parsed;
        try {
            parsed = MiniJson.parse(payload);
        } catch (Exception e) {
            return;
        }
        if (!(parsed instanceof Map)) return;
        Map<?, ?> json = (Map<?, ?>) parsed;

        Object error = json.get("error");
        if (error instanceof Map) {
            Object message = ((Map<?, ?>) error).get("message");
            throw new IllegalStateException("方舟返回错误：" + (message == null ? error : message));
        }

        // Responses API：{"type":"response.output_text.delta","delta":"..."}
        Object type = json.get("type");
        if (type instanceof String) {
            String name = (String) type;
            Object delta = json.get("delta");
            if (delta instanceof String) {
                if (name.endsWith("output_text.delta")) {
                    emit((String) delta, acc, onDelta);
                } else if (name.contains("reasoning")) {
                    if (onReasoning != null) onReasoning.accept((String) delta);
                }
            }
        }

        // Chat Completions：{"choices":[{"delta":{"content":"...","reasoning_content":"..."}}]}
        Object choices = json.get("choices");
        if (choices instanceof List && !((List<?>) choices).isEmpty()) {
            Object first = ((List<?>) choices).get(0);
            if (first instanceof Map) {
                Object delta = ((Map<?, ?>) first).get("delta");
                if (delta instanceof Map) {
                    Object reasoning = ((Map<?, ?>) delta).get("reasoning_content");
                    if (reasoning instanceof String && !((String) reasoning).isEmpty() && onReasoning != null) {
                        onReasoning.accept((String) reasoning);
                    }
                    Object content = ((Map<?, ?>) delta).get("content");
                    if (content instanceof String) emit((String) content, acc, onDelta);
                }
            }
        }
    }

    private static void emit(String text, StringBuilder acc, Consumer<String> onDelta) {
        if (text == null || text.isEmpty()) return;
        acc.append(text);
        if (onDelta != null) onDelta.accept(text);
    }

    /** 非流式一次性请求，设置页“测试连接”用。 */
    static String test(String endpoint, String model, String apiKey, String format) throws Exception {
        boolean responses = ArkSettings.FORMAT_RESPONSES.equals(format);
        String body = responses
                ? "{\"model\":" + MiniJson.quote(model) + ",\"input\":\"只回复两个字：正常\",\"stream\":false}"
                : "{\"model\":" + MiniJson.quote(model)
                    + ",\"messages\":[{\"role\":\"user\",\"content\":\"只回复两个字：正常\"}],"
                    + "\"temperature\":0.3,\"stream\":false}";

        String url = resolveEndpoint(endpoint, format);
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey.trim())
                .timeout(Duration.ofSeconds(120))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response =
                client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        String text = response.body() == null ? "" : response.body();
        if (response.statusCode() / 100 != 2) {
            throw new ArkException(response.statusCode(), explain(response.statusCode(), text));
        }
        return clean(parseFull(text));
    }

    /** 解析一次性返回的完整响应体。 */
    private static String parseFull(String text) throws ArkException {
        Object parsed = MiniJson.parse(text);
        if (!(parsed instanceof Map)) {
            throw new ArkException(0, "接口返回的不是 JSON 对象：" + brief(text));
        }
        Map<?, ?> root = (Map<?, ?>) parsed;

        Object error = root.get("error");
        if (error instanceof Map) {
            Object message = ((Map<?, ?>) error).get("message");
            throw new ArkException(0, String.valueOf(message == null ? error : message));
        }

        String content = readResponsesText(root);
        if (content == null || content.isBlank()) content = readChatText(root);
        if (content == null || content.isBlank()) {
            throw new ArkException(0, "返回内容为空：" + brief(text));
        }
        return clean(content);
    }

    private static String readChatText(Map<?, ?> root) {
        Object choices = root.get("choices");
        if (!(choices instanceof List) || ((List<?>) choices).isEmpty()) return null;
        Object first = ((List<?>) choices).get(0);
        if (!(first instanceof Map)) return null;
        Object message = ((Map<?, ?>) first).get("message");
        if (!(message instanceof Map)) return null;
        Object content = ((Map<?, ?>) message).get("content");
        return content instanceof String ? (String) content : null;
    }

    private static String readResponsesText(Map<?, ?> root) {
        Object outputText = root.get("output_text");
        if (outputText instanceof String && !((String) outputText).isBlank()) {
            return (String) outputText;
        }
        Object output = root.get("output");
        if (!(output instanceof List)) return null;
        StringBuilder sb = new StringBuilder();
        for (Object item : (List<?>) output) {
            if (!(item instanceof Map)) continue;
            Object contentList = ((Map<?, ?>) item).get("content");
            if (!(contentList instanceof List)) continue;
            for (Object part : (List<?>) contentList) {
                if (!(part instanceof Map)) continue;
                Object text = ((Map<?, ?>) part).get("text");
                if (text instanceof String) sb.append((String) text);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 把常见的 401/404 翻成人话，省得用户对着英文错误码猜。 */
    private static String explain(int code, String raw) {
        String detail = brief(raw);
        if (code == 401 || code == 403) {
            return "HTTP " + code + "：Key 无效或与接口地址不匹配。\n"
                    + "方舟的资源包/特惠 Key 只认 /api/plan/v3，标准 Key 用 /api/v3，确认地址前缀是否一致。\n"
                    + detail;
        }
        if (code == 404) {
            return "HTTP 404：地址或模型不存在。检查接口地址是否多写/少写了 /v3，模型名是否已在方舟开通。\n" + detail;
        }
        return "HTTP " + code + "：" + detail;
    }

    /** 去掉模型偶尔包上的 ``` 代码块围栏。 */
    private static String clean(String text) {
        String result = text.trim();
        if (result.startsWith("```")) {
            int firstLineEnd = result.indexOf('\n');
            if (firstLineEnd > 0) {
                result = result.substring(firstLineEnd + 1);
            } else {
                result = result.substring(3);
            }
            if (result.endsWith("```")) {
                result = result.substring(0, result.length() - 3);
            }
        }
        return result.trim();
    }

    private static String brief(String text) {
        String oneLine = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return oneLine.length() > 400 ? oneLine.substring(0, 400) + "…" : oneLine;
    }
}