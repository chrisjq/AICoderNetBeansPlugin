package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.files;

import java.io.File;
import java.io.IOException;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionDecision;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.events.PermissionEvent;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolPropertyEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpToolInvoker;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.TimeoutEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.FileUtils;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans.RefactoringProvider;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/**
 * Shared reviewed writes for WriteFile, ApplyEdit, SaveFile and external tools.
 *
 * <p>
 * Every entry point checks, in this order: the file path (blank is refused before any I/O), the project-scope gate, the
 * missing-listener refusal, and then the content (null, charset and the {@value #MAX_PROPOSED_BYTES}-byte cap). A
 * proposal identical to the current content returns {@link #NO_CHANGES_MESSAGE} and never opens the diff panel. Once
 * the user accepts, the file is compared with its state at proposal time under the mutation lock. If it changed, the
 * write is refused with {@link #STALE_FILE_MESSAGE}.
 *
 * <p>
 * The single-edit {@link #edit} keeps its historical first-match behaviour for the built-in tools.
 */
public final class ReviewedWrite {

    /**
     * The largest proposed content, in bytes of the file's charset. Larger proposals are refused before review.
     */
    public static final int MAX_PROPOSED_BYTES = 2 * 1024 * 1024;

    static final String NO_CHANGES_MESSAGE = "No changes: the file already has this content, so no diff was opened.";
    static final String STALE_FILE_MESSAGE = "file changed while the diff was open; re-read and retry.";

    private static final String NOT_IN_PROJECT = "Error: file path is not within the allowed project directories";
    private static final String TIMEOUT_MESSAGE = "Timed out waiting for the user to review this change in the diff panel — "
            + "the user did not respond in time. You may retry.";

    private ReviewedWrite() {
    }

