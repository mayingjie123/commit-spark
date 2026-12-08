package com.ma.arkcommit;

import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vcs.FilePath;
import com.intellij.openapi.vcs.changes.Change;
import com.intellij.openapi.vcs.changes.ContentRevision;
import com.intellij.openapi.vfs.VirtualFile;
import git4idea.GitUtil;
import git4idea.repo.GitRepository;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 按“文件所属的 Git 仓库”分组取 diff，避免项目根不是仓库（多仓库工作区）时报
 * "Could not access 'HEAD'"。
 */
final class GitDiff {

    private static final int MAX_TOTAL_CHARS = 60000;
    private static String gitExecutable;

    private GitDiff() {
    }

    static String collect(Project project,
                          List<Change> changes,
                          List<FilePath> untrackedFiles,
                          ProgressIndicator indicator) throws Exception {
        Map<String, List<String>> tracked = new LinkedHashMap<>();
        Map<String, List<String>> untracked = new LinkedHashMap<>();

        for (Change change : changes) {
            ContentRevision revision =
                    change.getAfterRevision() != null ? change.getAfterRevision() : change.getBeforeRevision();
            if (revision == null) continue;
            add(project, revision.getFile(), tracked);
        }
        if (untrackedFiles != null) {
            for (FilePath file : untrackedFiles) {
                add(project, file, untracked);
            }
        }

        StringBuilder out = new StringBuilder();
        for (String root : tracked.keySet()) {
            if (indicator != null) indicator.checkCanceled();
            List<String> paths = tracked.get(root);
            String chunk = diffForRepo(root, paths, untracked.getOrDefault(root, List.of()), indicator);
            if (!chunk.isBlank()) {
                out.append("# 仓库：").append(root).append('\n').append(chunk).append('\n');
            }
            if (out.length() > MAX_TOTAL_CHARS) break;
        }

        String result = out.toString();
        if (result.length() > MAX_TOTAL_CHARS) {
            result = result.substring(0, MAX_TOTAL_CHARS) + "\n…(diff 过长已截断)";
        }
        return result;
    }

    private static void add(Project project, FilePath file, Map<String, List<String>> target) {
        if (file == null || file.getPath() == null) return;
        try {
            GitRepository repository = GitUtil.getRepositoryForFile(project, file);
            if (repository == null || repository.getRoot() == null) return;
            String rootPath = repository.getRoot().getPath();
            String relative = relativize(rootPath, file.getPath());
            if (relative == null || relative.isEmpty() || relative.startsWith("..")) return;
            target.computeIfAbsent(rootPath, key -> new ArrayList<>()).add(relative);
        } catch (Exception ignored) {
            // 该文件不在 Git 仓库中，跳过
        }
    }

    private static String relativize(String root, String path) {
        String prefix = root.endsWith(File.separator) ? root : root + File.separator;
        if (path.startsWith(prefix)) {
            return path.substring(prefix.length());
        }
        return null;
    }

    private static String diffForRepo(String root,
                                      List<String> trackedPaths,
                                      List<String> untrackedPaths,
                                      ProgressIndicator indicator) {
        List<String> args = new ArrayList<>();
        args.add("diff");
        args.add("HEAD");
        args.add("--no-ext-diff");
        args.add("--");
        args.addAll(trackedPaths);

        String diff = runGit(root, args, false);
        if (diff == null) {
            // 仓库还没有任何提交时 HEAD 不存在，退回工作区/暂存区 diff
            List<String> fallback = new ArrayList<>();
            fallback.add("diff");
            fallback.add("--no-ext-diff");
            fallback.add("--");
            fallback.addAll(trackedPaths);
            diff = runGit(root, fallback, true);
            if (diff == null) {
                List<String> cached = new ArrayList<>();
                cached.add("diff");
                cached.add("--cached");
                cached.add("--no-ext-diff");
                cached.add("--");
                cached.addAll(trackedPaths);
                diff = runGit(root, cached, true);
            }
        }

        StringBuilder sb = new StringBuilder(diff == null ? "" : diff);

        for (String path : untrackedPaths) {
            if (indicator != null) indicator.checkCanceled();
            List<String> args2 = new ArrayList<>();
            args2.add("diff");
            args2.add("--no-ext-diff");
            args2.add("--no-index");
            args2.add("--");
            args2.add("/dev/null");
            args2.add(path);
            String untrackedDiff = runGit(root, args2, true);
            if (untrackedDiff != null && !untrackedDiff.isBlank()) {
                sb.append(untrackedDiff).append('\n');
            }
        }
        return sb.toString();
    }

    /** 返回 stdout；失败返回 null（expectDiffExitCode=true 时把退出码 1 视为正常）。 */
    private static String runGit(String workDir, List<String> args, boolean expectDiffExitCode) {
        List<String> command = new ArrayList<>();
        command.add(resolveGit());
        command.addAll(args);
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(new File(workDir));
            builder.redirectErrorStream(false);
            Process process = builder.start();
            StringBuilder stdout = new StringBuilder();
            StringBuilder stderr = new StringBuilder();
            Thread errReader = new Thread(() -> {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        stderr.append(line).append('\n');
                    }
                } catch (Exception ignored) {
                }
            });
            errReader.start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buffer = new char[8192];
                int read;
                while ((read = reader.read(buffer)) != -1) {
                    stdout.append(buffer, 0, read);
                }
            }
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            errReader.join(1000);
            int code = process.exitValue();
            if (code == 0) return stdout.toString();
            if (expectDiffExitCode && code == 1) return stdout.toString();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    private static synchronized String resolveGit() {
        if (gitExecutable != null) return gitExecutable;
        String[] candidates = {"git", "/usr/local/bin/git", "/opt/homebrew/bin/git", "/usr/bin/git"};
        for (String candidate : candidates) {
            if ("git".equals(candidate)) {
                gitExecutable = candidate;
                return candidate;
            }
            if (new File(candidate).canExecute()) {
                gitExecutable = candidate;
                return candidate;
            }
        }
        gitExecutable = "git";
        return gitExecutable;
    }
}