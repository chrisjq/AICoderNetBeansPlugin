package kiwi.ingenuity.netbeans.plugin.aicoder.serialization;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;
import javax.swing.SwingUtilities;
import kiwi.ingenuity.netbeans.plugin.aicoder.FolderProperty;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginUtil;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.debuglog.BackendDebugLogWriter;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.impl.openaicompatible.keys.SessionSecrets;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.SessionInstructionsDeliveryEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettingsCreator;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tempfile.TempFileRegistry;

/**
 * Manages persistent storage and retrieval of AI session data. Handles JSON serialization of sessions to disk with
 * proper file locking and atomicity guarantees.
 */
public class SessionPersistenceManager {

    /**
     * Logger for this class
     */
    private static final Logger LOG = Logger.getLogger(SessionPersistenceManager.class.getName());
    private static final Set<String> WARNED_AI_TYPES = ConcurrentHashMap.newKeySet();
    /**
     * Shared GSON instance for JSON serialization
     */
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    /**
     * Serializes all instances in this JVM before acquiring the cross-process file lock. FileChannel.lock() throws
     * OverlappingFileLockException if the same JVM holds it twice, so we need intra-JVM serialization independently of
     * per-instance synchronized methods.
     */
    private static final Object JVM_LOCK = new Object();
    private static volatile Function<String, CompletableFuture<Void>> sessionSecretsDeleter = SessionSecrets::deleteAllAsync;

    static void setSessionSecretsDeleterForTest(Function<String, CompletableFuture<Void>> deleter) {
        sessionSecretsDeleter = deleter == null ? SessionSecrets::deleteAllAsync : deleter;
    }

    public static Path defaultBaseDir() {
        return FolderProperty.resolve("aicoder.data.dir", Path.of(System.getProperty("user.home"), ".netbeans", ".aicoder"));
    }

    private static void deleteRecursively(Path root) throws IOException {
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
                       @Override
                       public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                           Files.deleteIfExists(file);
                           return FileVisitResult.CONTINUE;
                       }

