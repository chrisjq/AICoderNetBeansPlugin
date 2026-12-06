package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginUtil;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.SessionRegistry;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.serialization.SessionPersistenceManager;
import org.netbeans.api.project.Project;
import org.netbeans.api.project.ui.OpenProjects;

/**
 * Owns every session's file/project access scope and answers every "may this session touch this path" question in one
 * place. Extracted out of {@link
 * McpHookServer}, which now holds one instance and exposes its original public/package methods as thin delegating
 * wrappers — same signatures, same behaviour, so none of the ~20 tool call sites (or the native Claude Edit/Write hook
 * dispatch) needed to change.
 * <p>
 * Permission logic here spans TWO entirely separate directory trees, and mixing them up is exactly the mistake that
 * motivated this class's predecessor bugs — keep them straight:
 * <ul>
 * <li>{@code ~/.ai-coder/{type}/{sessionId}/} ({@link PluginUtil#getPluginAiSessionConfigDir}) — the session's own
 * memory, logs, and {@code tool_results} spool. EXEMPTED from restrict-to-project via {@link #isOwnSessionConfigFile}:
 * a session may freely read and write here with any tool, the same as a project file.</li>
 * <li>{@code SessionPersistenceManager.defaultBaseDir()/{sessionId}/} ({@code
 * ~/.netbeans/.aicoder/{sessionId}/}) — the session's serialized conversation, {@code history.json} and
 * {@code context.json}. The OPPOSITE treatment via {@link #isSessionPersistenceDirFile}: VETOED entirely, for every
 * session and every tool, for read as well as write — this is audit trail data, not working data any session gets to
 * manage, its own included.</li>
 * </ul>
 * These two trees never overlap. A session's own-config exemption and its history veto can never cancel each other out,
 * but conflating them (treating history.json as if it lived under the exempted tree, or the exempted tree as if it were
 * audit data) is precisely the premise error this class exists to make impossible to repeat silently.
 */
public class SessionFileScopeRegistry {

    private static final Logger LOG = Logger.getLogger(SessionFileScopeRegistry.class.getName());

    /**
     * Filenames that legitimately live directly at {@code
     * SessionPersistenceManager.defaultBaseDir()}'s ROOT rather than inside any session's own subdirectory:
     * {@code sessions.json} (the shared session index) and the two template files. These are exempt from
     * {@link #isSessionPersistenceDirFile} even though they sit in the same tree — everything else under that base is
     * per-session audit data.
     */
    private static final Set<String> BASE_LEVEL_FILES_EXEMPT
            = Set.of("sessions.json", "config-templates.json", "instruction-templates.json");

    /**
     * Converts a caller-supplied string to a {@link Path}, or null when the platform cannot represent it.
     * <p>
     * {@code Path.of} throws {@link InvalidPathException} for a string the filesystem rejects outright — an embedded
     * NUL is the usual case. Every scope check below runs BEFORE the tool handler, so an unguarded conversion here
     * escaped as a JSON-RPC {@code -32603 Internal error} for EVERY tool that takes a file path, not just the one being
     * called. Guarding inside the individual tools could never fix it, because the throw happened first.
     * <p>
     * A null return means "deny", and that is the safe direction: a path the filesystem cannot even represent is not
     * inside any project directory, so refusing it is both correct and fail-closed.
     */
    /**
     * True when the platform cannot turn this string into a path at all.
     * <p>
     * Used only to choose the REFUSAL WORDING. The decision to deny is made by the scope checks themselves and does not
     * consult this — so a malformed path is refused whether or not anyone asks this question, and the two concerns
     * cannot drift apart into a case that is explained but not denied.
     */
    static boolean isMalformedPath(String filePath) {
        return filePath != null && !filePath.isBlank() && pathOrNull(filePath) == null;
    }

    /**
     * True when a non-blank path cannot be resolved to a physical location at all (see {@link #resolveRealPath}). Such
     * a path is denied outright, so it is never judged by its name alone.
     */
    private static boolean isUnresolvable(String filePath) {
        Path requested = pathOrNull(filePath);
        return requested != null && resolveRealPath(requested) == null;
    }

    private static Path pathOrNull(String filePath) {
        try {
            return Path.of(filePath);
        }
        catch (InvalidPathException e) {
            return null;
        }
    }

