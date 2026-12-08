package com.ma.arkcommit;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.VcsDataKeys;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.vcs.commit.CommitMessageUi;
import com.intellij.vcs.commit.CommitWorkflowUi;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** 提交面板工具栏上的“生成提交信息”按钮，流式写入。 */
public class GenerateAction extends AnAction {

    /** UI 刷新节流间隔，避免每个 token 都排队一次 invokeLater。 */
    private static final long UI_UPDATE_INTERVAL_MS = 80;

    public GenerateAction() {
        super("生成提交信息", "使用方舟模型根据所选变更生成提交信息", ArkIcons.GENERATE);
    }

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        CommitWorkflowUi ui = event.getData(VcsDataKeys.COMMIT_WORKFLOW_UI);
        event.getPresentation().setEnabled(project != null && ui != null);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        if (project == null) return;

        CommitWorkflowUi ui = event.getData(VcsDataKeys.COMMIT_WORKFLOW_UI);
        if (ui == null) {
            showNotification(project, "请先打开提交窗口并勾选要提交的变更。", NotificationType.WARNING);
            return;
        }

        ArkSettings settings = ArkSettings.getInstance();
        if (settings.getApiKey() == null || settings.getApiKey().isBlank()) {
            showNotification(project, "还没配置 API Key：Settings | Tools | Commit Spark", NotificationType.WARNING);
            return;
        }

        List<Change> changes = ui.getIncludedChanges();
        List<FilePath> untracked = ui.getIncludedUnversionedFiles();
        if ((changes == null || changes.isEmpty()) && (untracked == null || untracked.isEmpty())) {
            showNotification(project, "没有勾选任何变更，先在提交窗口里选中文档。", NotificationType.WARNING);
            return;
        }

        CommitMessageUi messageUi = ui.getCommitMessageUi();
        String endpoint = settings.getEndpoint();
        String model = settings.getModel();
        String apiKey = settings.getApiKey();
        String format = settings.getFormat();

        ProgressManager.getInstance().run(new Task.Backgroundable(project, "生成提交信息", true) {
            private volatile String result;

            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setText("读取 Git 差异…");
                if (messageUi != null) {
                    ApplicationManager.getApplication().invokeLater(messageUi::startLoading);
                }
                try {
                    String diff = GitDiff.collect(project, changes, untracked, indicator);
                    if (diff.isBlank()) {
                        showNotification(project, "选中的文件没有可用的 diff（可能未修改或不在 Git 仓库中）。",
                                NotificationType.WARNING);
                        return;
                    }

                    indicator.setText("请求模型生成…");
                    indicator.setIndeterminate(true);

                    StringBuilder acc = new StringBuilder();
                    long[] lastUpdate = {0L};

                    ArkClient.stream(endpoint, model, apiKey, format, settings.buildPrompt(diff),
                            settings.isDisableThinking(), indicator,
                            delta -> {
                                acc.append(delta);
                                long now = System.currentTimeMillis();
                                if (messageUi != null && now - lastUpdate[0] >= UI_UPDATE_INTERVAL_MS) {
                                    lastUpdate[0] = now;
                                    String snapshot = acc.toString();
                                    ApplicationManager.getApplication().invokeLater(
                                            () -> messageUi.setText(snapshot));
                                }
                            },
                            reasoning -> indicator.setText("模型思考中…"));

                    if (indicator.isCanceled()) return;
                    result = acc.toString();
                } catch (ProcessCanceledException canceled) {
                    // 用户点了进度条上的取消，保持已写入的部分
                } catch (Exception ex) {
                    showNotification(project, "生成失败：" + ex.getMessage(), NotificationType.ERROR);
                } finally {
                    if (messageUi != null) {
                        ApplicationManager.getApplication().invokeLater(messageUi::stopLoading);
                    }
                }
            }

            @Override
            public void onSuccess() {
                String text = result;
                if (text == null || text.isBlank()) return;
                if (messageUi == null) {
                    showNotification(project, "生成结果：\n" + text, NotificationType.INFORMATION);
                    return;
                }
                ApplicationManager.getApplication().invokeLater(() -> {
                    messageUi.setText(text);
                    messageUi.focus();
                });
            }
        });
    }

    private static void showNotification(Project project, String content, NotificationType type) {
        Notification notification = NotificationGroupManager.getInstance()
                .getNotificationGroup("Commit Spark")
                .createNotification(content, type);
        notification.notify(project);
    }
}