                       @Override
                       public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                           Files.deleteIfExists(dir);
                           return FileVisitResult.CONTINUE;
                       }
                   });
    }

    /**
     * Renders a single JSON property for a log line without ever serialising its enclosing object, so a future
     * sensitive field cannot start leaking through error logging. Absent or non-scalar values collapse to a placeholder
     * that names the key instead.
     */
    private static String scalarOrPlaceholder(JsonObject o, String key) {
        if (o.has(key) && o.get(key).isJsonPrimitive()) {
            return o.get(key).getAsString();
        }
        return "<" + key + ":absent-or-non-scalar>";
    }

    /**
     * Base directory for all persisted data
     */
    private final Path baseDir;
    /**
     * File path for the sessions JSON file
     */
    private final Path sessionsFile;

    public SessionPersistenceManager() {
        this(defaultBaseDir());
    }

    public SessionPersistenceManager(Path baseDir) {
        this.baseDir = baseDir;
        this.sessionsFile = baseDir.resolve("sessions.json");
    }

    public Path historyPath(String sessionId) {
        return baseDir.resolve(sessionId).resolve("history.json");
    }

    public synchronized List<AiSession> loadAll() throws IOException {
        return withFileLock(this::loadAllLocked);
    }

    public synchronized void save(AiSession session) throws IOException {
        withFileLock(() -> {
            List<AiSession> all = new ArrayList<>(loadAllLocked());
            all.removeIf(s -> s.id().equals(session.id()));
            all.add(0, session.touched());
            persist(all);
            return null;
        });
    }

    public synchronized void delete(String sessionId) throws IOException {
        AiSession deleted = withFileLock(() -> {
            // Decide sweep eligibility BEFORE loading: a MISSING index proves nothing about
            // orphanhood — the directories under baseDir may be intact histories whose index
            // was lost or deleted separately. Sweeping against the empty loaded list would
            // destroy every one of them on a single unrelated delete(). Skip the sweep in
            // that case; once any save() rebuilds an index, normal sweeping resumes. An index
            // that EXISTS but lists nothing is different: there, "unreferenced" is proven.
            boolean indexExisted = Files.exists(sessionsFile);
            List<AiSession> all = new ArrayList<>(loadAllLocked());
            AiSession match = all.stream().filter(s -> s.id().equals(sessionId)).findFirst().orElse(null);
            all.removeIf(s -> s.id().equals(sessionId));
            persist(all);
            // Sweeping after the sessions index is durably updated makes a crash between
            // persisting sessions.json and removing the deleted session's directory tree
            // self-healing: the next delete collects whatever that crash orphaned, instead of
            // leaving unreferenced conversation directories behind forever (review fix 15).
            if (indexExisted) {
                purgeOrphanHistoryDirsLocked(all);
            }
            else {
                LOG.log(Level.WARNING,
                        "Skipping orphan-history sweep for delete of {0}: {1} did not exist, so "
                        + "unreferenced directories cannot be distinguished from recoverable histories",
                        new Object[]{sessionId, sessionsFile.getFileName()});
            }
            return match;
        });
        // Remove the per-session config dir (~/.ai-coder/{type}/{sessionId}):
        // logs, memory, and any other per-session data an AI impl stored there.
        if (deleted != null) {
            // Close first so a queued append cannot recreate the folder after it is deleted.
            closeBackendDebugLogBeforeConfigDirDelete(deleted.aiType(), sessionId);
            TempFileRegistry.cleanupSession(sessionId);
            PluginUtil.deleteAiSessionConfigDir(deleted.aiType(), sessionId);
            if (deleted.aiType() == AiTypeEnum.OPENAI_COMPATIBLE) {
                sessionSecretsDeleter.apply(sessionId);
            }
        }
    }

    /**
     * Logged at most once: session delete is not supposed to run on the EDT, and waiting here would freeze the UI.
     */
    private static final AtomicBoolean LOGGED_EDT_DEBUG_LOG_SKIP = new AtomicBoolean();

    /**
     * Stops the writer from recreating {@code ~/.ai-coder/{type}/{sessionId}} after that folder is removed. Waits at
     * most two seconds, and only off the EDT.
     */
    private static void closeBackendDebugLogBeforeConfigDirDelete(AiTypeEnum type, String sessionId) {
        if (type == null || sessionId == null || sessionId.isBlank()) {
            return;
        }
        Path sessionDir;
        try {
            sessionDir = PluginUtil.getPluginConfigDir().resolve(type.key()).resolve(sessionId);
        }
        catch (IOException ex) {
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.FINE, "Could not resolve the session folder before closing its backend debug log", ex);
            }
            return;
        }
        CompletableFuture<Void> closed = BackendDebugLogWriter.closeAndDeleteUnder(sessionDir);
        if (SwingUtilities.isEventDispatchThread()) {
            if (PluginSettings.isDebugJson() && LOGGED_EDT_DEBUG_LOG_SKIP.compareAndSet(false, true)) {
                LOG.fine("Not waiting for the backend debug log to close: session delete ran on the EDT");
            }
            return;
        }
        try {
            closed.get(2, TimeUnit.SECONDS);
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        catch (TimeoutException | ExecutionException ex) {
            if (PluginSettings.isDebugJson()) {
                LOG.log(Level.FINE, "Backend debug log did not finish closing before the session folder was deleted", ex);
            }
        }
    }

    /**
     * Deletes every directory directly under {@code baseDir} that no remaining persisted session references. Only
     * directories are considered — sessions.json, sessions.lock and temp files are regular files and are left alone.
     * Runs while holding the JVM-wide and cross-process locks, so the referenced-id set matches exactly what was just
     * persisted.
     */
    private void purgeOrphanHistoryDirsLocked(List<AiSession> keptSessions) throws IOException {
        Set<String> referencedIds = keptSessions.stream()
                .map(AiSession::id)
                .collect(Collectors.toSet());
        List<Path> orphaned;
        try (var dirs = Files.list(baseDir)) {
            orphaned = dirs
                    .filter(Files::isDirectory)
                    .filter(dir -> !referencedIds.contains(dir.getFileName().toString()))
                    .collect(Collectors.toList());
        }
        for (Path dir : orphaned) {
            LOG.log(Level.WARNING, "Removing orphaned session directory {0}: not referenced by {1}",
                    new Object[]{dir, sessionsFile.getFileName()});
            deleteRecursively(dir);
        }
    }

    private <T> T withFileLock(IoAction<T> action) throws IOException {
        synchronized (JVM_LOCK) {
            Files.createDirectories(baseDir);
            Path lockFile = sessionsFile.resolveSibling("sessions.lock");
            try (FileChannel ch = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE); FileLock ignored = ch.lock()) {
                return action.run();
            }
        }
    }

    private List<AiSession> loadAllLocked() throws IOException {
        if (!Files.exists(sessionsFile)) {
            return List.of();
        }
        String json = Files.readString(sessionsFile);
        List<AiSession> result = new ArrayList<>();
        try {
            JsonArray arr = GSON.fromJson(json, JsonArray.class);
            if (arr == null) {
                return List.of();
            }
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject o = el.getAsJsonObject();
                try {
                    String descriptionKey = SessionPersistenceKeyEnum.DESCRIPTION.key();
                    String aiTypeKey = SessionPersistenceKeyEnum.AI_TYPE.key();
                    String idKey = SessionPersistenceKeyEnum.ID.key();
                    String description = o.has(descriptionKey) && !o.get(descriptionKey).isJsonNull()
                                         ? o.get(descriptionKey).getAsString() : null;
                    AiTypeEnum aiType;
                    try {
                        aiType = o.has(aiTypeKey) ? AiTypeEnum.valueOf(o.get(aiTypeKey).getAsString()) : null;
                    }
                    catch (IllegalArgumentException e) {
                        // Log the offending value and key names only — never serialise the whole
                        // entry object into the log (review fix 15).
                        String invalidType = scalarOrPlaceholder(o, aiTypeKey);
                        if (WARNED_AI_TYPES.add(invalidType)) {
                            LOG.log(Level.WARNING, "Invalid aiType value {0} for session id {1}; skipping entry",
                                    new Object[]{invalidType, scalarOrPlaceholder(o, idKey)});
                        }
                        continue;
                    }

                    if (aiType == null) {
                        LOG.log(Level.WARNING, "Missing aiType for session id {0}; skipping entry",
                                scalarOrPlaceholder(o, idKey));
                        continue;
                    }

                    AiSessionSettingsCreator creator = aiType.getSettingsCreator();
                    AiSessionSettings settings = creator.create();
                    String configKey = SessionPersistenceKeyEnum.CONFIG.key();
                    if (o.has(configKey) && o.get(configKey).isJsonObject()) {
                        JsonObject cfgObj = o.getAsJsonObject(configKey);
                        creator.update(settings, cfgObj);
                    }
                    List<String> missingKeys = new ArrayList<>();
                    for (String requiredKey : new String[]{idKey,
                        SessionPersistenceKeyEnum.NAME.key(),
                        SessionPersistenceKeyEnum.CREATED_AT.key(),
                        SessionPersistenceKeyEnum.LAST_USED_AT.key()}) {
                        if (!o.has(requiredKey)) {
                            missingKeys.add(requiredKey);
                        }
                    }
                    if (!missingKeys.isEmpty()) {
                        LOG.log(Level.WARNING, "Session id {0} missing required keys {1}; skipping entry",
                                new Object[]{scalarOrPlaceholder(o, idKey), missingKeys});
                        continue;
                    }
                    Instant createdAt;
                    try {
                        createdAt = Instant.parse(o.get(SessionPersistenceKeyEnum.CREATED_AT.key()).getAsString());
                    }
                    catch (Exception e) {
                        LOG.log(Level.WARNING, "Malformed createdAt for session {0}, using epoch", o.get(idKey).getAsString());
                        createdAt = Instant.EPOCH;
                    }
                    Instant lastUsedAt;
                    try {
                        lastUsedAt = Instant.parse(o.get(SessionPersistenceKeyEnum.LAST_USED_AT.key()).getAsString());
                    }
                    catch (Exception e) {
                        LOG.log(Level.WARNING, "Malformed lastUsedAt for session {0}, using epoch", o.get(idKey).getAsString());
                        lastUsedAt = Instant.EPOCH;
                    }
                    String projectPathKey = SessionPersistenceKeyEnum.PROJECT_PATH.key();
                    AiSession session = new AiSession(
                            o.get(idKey).getAsString(),
                            o.get(SessionPersistenceKeyEnum.NAME.key()).getAsString(),
                            description,
                            aiType,
                            o.has(projectPathKey) ? o.get(projectPathKey).getAsString() : null,
                            settings,
                            createdAt,
                            lastUsedAt);
                    String deliveryKey = SessionPersistenceKeyEnum.SESSION_INSTRUCTIONS_DELIVERY.key();
                    if (o.has(deliveryKey)) {
                        try {
                            session.setSessionInstructionsDelivery(SessionInstructionsDeliveryEnum.valueOf(
                                    o.get(deliveryKey).getAsString()));
                        }
                        catch (IllegalArgumentException e) {
                            LOG.log(Level.WARNING, "Invalid session instruction delivery mode for session {0}; using first-request delivery",
                                    session.id());
                        }
                    }
                    String injectedKey = SessionPersistenceKeyEnum.STARTUP_INSTRUCTIONS_INJECTED.key();
                    if (o.has(injectedKey) && !o.get(injectedKey).isJsonNull()) {
                        session.setStartupInstructionsInjected(o.get(injectedKey).getAsBoolean());
                    }
                    String lastInjectedKey = SessionPersistenceKeyEnum.LAST_INJECTED_INSTRUCTIONS.key();
                    if (o.has(lastInjectedKey) && !o.get(lastInjectedKey).isJsonNull()) {
                        session.setLastInjectedInstructions(o.get(lastInjectedKey).getAsString());
                    }
                    result.add(session);
                }
                catch (Exception e) {
                    LOG.log(Level.WARNING, "Skipping malformed session entry", e);
                }
            }
        }
        catch (JsonSyntaxException e) {
            LOG.log(Level.SEVERE, "sessions.json corrupted — refusing to load; manual recovery required: " + sessionsFile, e);
            throw new IOException("sessions.json corrupted — refusing to load to prevent data loss", e);
        }
        result.sort((a, b) -> b.lastUsedAt().compareTo(a.lastUsedAt()));
        return result;
    }

    private void persist(List<AiSession> sessions) throws IOException {
        JsonArray arr = new JsonArray();
        for (AiSession s : sessions) {
            JsonObject o = new JsonObject();
            o.addProperty(SessionPersistenceKeyEnum.ID.key(), s.id());
            o.addProperty(SessionPersistenceKeyEnum.NAME.key(), s.name());
            if (s.description() != null) {
                o.addProperty(SessionPersistenceKeyEnum.DESCRIPTION.key(), s.description());
            }
            o.addProperty(SessionPersistenceKeyEnum.AI_TYPE.key(), s.aiType().name());
            if (s.projectPath() != null) {
                o.addProperty(SessionPersistenceKeyEnum.PROJECT_PATH.key(), s.projectPath());
            }
            JsonObject cfgObj = new JsonObject();
            AiSessionSettings cfg = s.settings();
            cfg.populateJsonObject(cfgObj);
            o.add(SessionPersistenceKeyEnum.CONFIG.key(), cfgObj);
            o.addProperty(SessionPersistenceKeyEnum.CREATED_AT.key(), s.createdAt().toString());
            o.addProperty(SessionPersistenceKeyEnum.LAST_USED_AT.key(), s.lastUsedAt().toString());
            o.addProperty(SessionPersistenceKeyEnum.SESSION_INSTRUCTIONS_DELIVERY.key(),
                          s.sessionInstructionsDelivery().name());
            o.addProperty(SessionPersistenceKeyEnum.STARTUP_INSTRUCTIONS_INJECTED.key(),
                          s.isStartupInstructionsInjected());
            if (s.lastInjectedInstructions() != null) {
                o.addProperty(SessionPersistenceKeyEnum.LAST_INJECTED_INSTRUCTIONS.key(),
                              s.lastInjectedInstructions());
            }
            arr.add(o);
        }
        byte[] bytes = GSON.toJson(arr).getBytes(StandardCharsets.UTF_8);
        Path tmp = sessionsFile.resolveSibling(sessionsFile.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            try (FileChannel fc = FileChannel.open(tmp, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                fc.write(ByteBuffer.wrap(bytes));
                fc.force(true); // fsync before rename
            }
            try {
                Files.move(tmp, sessionsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            }
            catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, sessionsFile, StandardCopyOption.REPLACE_EXISTING);
            }
            // fsync directory so the rename entry is durable (no-op on some platforms)
            try (FileChannel dirFc = FileChannel.open(baseDir, StandardOpenOption.READ)) {
                dirFc.force(true);
            }
            catch (IOException ignored) {
            }
        }
        finally {
            Files.deleteIfExists(tmp);
        }
    }

    @FunctionalInterface
    private interface IoAction<T> {

        T run() throws IOException;
    }

}