    /**
     * Longest chain of symbolic links followed before a path is treated as unresolvable.
     */
    private static final int MAX_SYMLINK_DEPTH = 40;

    /**
     * The physical location {@code p} resolves to, or null when that cannot be known. Every caller must treat null as a
     * denial: a path that cannot be resolved is never assumed to be inside a project or outside the protected trees.
     * <p>
     * A path that does not exist yet resolves through its deepest existing ancestor, so a new file is judged by where
     * its directory really is. A dangling symbolic link is followed to its target, so a link pointing out of the
     * project is judged by that target rather than by its name. A symbolic loop, a chain deeper than
     * {@link #MAX_SYMLINK_DEPTH}, or any failure other than a missing file (permission denied, for example) yields
     * null. A regular file standing where a directory is expected is judged like a missing path, through the file
     * itself.
     */
    private static Path resolveRealPath(Path p) {
        return resolveRealPath(p, 0);
    }

    private static Path resolveRealPath(Path p, int depth) {
        if (depth > MAX_SYMLINK_DEPTH) {
            return null;
        }
        try {
            return p.toRealPath();
        }
        catch (NoSuchFileException e) {
            if (Files.isSymbolicLink(p)) {
                return resolveDanglingLink(p, depth);
            }
            return resolveMissing(p.toAbsolutePath(), depth);
        }
        catch (IOException e) {
            return resolveBeneathRegularFile(p);
        }
    }

