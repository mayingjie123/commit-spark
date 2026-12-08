package com.ma.arkcommit;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.Configurable;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.Nullable;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import java.awt.Color;

/** Settings | Tools | Commit Spark：接口、格式、模型、Key、语言、提示词、连接检测。 */
public class ArkSettingsConfigurable implements Configurable {

    private static final String[] FORMAT_LABELS = {"OpenAI Chat Completions", "OpenAI Responses"};

    private JBTextField endpointField;
    private JComboBox<String> formatCombo;
    private JBTextField modelField;
    private JPasswordField apiKeyField;
    private JBTextField languageField;
    private JBTextArea promptArea;
    private JBLabel statusLabel;
    private JButton testButton;
    private javax.swing.JCheckBox disableThinkingBox;

    @Override
    public String getDisplayName() {
        return "Commit Spark";
    }

    @Override
    public @Nullable String getHelpTopic() {
        return null;
    }

    @Override
    public @Nullable JComponent createComponent() {
        endpointField = new JBTextField();
        formatCombo = new JComboBox<>(FORMAT_LABELS);
        modelField = new JBTextField();
        apiKeyField = new JPasswordField();
        languageField = new JBTextField();
        promptArea = new JBTextArea(10, 60);
        promptArea.setLineWrap(true);
        promptArea.setWrapStyleWord(true);
        statusLabel = new JBLabel("尚未检测");
        statusLabel.setForeground(JBColor.GRAY);

        disableThinkingBox = new javax.swing.JCheckBox("关闭深度思考（首字更快，不支持该参数时自动回退）");

        testButton = new JButton("测试连接");
        testButton.addActionListener(e -> runConnectionTest());

        JButton resetButton = new JButton("恢复默认");
        resetButton.addActionListener(e -> {
            endpointField.setText(ArkSettings.DEFAULT_ENDPOINT);
            formatCombo.setSelectedIndex(0);
            modelField.setText(ArkSettings.DEFAULT_MODEL);
            languageField.setText(ArkSettings.DEFAULT_LANGUAGE);
            disableThinkingBox.setSelected(true);
            promptArea.setText(ArkSettings.DEFAULT_PROMPT);
            promptArea.setCaretPosition(0);
        });

        JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 8, 0));
        buttons.add(testButton);
        buttons.add(statusLabel);
        buttons.add(resetButton);

        JPanel hint = new JPanel(new java.awt.BorderLayout());
        JBLabel hintLabel = new JBLabel(
                "<html>地址可只填到 <code>/api/v3</code> 或 <code>/api/plan/v3</code>，"
                        + "插件会按所选格式自动补 <code>/chat/completions</code> 或 <code>/responses</code>。<br/>"
                        + "方舟资源包/特惠 Key 用 <code>/api/plan/v3</code>；标准 Key 用 <code>/api/v3</code>。</html>");
        hintLabel.setForeground(JBColor.GRAY);
        hint.add(hintLabel, java.awt.BorderLayout.WEST);

        return FormBuilder.createFormBuilder()
                .addLabeledComponent("接口地址：", endpointField)
                .addComponent(hint)
                .addLabeledComponent("API 格式：", formatCombo)
                .addLabeledComponent("模型：", modelField)
                .addLabeledComponent("API Key：", apiKeyField)
                .addLabeledComponent("提交信息语言：", languageField)
                .addComponent(disableThinkingBox)
                .addLabeledComponent("提示词模板：", new JBScrollPane(promptArea))
                .addComponent(buttons)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
    }

    private void runConnectionTest() {
        if (endpointField == null || modelField == null || apiKeyField == null || testButton == null) return;

        String endpoint = endpointField.getText().trim();
        String model = modelField.getText().trim();
        String key = new String(apiKeyField.getPassword()).trim();
        String format = selectedFormat();

        // 异步回调期间设置页可能被关闭或重建，字段会被置空，所以这里抓住局部引用。
        final JButton button = testButton;
        final JBLabel label = statusLabel;

        if (endpoint.isEmpty() || model.isEmpty()) {
            setStatus(label, "地址和模型不能为空", false);
            return;
        }
        if (key.isEmpty()) {
            setStatus(label, "请先填 API Key", false);
            return;
        }

        button.setEnabled(false);
        setStatus(label, "检测中…", null);

        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            long start = System.currentTimeMillis();
            try {
                String reply = ArkClient.test(endpoint, model, key, format);
                long cost = System.currentTimeMillis() - start;
                String text = reply.length() > 60 ? reply.substring(0, 60) + "…" : reply;
                ApplicationManager.getApplication().invokeLater(
                        () -> setStatus(label, "连接成功（" + cost + " ms）：" + text, Boolean.TRUE));
            } catch (Exception ex) {
                String message = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                ApplicationManager.getApplication().invokeLater(
                        () -> setStatus(label, message, Boolean.FALSE));
            } finally {
                ApplicationManager.getApplication().invokeLater(() -> button.setEnabled(true));
            }
        });
    }

    /** success=null 表示中间态（检测中）。 */
    private static void setStatus(JBLabel statusLabel, String text, Boolean success) {
        if (statusLabel == null || !statusLabel.isDisplayable()) return;
        if (text != null && text.contains("\n")) {
            statusLabel.setText("<html>" + text.replace("\n", "<br/>") + "</html>");
        } else {
            statusLabel.setText(text);
        }
        if (success == null) {
            statusLabel.setForeground(JBColor.GRAY);
        } else if (success) {
            statusLabel.setForeground(new JBColor(new Color(0x1B7F3B), new Color(0x6BD08B)));
        } else {
            statusLabel.setForeground(new JBColor(new Color(0xC0392B), new Color(0xFF8A80)));
        }
    }

    private String selectedFormat() {
        return formatCombo.getSelectedIndex() == 1 ? ArkSettings.FORMAT_RESPONSES : ArkSettings.FORMAT_CHAT;
    }

    @Override
    public boolean isModified() {
        ArkSettings settings = ArkSettings.getInstance();
        return !endpointField.getText().trim().equals(settings.getEndpoint())
                || !selectedFormat().equals(settings.getFormat())
                || !modelField.getText().trim().equals(settings.getModel())
                || !new String(apiKeyField.getPassword()).trim().equals(settings.getApiKey())
                || !languageField.getText().trim().equals(settings.getLanguage())
                || disableThinkingBox.isSelected() != settings.isDisableThinking()
                || !promptArea.getText().equals(settings.getPrompt());
    }

    @Override
    public void apply() {
        ArkSettings settings = ArkSettings.getInstance();
        settings.setEndpoint(endpointField.getText().trim());
        settings.setFormat(selectedFormat());
        settings.setModel(modelField.getText().trim());
        settings.setApiKey(new String(apiKeyField.getPassword()).trim());
        settings.setLanguage(languageField.getText().trim());
        settings.setDisableThinking(disableThinkingBox.isSelected());
        settings.setPrompt(promptArea.getText());
    }

    @Override
    public void reset() {
        ArkSettings settings = ArkSettings.getInstance();
        endpointField.setText(settings.getEndpoint());
        formatCombo.setSelectedIndex(
                ArkSettings.FORMAT_RESPONSES.equals(settings.getFormat()) ? 1 : 0);
        modelField.setText(settings.getModel());
        apiKeyField.setText(settings.getApiKey());
        languageField.setText(settings.getLanguage());
        disableThinkingBox.setSelected(settings.isDisableThinking());
        promptArea.setText(settings.getPrompt());
        promptArea.setCaretPosition(0);
        setStatus(statusLabel, "尚未检测", null);
    }

    @Override
    public void disposeUIResources() {
        endpointField = null;
        formatCombo = null;
        modelField = null;
        apiKeyField = null;
        languageField = null;
        promptArea = null;
        statusLabel = null;
        testButton = null;
        disableThinkingBox = null;
    }
}