    public static String write(McpHookServer server, AbstractAiSession session, String filePath,
                               String content, boolean allowConfigDirExemption, boolean refuseWithoutListener) {
        if (isBlank(filePath)) {
            return pathRequired();
        }
        if (server == null) {
            return NOT_IN_PROJECT;
        }
        // The session's own config dir (memory, logs) is its own working data, so it is
        // auto-accepted: written directly with no diff panel and no PermissionEvent. This is a
        // deliberate policy choice, consistent with the built-in Write hook. Checked before the
        // project-scope gate so it works even for a restrict-to-project session.
        if (allowConfigDirExemption && server.isOwnSessionConfigFile(session.getId(), filePath)) {
            String problem = contentProblem(content, filePath);
            if (problem != null) {
                return problem;
            }
            return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                                   () -> RefactoringProvider.writeFileContent(filePath, content));
        }
        if (!McpHookServer.isProjectFileAllowed(server, session.getId(), filePath)) {
            return McpHookServer.fileAccessDeniedMessage(server, session.getId(), filePath);
        }
        AiProcessEventListener listener = session.getAiProcessEventListener();
        if (listener == null && refuseWithoutListener) {
            return "Refused: no listener is available to review this write.";
        }
        String problem = contentProblem(content, filePath);
        if (problem != null) {
            return problem;
        }
        if (listener == null) {
            return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                                   () -> RefactoringProvider.writeFileContent(filePath, content));
        }
        // Flushed before the snapshot, so a later flush (for example GetFileContent's, while the
        // diff panel is open) does not bump the mtime and look like someone else's edit.
        RefactoringProvider.FlushResult preFlush
                = RefactoringProvider.flushUnsavedEditorChanges(FileUtils.resolveByPath(filePath));
        if (preFlush.error() != null) {
            return preFlush.error();
        }
        if (content.equals(currentContentOrNull(filePath))) {
            return NO_CHANGES_MESSAGE;
        }
        FileUtils.FileSnapshot approved = FileUtils.FileSnapshot.capture(filePath);
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        listener.onAiProcessEvent(new PermissionEvent("Write", filePath, null, null, content, future));
        String rejection = rejectionOrNull(future, "write");
        if (rejection != null) {
            return rejection;
        }
        return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                               () -> ifUnchanged(filePath, approved,
                                                                 () -> RefactoringProvider.writeFileContent(filePath, content)));
    }

    public static String edit(McpHookServer server, AbstractAiSession session, String filePath,
                              String oldString, String newString, boolean replaceAll, int expectedCount,
                              boolean allowConfigDirExemption, boolean refuseWithoutListener) {
        if (isBlank(filePath)) {
            return pathRequired();
        }
        if (server == null) {
            return NOT_IN_PROJECT;
        }
        // Own-config exemption: see write(). Consistent with the built-in Edit hook.
        if (allowConfigDirExemption && server.isOwnSessionConfigFile(session.getId(), filePath)) {
            return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                                   () -> RefactoringProvider.applyEdit(filePath, oldString, newString, replaceAll, expectedCount));
        }
        if (!McpHookServer.isProjectFileAllowed(server, session.getId(), filePath)) {
            return McpHookServer.fileAccessDeniedMessage(server, session.getId(), filePath);
        }
        AiProcessEventListener listener = session.getAiProcessEventListener();
        if (listener == null && refuseWithoutListener) {
            return "Refused: no listener is available to review this edit.";
        }
        if (listener == null) {
            return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                                   () -> RefactoringProvider.applyEdit(filePath, oldString, newString, replaceAll, expectedCount));
        }
        RefactoringProvider.FlushResult preFlush
                = RefactoringProvider.flushUnsavedEditorChanges(FileUtils.resolveByPath(filePath));
        if (preFlush.error() != null) {
            return preFlush.error();
        }
        FileUtils.FileSnapshot approved = FileUtils.FileSnapshot.capture(filePath);
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        listener.onAiProcessEvent(new PermissionEvent("Edit", filePath, oldString, newString, null, replaceAll, future));
        String rejection = rejectionOrNull(future, "edit");
        if (rejection != null) {
            return rejection;
        }
        return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                               () -> ifUnchanged(filePath, approved,
                                                                 () -> RefactoringProvider.applyEdit(filePath, oldString, newString, replaceAll, expectedCount)));
    }

    /**
     * SaveFile's historical content branch. No-content flushing stays in SaveFileTool.
     */
    public static String saveNew(McpHookServer server, AbstractAiSession session, String fp,
                                 String content, boolean allowConfigDirExemption, boolean refuseWithoutListener) {
        return saveNew(server, session, fp, content, allowConfigDirExemption, refuseWithoutListener, null);
    }

    /**
     * {@link #saveNew} with the tool name the diff panel and the log show, such as an external tool's "wire (module)".
     */
    public static String saveNew(McpHookServer server, AbstractAiSession session, String fp,
                                 String content, boolean allowConfigDirExemption, boolean refuseWithoutListener,
                                 String toolLabel) {
        if (isBlank(fp)) {
            return pathRequired();
        }
        if (server == null) {
            return NOT_IN_PROJECT;
        }
        String sessionId = session.getId();
        boolean ownConfigFile = allowConfigDirExemption && server.isOwnSessionConfigFile(sessionId, fp);
        if (!ownConfigFile && !McpHookServer.isProjectFileAllowed(server, sessionId, fp)) {
            return McpHookServer.fileAccessDeniedMessage(server, sessionId, fp);
        }
        AiProcessEventListener listener = session.getAiProcessEventListener();
        if (refuseWithoutListener && listener == null) {
            return "Refused: no listener is available to review this write.";
        }
        String problem = contentProblem(content, fp);
        if (problem != null) {
            return problem;
        }
        if (ownConfigFile || listener == null) {
            return McpToolInvoker.withFileMutation(sessionId, Set.of(fp),
                                                   () -> RefactoringProvider.writeFileContent(fp, content));
        }
        // SaveFile with content creates NEW files only. Existing files are updated with ApplyEdit.
        if (new File(fp).exists()) {
            return "File already exists: " + fp + ". Use " + McpToolEnum.APPLY_EDIT.toolName() + " to update it.";
        }
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        listener.onAiProcessEvent(new PermissionEvent("Write", fp, null, null, content, false, future, toolLabel));
        String rejection = rejectionOrNull(future, "write");
        if (rejection != null) {
            return rejection;
        }
        return McpToolInvoker.withFileMutation(sessionId, Set.of(fp),
                                               () -> saveFileCreateAfterRecheck(fp, content));
    }

    public record Edit(String oldString, String newString, boolean replaceAll) {}

    /**
     * Proposes several edits to one file as a single reviewed change.
     *
     * <p>
     * Every {@code oldString} is matched against the ORIGINAL content, not against the result of earlier edits. An edit
     * without {@code replaceAll} must match exactly once. With {@code replaceAll}, every non-overlapping occurrence is
     * replaced. Two matched ranges that overlap are an error naming both edit numbers. The matched ranges are applied
     * in descending offset order. The whole proposal is built in memory first, so it is all-or-nothing: a failed or
     * ambiguous edit changes nothing and opens no diff.
     */
    public static String edits(McpHookServer server, AbstractAiSession session, String filePath,
                               List<Edit> edits, boolean allowConfigDirExemption, boolean refuseWithoutListener) {
        return edits(server, session, filePath, edits, allowConfigDirExemption, refuseWithoutListener, null);
    }

    /**
     * {@link #edits} with the tool name the diff panel and the log show, such as an external tool's "wire (module)".
     * Built-in callers use the operation name as their display label.
     */
    public static String edits(McpHookServer server, AbstractAiSession session, String filePath,
                               List<Edit> edits, boolean allowConfigDirExemption, boolean refuseWithoutListener,
                               String toolLabel) {
        if (isBlank(filePath)) {
            return pathRequired();
        }
        if (server == null || session == null) {
            return "Refused: no active session or server.";
        }
        boolean exempt = allowConfigDirExemption && server.isOwnSessionConfigFile(session.getId(), filePath);
        if (!exempt && !McpHookServer.isProjectFileAllowed(server, session.getId(), filePath)) {
            return McpHookServer.fileAccessDeniedMessage(server, session.getId(), filePath);
        }
        AiProcessEventListener listener = session.getAiProcessEventListener();
        if (listener == null && refuseWithoutListener) {
            return "Refused: no listener is available to review this edit.";
        }
        FileObject file = FileUtils.resolveByPath(filePath);
        if (file == null) {
            return FileUtils.fileNotFoundMessage(filePath);
        }
        RefactoringProvider.FlushResult flush = RefactoringProvider.flushUnsavedEditorChanges(file);
        if (flush.error() != null) {
            return flush.error();
        }
        File disk = FileUtil.toFile(file);
        if (disk == null) {
            return "Edit refused: no disk path for " + filePath;
        }
        // Captured before the read, so a change between read and proposal is seen as stale at accept time.
        FileUtils.FileSnapshot approved = FileUtils.FileSnapshot.capture(filePath);
        Charset charset = RefactoringProvider.resolveCharset(file);
        String original;
        try {
            original = RefactoringProvider.decodeText(Files.readAllBytes(disk.toPath()), charset);
        }
        catch (CharacterCodingException e) {
            return "Refused: " + RefactoringProvider.invalidEncodingMessage(charset);
        }
        catch (IOException e) {
            return "Edit refused: " + e.getMessage();
        }
        String proposed;
        try {
            proposed = applyEdits(original, edits);
        }
        catch (IllegalArgumentException failure) {
            return "Edit refused: " + failure.getMessage();
        }
        if (proposed.equals(original)) {
            return NO_CHANGES_MESSAGE;
        }
        String problem = contentProblem(proposed, filePath);
        if (problem != null) {
            return problem;
        }
        if (listener == null) {
            return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                                   () -> RefactoringProvider.writeFileContent(filePath, proposed));
        }
        CompletableFuture<PermissionDecision> future = new CompletableFuture<>();
        listener.onAiProcessEvent(new PermissionEvent("Edit", filePath, original, proposed, null, false, future, toolLabel));
        String rejection = rejectionOrNull(future, "edit");
        if (rejection != null) {
            return rejection;
        }
        return McpToolInvoker.withFileMutation(session.getId(), Set.of(filePath),
                                               () -> ifUnchanged(filePath, approved,
                                                                 () -> RefactoringProvider.writeFileContent(filePath, proposed)));
    }

    /**
     * Applies the edits to {@code original} as described in {@link #edits}. Package-private for tests.
     *
     * @throws IllegalArgumentException if an edit is malformed, matches nothing, matches more than once without
     * {@code replaceAll}, or overlaps another edit
     */
    static String applyEdits(String original, List<Edit> edits) {
        if (edits == null || edits.isEmpty()) {
            throw new IllegalArgumentException("edits must not be empty");
        }
        // Each span is {start, end, editNumber}, with numbers counted from 1.
        List<int[]> spans = new ArrayList<>();
        for (int i = 0; i < edits.size(); i++) {
            int number = i + 1;
            Edit edit = edits.get(i);
            if (edit == null || edit.oldString() == null || edit.oldString().isEmpty() || edit.newString() == null) {
                throw new IllegalArgumentException("edit " + number + " needs a nonempty oldString and a newString");
            }
            String target = edit.oldString();
            if (edit.replaceAll()) {
                int found = 0;
                for (int at = original.indexOf(target); at >= 0; at = original.indexOf(target, at + target.length())) {
                    spans.add(new int[]{at, at + target.length(), number});
                    found++;
                }
                if (found == 0) {
                    throw notFound(number);
                }
            }
            else {
                int first = original.indexOf(target);
                if (first < 0) {
                    throw notFound(number);
                }
                if (original.indexOf(target, first + 1) >= 0) {
                    throw new IllegalArgumentException("edit " + number + ": oldString is not unique in the original content");
                }
                spans.add(new int[]{first, first + target.length(), number});
            }
        }
        spans.sort(Comparator.comparingInt(span -> span[0]));
        int reach = -1;
        int owner = 0;
        for (int[] span : spans) {
            if (span[0] < reach) {
                throw new IllegalArgumentException("edit " + owner + " overlaps edit " + span[2]
                        + "; overlapping edits are not allowed");
            }
            if (span[1] > reach) {
                reach = span[1];
                owner = span[2];
            }
        }
        StringBuilder result = new StringBuilder(original);
        for (int i = spans.size() - 1; i >= 0; i--) {
            int[] span = spans.get(i);
            result.replace(span[0], span[1], edits.get(span[2] - 1).newString());
        }
        return result.toString();
    }

    private static IllegalArgumentException notFound(int number) {
        return new IllegalArgumentException("edit " + number + ": oldString was not found in the original content");
    }

    private static String saveFileCreateAfterRecheck(String filePath, String content) {
        if (new File(filePath).exists()) {
            return "Refused: " + filePath + ": appeared while the diff was open; re-read and retry.";
        }
        return RefactoringProvider.writeFileContent(filePath, content);
    }

    /**
     * Runs the action only if the file is still the one the user reviewed. Otherwise it refuses.
     */
    private static String ifUnchanged(String filePath, FileUtils.FileSnapshot approved, Supplier<String> action) {
        return approved.matches(filePath) ? action.get() : "Refused: " + filePath + ": " + STALE_FILE_MESSAGE;
    }

    /**
     * Waits for the user's decision. Returns null when the change was approved, otherwise the refusal to report.
     */
    private static String rejectionOrNull(CompletableFuture<PermissionDecision> future, String noun) {
        PermissionDecision decision;
        try {
            decision = future.get(TimeoutEnum.USER_APPROVAL_WAIT_MILLIS.millis(), TimeUnit.MILLISECONDS);
        }
        catch (TimeoutException e) {
            // A timeout is not a rejection: the user never acted on the diff panel, so it is retryable.
            return TIMEOUT_MESSAGE;
        }
        catch (Exception e) {
            decision = PermissionDecision.denied(null);
        }
        if (decision != null && decision.allow()) {
            return null;
        }
        return decision != null && decision.message() != null && !decision.message().isBlank()
               ? "User rejected the " + noun + ": " + decision.message().trim() + " — do not retry this change"
               : "User rejected the " + noun + " — do not retry this change";
    }

    /**
     * Checks proposed content before any review. Null content, content the file's charset cannot encode, and content
     * over {@link #MAX_PROPOSED_BYTES} are refused.
     *
     * @return the refusal message, or null when the content is acceptable
     */
    private static String contentProblem(String content, String filePath) {
        if (content == null) {
            return "Refused: content is required.";
        }
        Charset charset = RefactoringProvider.resolveCharset(filePath);
        int bytes;
        try {
            bytes = RefactoringProvider.encodeText(content, charset).length;
        }
        catch (IOException ex) {
            return "Refused: " + RefactoringProvider.invalidEncodingMessage(charset);
        }
        if (bytes > MAX_PROPOSED_BYTES) {
            return "Refused: proposed content is " + bytes + " bytes; the limit is " + MAX_PROPOSED_BYTES + " bytes.";
        }
        return null;
    }

    /**
     * The file's current text, or null when it is not a readable regular file.
     */
    private static String currentContentOrNull(String filePath) {
        File disk = new File(filePath);
        if (!disk.isFile()) {
            return null;
        }
        try {
            return RefactoringProvider.decodeText(Files.readAllBytes(disk.toPath()), RefactoringProvider.resolveCharset(filePath));
        }
        catch (IOException e) {
            return null;
        }
    }

    private static String pathRequired() {
        return "Error: " + McpToolPropertyEnum.FILE_PATH.key() + " is required";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