    /**
     * Resolves a path that cannot be read because one of its ancestors is a regular file, such as {@code file/child}.
     * The path can never exist, so it is judged like a missing path: through the physical location of the deepest
     * existing ancestor, which must be a regular file. Any other failure (an ancestor that is a directory, a symbolic
     * link or a dangling link, a loop, permission denied) yields null, so the caller denies the path.
     */
    private static Path resolveBeneathRegularFile(Path p) {
        Path tail = null;
        Path current = p.toAbsolutePath();
        while (current != null) {
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
                if (!Files.isRegularFile(current, LinkOption.NOFOLLOW_LINKS)) {
                    return null;
                }
                try {
                    Path real = current.toRealPath();
                    return (tail == null ? real : real.resolve(tail)).normalize();
                }
                catch (IOException e) {
                    return null;
                }
            }
            Path name = current.getFileName();
            if (name == null) {
                return null;
            }
            tail = tail == null ? name : name.resolve(tail);
            current = current.getParent();
        }
        return null;
    }

    /**
     * Follows a symbolic link whose target does not exist. A relative target is resolved against the link's own
     * directory.
     */
    private static Path resolveDanglingLink(Path link, int depth) {
        try {
            Path absolute = link.toAbsolutePath();
            Path target = Files.readSymbolicLink(absolute);
            Path parent = absolute.getParent();
            Path resolved = parent == null ? target : parent.resolve(target);
            return resolveRealPath(resolved, depth + 1);
        }
        catch (IOException e) {
            return null;
        }
    }

    /**
     * Resolves a path that does not exist, through its deepest existing ancestor, with the missing tail appended again.
     * Resolving symlinks before collapsing '..' matters: lexical normalization first can turn a path through a symlink
     * into a different filesystem target. An ancestor that is itself a dangling link is followed, so a missing file
     * under such a link cannot escape the scope check.
     */
    private static Path resolveMissing(Path abs, int depth) {
        Path tail = abs.getFileName();
        Path parent = abs.getParent();
        while (parent != null) {
            try {
                return parent.toRealPath().resolve(tail).normalize();
            }
            catch (NoSuchFileException ex) {
                if (Files.isSymbolicLink(parent)) {
                    Path target = resolveDanglingLink(parent, depth);
                    return target == null ? null : target.resolve(tail).normalize();
                }
                Path name = parent.getFileName();
                if (name == null) {
                    return null;
                }
                tail = name.resolve(tail);
                parent = parent.getParent();
            }
            catch (IOException ex) {
                return null;
            }
        }
        return abs.normalize();
    }

    private record SessionScope(AiTypeEnum aiType, List<File> projectDirs, boolean restrictToProjectFiles) {

    }

    private final Map<String, SessionScope> sessionScopes = new ConcurrentHashMap<>();

    /**
     * Sets a session's scope unconditionally — used at first registration, where aiType is always supplied. Pure
     * bookkeeping: the single scope entry is replaced atomically, so readers never observe a half-updated scope.
     */
    void registerScope(String sessionId, AiTypeEnum aiType, List<File> projectDirs, boolean restrictToProjectFiles) {
        sessionScopes.put(sessionId, new SessionScope(aiType, projectDirs, restrictToProjectFiles));
        logScopeChange("register", sessionId, aiType, projectDirs, restrictToProjectFiles);
    }

    /**
     * Refreshes a session's scope. Unlike {@link #registerScope}, aiType may be null (unchanged) — the caller may be
     * refreshing project dirs/restrict flag alone without knowing or needing to touch the AI type.
     */
    void updateScope(String sessionId, AiTypeEnum aiType, List<File> projectDirs, boolean restrictToProjectFiles) {
        SessionScope previous = sessionScopes.get(sessionId);
        AiTypeEnum effectiveAiType = aiType != null ? aiType : previous == null ? null : previous.aiType();
        sessionScopes.put(sessionId, new SessionScope(effectiveAiType, projectDirs, restrictToProjectFiles));
        logScopeChange("update", sessionId, effectiveAiType, projectDirs, restrictToProjectFiles);
    }

    /**
     * Diagnostic trail for scope changes — session id, AI type, and project dirs both as the caller supplied them and
     * as they resolve on disk (symlinks/relative paths can make those differ, and a mismatch there is exactly the kind
     * of thing worth being able to see after the fact). Behind {@link PluginSettings#isDebugJson()} like every other
     * diagnostic log in this class of problem.
     */
    private static void logScopeChange(String action, String sessionId, AiTypeEnum aiType, List<File> projectDirs,
                                       boolean restrictToProjectFiles) {
        if (!PluginSettings.isDebugJson()) {
            return;
        }
        List<String> asGiven = new ArrayList<>();
        List<String> asReal = new ArrayList<>();
        if (projectDirs != null) {
            for (File dir : projectDirs) {
                asGiven.add(dir.getPath());
                Path real = resolveRealPath(dir.toPath());
                asReal.add(real == null ? "<unresolvable>" : real.toString());
            }
        }
        LOG.log(Level.INFO,
                "Session scope {0}: session={1}, aiType={2}, restrictToProjectFiles={3}, projectDirs(given)={4}, projectDirs(real)={5}",
                new Object[]{action, sessionId, aiType, restrictToProjectFiles, asGiven, asReal});
    }

    /**
     * True once a session has a registered restrict-to-project flag. Used to distinguish "known session, scope says no"
     * from "this session's scope was never registered at all" in denial messages. Deliberately NOT cleared on teardown
     * (see McpHookServer#unregisterSession) — an in-flight call during teardown must still see the scope it started
     * with.
     */
    boolean hasScope(String sessionId) {
        return sessionScopes.containsKey(sessionId);
    }

    boolean isFileAllowed(String sessionId, String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return false;
        }
        // Vetoed unconditionally, even for an unrestricted session and regardless of
        // WHICH session owns it — see isSessionPersistenceDirFile for why this is
        // checked before, not after, the unrestricted-access shortcut below.
        if (isSessionPersistenceDirFile(filePath)) {
            return false;
        }
        // Checked before the unrestricted-access shortcut so a malformed path is denied
        // the same way regardless of restrict-to-project — otherwise an unrestricted
        // session's malformed path sailed past this method entirely (true, wrongly) and
        // reached the tool's own Path.of call downstream, producing "Not a usable path"
        // instead of the "Malformed path" wording every restricted session already got
        // from fileAccessDeniedMessage. isMalformedPath is false for a path that is simply
        // not there yet (Path.of succeeds for a not-yet-existing path), so this can never
        // block a WriteFile destination or a Copy/MoveFile target.
        if (isMalformedPath(filePath)) {
            return false;
        }
        // Fail closed: a path that cannot be resolved (a symlink loop, or a link too deep to follow) is never allowed,
        // whatever its name or the session's restrict setting says.
        if (isUnresolvable(filePath)) {
            return false;
        }
        // Self-heal BEFORE consulting the maps below: a session with no scope entry at
        // all is either a genuinely unknown id (selfHealScope no-ops) or one that lost
        // its scope to a health-tick server replacement — in the latter case
        // this recovers it in time to answer this same call correctly, rather than
        // denying it and waiting for the session's next submit.
        if (!hasScope(sessionId)) {
            selfHealScope(sessionId);
        }
        if (isUnrestrictedFileAccess(sessionId)) {
            return true;
        }
        // Restrict is on: the file must resolve inside one of the session's registered
        // project roots. An empty dir list fails closed (never fail-open, which would
        // open the whole FS if scope was never populated).
        return isWithinProjectDirs(sessionId, filePath);
    }

    /**
     * Recovers a session's scope from the currently open projects when the registry has no entry for it at all — the
     * specific failure mode behind a prior health-tick server replacement: a server swap used to start with an empty
     * {@link SessionFileScopeRegistry}, so every session was denied until its own next submit or a project open/close
     * called {@code updateSessionScope} again. Now that this registry survives a server replacement (see
     * {@link McpServerRegistry#fileScope()}), the only sessions this can still apply to are ones whose FIRST
     * registration has not happened yet or was otherwise lost — this closes that gap immediately, on the very call that
     * would otherwise be refused, instead of leaving it to an arbitrary later trigger.
     * <p>
     * Deliberately does not invent a scope for an unknown id: it only succeeds for a {@code sessionId} with a live
     * {@link AbstractAiSession} in {@link SessionRegistry} — that registry is populated only by real session creation,
     * so its presence IS the authentication this relies on, not a guess. The recovered scope is exactly what the
     * legitimate refresh path ({@code AiTopComponent.refreshMcpSessionScope}) would compute: every currently open
     * project (the same set {@link #isUnderAnyOpenProject} already iterates) and the session's own live
     * {@link AiSessionSettings#effectiveRestrictToProjectFiles()} — so a healed session ends up with the identical
     * scope its own next submit would have set anyway.
     *
     * @return true if a scope was registered (the caller should re-check its predicate once more against the
     * now-populated maps), false if {@code sessionId} has no live session to recover from
     */
    boolean selfHealScope(String sessionId) {
        if (sessionId == null || hasScope(sessionId)) {
            return false;
        }
        AbstractAiSession session = SessionRegistry.get(sessionId);
        if (session == null) {
            return false;
        }
        AiSessionSettings settings = session.getSettings();
        boolean restrict = settings != null && settings.effectiveRestrictToProjectFiles();
        List<File> dirs = new ArrayList<>();
        for (Project p : OpenProjects.getDefault().getOpenProjects()) {
            dirs.add(new File(p.getProjectDirectory().getPath()));
        }
        registerScope(sessionId, session.getType(), dirs, restrict);
        if (PluginSettings.isDebugJson()) {
            LOG.log(Level.INFO, "Self-healed file scope for session {0} (aiType={1}, restrict={2})",
                    new Object[]{sessionId, session.getType(), restrict});
        }
        return true;
    }

    /**
     * True when {@code filePath} is ANY session's own subdirectory of {@code
     * SessionPersistenceManager.defaultBaseDir()} — {@code
     * <base>/{anySessionId}/} — or anything inside it (history.json, context.json, their
     * atomic-save/corruption-recovery siblings, or the bare directory itself), EXCEPT the handful of files that
     * legitimately live at {@code <base>}'s root ({@link #BASE_LEVEL_FILES_EXEMPT}).
     * <p>
     * Deliberately NOT scoped to the calling session — matched structurally (is this under some immediate child
     * directory of {@code <base>}, and is that child not one of the root-level exempt files), not against the caller's
     * own id. History/context data belongs to whichever session it names; no OTHER session may reach it either. An
     * earlier version of this check resolved only the CALLER's own {@code <base>/{sessionId}/} directory, which meant
     * session B asking for session A's history file resolved a directory that didn't contain the target path at all,
     * fell through as "not my own dir", and — with restrict-to-project off — was allowed by the generic
     * unrestricted-access shortcut.
     * <p>
     * Covers the WHOLE per-session subdirectory rather than just the "history.json"/"context.json" filenames: an
     * earlier, filename-matching version of this check missed that {@code CopyFile}/{@code MoveFile} take a target
     * DIRECTORY, not a target filename — moving or copying an unrelated file onto another session's subdirectory
     * slipped through because the incoming name (or {@code CopyFile}'s {@code newName}) didn't literally read
     * "history.json", even though the destination directory was the protected one. {@code CopyFile}'s {@code newName}
     * in particular could be chosen to manufacture a file literally named {@code history.json} in someone else's
     * directory — exactly the tampering this exists to prevent. Denying the whole subdirectory closes that regardless
     * of what name an incoming file would take.
     * <p>
     * Deliberately invisible to every file tool for READ as well as write: a session already receives its OWN
     * conversation as context through the normal mechanism, so a raw read here would be a second, unmediated channel to
     * audit-trail data, and a write/delete/move/rename/copy-onto would let a session (its own or another's) rewrite
     * what is recorded as having happened. This is a DIFFERENT directory tree from {@code
     * ~/.ai-coder/{type}/{sessionId}/} (which {@link #isOwnSessionConfigFile} exempts, for memory/logs/tool_results) —
     * the two never overlap, so this veto and that exemption cannot cancel each other out.
     * <p>
     * Checked from inside {@link #isFileAllowed} so every caller inherits the veto automatically, including an
     * otherwise-unrestricted session, which {@link #isUnrestrictedFileAccess} would otherwise wave straight through.
     * The native Claude Edit/Write hook does not call {@link #isFileAllowed} (it inlines the equivalent checks), so it
     * re-checks this directly instead of inheriting it — see McpHookServer's hook dispatch.
     */
    boolean isSessionPersistenceDirFile(String filePath) {
        Path relative = persistenceBaseRelativeOrNull(filePath);
        if (relative == null || relative.toString().isEmpty()) {
            // Outside the tree entirely, or the base directory itself — relativize
            // returns an empty path when the two are equal.
            return false;
        }
        return !(relative.getNameCount() == 1 && BASE_LEVEL_FILES_EXEMPT.contains(relative.toString()));
    }

    /**
     * True when {@code filePath} may not be WRITTEN — created, overwritten, deleted, moved, or written onto as a
     * Move/Copy destination — because it lies anywhere under {@code SessionPersistenceManager.defaultBaseDir()}.
     * Strictly wider than {@link #isSessionPersistenceDirFile}, and deliberately so, in the two places that predicate
     * stops short:
     * <ul>
     * <li>{@link #BASE_LEVEL_FILES_EXEMPT} — {@code sessions.json} and the two template files. The read exemption is
     * kept (nothing in the plugin reads them through a file tool today, but removing a granted read is a behaviour
     * change nobody asked for, and an earlier whole-tree veto was rejected for exactly that reason). The WRITE
     * exemption is not defensible: {@code sessions.json} is where {@code SessionPersistenceManager#persist} records
     * every session's own security posture — {@code restrictToProjectFiles}, {@code autoAccept}, {@code
     * allowWebRequests} — so a session able to rewrite it could widen its own permissions and have that survive an IDE
     * restart. Silently, if it is running with Auto-Accept on.</li>
     * <li>The base directory itself, which {@link #isSessionPersistenceDirFile} returns false for. Deleting or moving
     * {@code <base>} destroys every session's history at once; it is a strictly worse outcome than the single-file
     * tampering the veto already blocks, and nothing legitimately writes it through a tool.</li>
     * </ul>
     * Read gates keep calling {@link #isSessionPersistenceDirFile}; only write/delete/move gates call this. See
     * {@link McpHookServer#isProjectFileAllowed} and {@link McpHookServer#isFileWritable} for where the split is
     * applied.
     */
    boolean isSessionPersistenceWriteDenied(String filePath) {
        return persistenceBaseRelativeOrNull(filePath) != null;
    }

    /**
     * {@code filePath} expressed relative to {@code SessionPersistenceManager.defaultBaseDir()}, or null when it
     * resolves outside that tree (or cannot be resolved at all). An EMPTY path means it IS the base directory — callers
     * that care about that case must test for it, since an empty path still reports a name count of 1.
     * <p>
     * Both sides go through {@link #resolveRealPath}, so symlinked and not-yet-existing paths are compared as the
     * filesystem will ultimately resolve them, not as the caller happened to spell them.
     */
    private Path persistenceBaseRelativeOrNull(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return null;
        }
        try {
            Path requested = pathOrNull(filePath);
            if (requested == null) {
                return null;
            }
            Path baseDir = resolveRealPath(SessionPersistenceManager.defaultBaseDir());
            Path resolvedFile = resolveRealPath(requested);
            if (baseDir == null || resolvedFile == null) {
                return null;
            }
            return resolvedFile.startsWith(baseDir) ? baseDir.relativize(resolvedFile) : null;
        }
        catch (Exception e) {
            return null;
        }
    }

    boolean isUnrestrictedFileAccess(String sessionId) {
        SessionScope scope = sessionScopes.get(sessionId);
        return scope != null && !scope.restrictToProjectFiles();
    }

    /**
     * Denial message for a session/path whose server and sessionId are already known good (null-server and
     * null/blank-sessionId are handled by {@link McpHookServer#fileAccessDeniedMessage(McpHookServer, String, String)}
     * before this is ever called).
     */
    String fileAccessDeniedMessage(String sessionId, String filePath) {
        // Ordered widest-predicate-last: a base-level index/template file is write-denied
        // but NOT dir-file, so it needs its own wording — saying "protected in its
        // entirety ... read, write, delete" of a file the caller can in fact read would
        // be a lie the caller cannot act on.
        if (isSessionPersistenceWriteDenied(filePath) && !isSessionPersistenceDirFile(filePath)) {
            return "Access denied: " + filePath + " is AI session index or template data at the root of "
                    + "the serialized conversation directory. It is readable, but never writable by any "
                    + "tool or session: it records which sessions exist and each session's own security "
                    + "settings (project scope, auto-accept, web access), so a session that could rewrite "
                    + "it could widen its own permissions. Ask the user to change these in the IDE.";
        }
        if (isSessionPersistenceDirFile(filePath)) {
            return "Access denied: " + filePath + " is inside an AI session's serialized conversation "
                    + "directory, which is protected in its entirety — every path it contains, whatever "
                    + "the filename — from every file tool (read, write, delete, move, or copy, including "
                    + "as a Move/Copy destination) for every session including its own, regardless of "
                    + "project scope or the restrict-to-project setting. Renaming or choosing a different "
                    + "filename will not change this result.";
        }
        if (!hasScope(sessionId)) {
            // By the time this message is built, every caller has already run the gate (isFileAllowed /
            // isWithinProjectDirs) that attempts selfHealScope — so reaching here means that attempt already failed:
            // no live AbstractAiSession exists for this id. Recovery has to come from outside this call, hence the
            // two concrete actions named below rather than "retry" (which implies this call alone could succeed
            // again unaided).
            return "Access denied: file access scope is not yet registered for this session, and it could not be "
                    + "recovered automatically because no active session was found for this id. Send another "
                    + "message in this session to re-register its scope, or ask the user to open or close a "
                    + "project to trigger a refresh.";
        }
        return "Access denied: " + filePath + " is outside the allowed project scope for this session.";
    }

    /**
     * True if {@code filePath} resolves to a location inside one of the session's registered project roots. Independent
     * of the restrict-to-project flag, so a caller can ask "is this a project file?" directly. Fails closed when the
     * session has no registered roots.
     * <p>
     * Attempts {@link #selfHealScope} first when the session has no scope at all — this is the predicate the native
     * Claude Edit/Write hook dispatch calls directly (see {@code McpHookServer}'s hook handling), which does not go
     * through {@link #isFileAllowed}, so it needs its own self-heal attempt rather than inheriting one.
     */
    boolean isWithinProjectDirs(String sessionId, String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return false;
        }
        if (!hasScope(sessionId)) {
            selfHealScope(sessionId);
        }
        SessionScope scope = sessionScopes.get(sessionId);
        List<File> dirs = scope == null ? null : scope.projectDirs();
        if (dirs == null || dirs.isEmpty()) {
            return false;
        }
        Path requested = pathOrNull(filePath);
        if (requested == null) {
            return false;
        }
        Path resolvedFile = resolveRealPath(requested);
        if (resolvedFile == null) {
            return false;
        }
        return dirs.stream().anyMatch(d -> {
            Path dir = resolveRealPath(d.toPath());
            return dir != null && (resolvedFile.equals(dir) || resolvedFile.startsWith(dir));
        });
    }

    /**
     * The real path of {@code path}, resolved exactly as the scope checks resolve it, so a path handed to another party
     * names the same file a check approved. Null for a null or blank string, a string the platform cannot represent, or
     * a path that cannot be resolved (a symbolic loop, or a link that cannot be followed).
     */
    public static Path realPathOrNull(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        Path requested = pathOrNull(path);
        return requested == null ? null : resolveRealPath(requested.toAbsolutePath());
    }

    /**
     * True when the session is restricted to its project files. False when the session has no registered scope.
     */
    public boolean restrictsToProjectFiles(String sessionId) {
        SessionScope scope = sessionId == null ? null : sessionScopes.get(sessionId);
        return scope != null && scope.restrictToProjectFiles();
    }

    /**
     * The session's registered project roots as real paths. A root that cannot be resolved is left out. Empty when the
     * session has no registered scope.
     */
    public List<String> projectRoots(String sessionId) {
        SessionScope scope = sessionId == null ? null : sessionScopes.get(sessionId);
        if (scope == null || scope.projectDirs() == null) {
            return List.of();
        }
        List<String> roots = new ArrayList<>();
        for (File dir : scope.projectDirs()) {
            Path real = resolveRealPath(dir.toPath().toAbsolutePath());
            if (real != null) {
                roots.add(real.toString());
            }
        }
        return roots;
    }

    boolean isUnderAnyOpenProject(String filePath) {
        if (filePath == null || filePath.isBlank()) {
            return false;
        }
        Path requested = pathOrNull(filePath);
        if (requested == null) {
            return false;
        }
        Path f = resolveRealPath(requested);
        if (f == null) {
            return false;
        }
        for (Project p : OpenProjects.getDefault().getOpenProjects()) {
            Path d = resolveRealPath(Path.of(p.getProjectDirectory().getPath()));
            if (d != null && (f.equals(d) || f.startsWith(d))) {
                return true;
            }
        }
        return false;
    }

    /**
     * True if {@code filePath} is inside this session's own per-session config directory
     * ({@code ~/.ai-coder/{type}/{sessionId}/}), where the AI keeps its memory and logs. These live outside every open
     * project, so no diff panel can be built for them; they pass straight through to the built-in tool. Scoped to the
     * requesting session, so one session can never write into another session's memory.
     */
    boolean isOwnSessionConfigFile(String sessionId, String filePath) {
        if (sessionId == null || filePath == null || filePath.isBlank()) {
            return false;
        }
        SessionScope scope = sessionScopes.get(sessionId);
        AiTypeEnum aiType = scope == null ? null : scope.aiType();
        if (aiType == null) {
            return false;
        }
        try {
            Path sessionDir = PluginUtil.getPluginConfigDir()
                    .resolve(aiType.key()).resolve(sessionId);
            Path requested = pathOrNull(filePath);
            if (requested == null) {
                return false;
            }
            Path resolvedDir = resolveRealPath(sessionDir);
            Path resolvedFile = resolveRealPath(requested);
            if (resolvedDir == null || resolvedFile == null) {
                return false;
            }
            return resolvedFile.equals(resolvedDir) || resolvedFile.startsWith(resolvedDir);
        }
        catch (IOException e) {
            return false;
        }
    }

    /**
     * May this session access {@code filePath} at all — for a plain read/query/action gate, not a write that needs the
     * diff-panel routing decision. True when either {@link #isFileAllowed} (in project scope) or
     * {@link #isOwnSessionConfigFile} (this session's own memory/logs/tool_results, exempt from restrict-to-project)
     * holds. See {@link McpHookServer#isFileAccessible(String, String)} for the full rationale and routing rules.
     */
    boolean isFileAccessible(String sessionId, String filePath) {
        return isFileAllowed(sessionId, filePath) || isOwnSessionConfigFile(sessionId, filePath);
    }

    /**
     * Resolves this session's own per-session config directory ({@code ~/.ai-coder/{type}/{sessionId}/}), or null when
     * the session type is unknown. The build/test providers park complete build logs there so the session can read them
     * back via {@link #isOwnSessionConfigFile} even under restrict-to-project.
     */
    Path sessionConfigDirOrNull(String sessionId) {
        SessionScope scope = sessionId == null ? null : sessionScopes.get(sessionId);
        AiTypeEnum aiType = scope == null ? null : scope.aiType();
        if (aiType == null) {
            return null;
        }
        try {
            return PluginUtil.getPluginConfigDir().resolve(aiType.key()).resolve(sessionId);
        }
        catch (IOException e) {
            return null;
        }
    }
}
