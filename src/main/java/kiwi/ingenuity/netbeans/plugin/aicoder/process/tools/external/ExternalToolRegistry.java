package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonObject;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.prefs.PreferenceChangeEvent;
import java.util.prefs.PreferenceChangeListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.FeatureEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.PluginSettingsKeyEnum;
import org.openide.filesystems.FileAttributeEvent;
import org.openide.filesystems.FileChangeListener;
import org.openide.filesystems.FileEvent;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileRenameEvent;
import org.openide.filesystems.FileUtil;
import org.openide.modules.ModuleInfo;
import org.openide.modules.Modules;
import org.openide.util.Lookup;
import org.openide.util.LookupEvent;
import org.openide.util.LookupListener;
import org.openide.util.RequestProcessor;

/**
 * Discovers external MCP tool registrations contributed by other NetBeans modules. The registry is inert unless the
 * compile-time feature is on and the global user switch is on: while inert it does not scan the layer and does not load
 * classes. When active it scans {@code AiCoder/McpTools/v1}, validates descriptors and handler identity, and keeps an
 * immutable snapshot.
 */
public final class ExternalToolRegistry {

    private static final Logger LOG = Logger.getLogger(ExternalToolRegistry.class.getName());
    static final String ROOT_PATH = "AiCoder/McpTools/v1";
    private static final String HANDLER_FILE = "handler.instance";
    private static final String INSTANCE_CLASS = "instanceClass";
    private static final String INSTANCE_CREATE = "instanceCreate";
    private static final String METHODVALUE = "methodvalue";
    private static final int REFRESH_DELAY_MS = 100;

    private static final ExternalToolRegistry DEFAULT = new ExternalToolRegistry(
            FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled,
            PluginSettings::isAllowExternalMcpTools,
            () -> FileUtil.getConfigFile(ROOT_PATH),
            Collections::emptySet,
            type -> Modules.getDefault().ownerOf(type),
            ExternalToolRegistry::defaultClassLoader,
            () -> Lookup.getDefault().lookupResult(ModuleInfo.class),
            PluginSettings::addPreferenceChangeListener,
            ExternalToolRegistry::codeSourceLocation,
            PluginSettings::getExternalToolApprovals);

    private final BooleanSupplier featureEnabled;
    private final BooleanSupplier switchEnabled;
    private final Supplier<FileObject> rootSupplier;
    private final Supplier<Set<String>> builtInNamesSupplier;
    private final Function<Class<?>, ModuleInfo> ownerResolver;
    private final Supplier<ClassLoader> loaderSupplier;
    private final Supplier<Lookup.Result<ModuleInfo>> moduleResultSupplier;
    private final Consumer<PreferenceChangeListener> settingsListenerAttacher;
    private final Function<Class<?>, URL> codeSourceResolver;
    private final Supplier<ExternalToolApprovals> approvalsSupplier;
    private final Map<String, JarHashCacheEntry> jarHashCache = new HashMap<>();
    private final ConcurrentHashMap<String, FutureTask<Function<String, String>>> handlerTasks = new ConcurrentHashMap<>();
    private final List<Consumer<ExternalToolSnapshot>> publishListeners = new CopyOnWriteArrayList<>();
    private final ExecutorService handlerExecutor = new ThreadPoolExecutor(0, 4, 60, TimeUnit.SECONDS,
                                                                           new SynchronousQueue<>(), task -> {
                                                                               Thread thread = new Thread(task, "external-tool-constructor");
                                                                               thread.setDaemon(true);
                                                                               return thread;
                                                                           }, new ThreadPoolExecutor.AbortPolicy());
    private final ConcurrentHashMap<String, FutureTask<Function<String, String>>> hungTasks = new ConcurrentHashMap<>();
    volatile long handlerTimeoutMillis = 30_000;
    volatile int retryInitialMillis = 1_000;
    volatile int retryMaxMillis = 60_000;
    private int retryDelayMillis;
    private boolean scanFailureStreak;
    private final boolean allowDirectoryCodeSources;
    volatile Runnable scanHook = () -> {
    };

    private final Object lock = new Object();
    private ExternalToolSnapshot snapshot = ExternalToolSnapshot.empty();
    private boolean settingsListenerAttached;
    private boolean listenersAttached;
    private FileObject listenedRoot;
    private long refreshGeneration;
    private final RequestProcessor refreshProcessor = new RequestProcessor("ExternalToolRegistry", 1);
    private final RequestProcessor.Task refreshTask = refreshProcessor.create(this::refreshSafely);
    private final FileChangeListener fileListener = new RegistryFileChangeListener();
    private final PreferenceChangeListener settingsListener = this::settingsChanged;
    private final LookupListener modulesLookupListener = this::modulesChanged;
    private Lookup.Result<ModuleInfo> moduleResult;
    private final Map<ModuleInfo, PropertyChangeListener> moduleListeners = new HashMap<>();

    public ExternalToolRegistry() {
        this(FeatureEnum.EXTERNAL_MCP_TOOLS::isEnabled,
             PluginSettings::isAllowExternalMcpTools,
             () -> FileUtil.getConfigFile(ROOT_PATH),
             Collections::emptySet,
             type -> Modules.getDefault().ownerOf(type),
             ExternalToolRegistry::defaultClassLoader,
             () -> Lookup.getDefault().lookupResult(ModuleInfo.class),
             PluginSettings::addPreferenceChangeListener,
             ExternalToolRegistry::codeSourceLocation,
             PluginSettings::getExternalToolApprovals);
    }

    ExternalToolRegistry(BooleanSupplier featureEnabled, BooleanSupplier switchEnabled,
                         Supplier<FileObject> rootSupplier, Supplier<Set<String>> builtInNamesSupplier) {
        this(featureEnabled, switchEnabled, rootSupplier, builtInNamesSupplier,
             type -> null,
             ExternalToolRegistry.class::getClassLoader,
             () -> null,
             listener -> {
             },
             ExternalToolRegistry::codeSourceLocation,
             () -> ExternalToolApprovals.EMPTY,
             true);
    }

    ExternalToolRegistry(BooleanSupplier featureEnabled, BooleanSupplier switchEnabled,
                         Supplier<FileObject> rootSupplier, Supplier<Set<String>> builtInNamesSupplier,
                         Function<Class<?>, ModuleInfo> ownerResolver,
                         Supplier<ClassLoader> loaderSupplier,
                         Supplier<Lookup.Result<ModuleInfo>> moduleResultSupplier,
                         Consumer<PreferenceChangeListener> settingsListenerAttacher) {
        this(featureEnabled, switchEnabled, rootSupplier, builtInNamesSupplier, ownerResolver, loaderSupplier,
             moduleResultSupplier, settingsListenerAttacher, ExternalToolRegistry::codeSourceLocation,
             () -> ExternalToolApprovals.EMPTY,
             true);
    }

    ExternalToolRegistry(BooleanSupplier featureEnabled, BooleanSupplier switchEnabled,
                         Supplier<FileObject> rootSupplier, Supplier<Set<String>> builtInNamesSupplier,
                         Function<Class<?>, ModuleInfo> ownerResolver,
                         Supplier<ClassLoader> loaderSupplier,
                         Supplier<Lookup.Result<ModuleInfo>> moduleResultSupplier,
                         Consumer<PreferenceChangeListener> settingsListenerAttacher,
                         Function<Class<?>, URL> codeSourceResolver) {
        this(featureEnabled, switchEnabled, rootSupplier, builtInNamesSupplier, ownerResolver, loaderSupplier,
             moduleResultSupplier, settingsListenerAttacher, codeSourceResolver, () -> ExternalToolApprovals.EMPTY,
             true);
    }

    ExternalToolRegistry(BooleanSupplier featureEnabled, BooleanSupplier switchEnabled,
                         Supplier<FileObject> rootSupplier, Supplier<Set<String>> builtInNamesSupplier,
                         Function<Class<?>, ModuleInfo> ownerResolver,
                         Supplier<ClassLoader> loaderSupplier,
                         Supplier<Lookup.Result<ModuleInfo>> moduleResultSupplier,
                         Consumer<PreferenceChangeListener> settingsListenerAttacher,
                         Function<Class<?>, URL> codeSourceResolver,
                         Supplier<ExternalToolApprovals> approvalsSupplier) {
        this(featureEnabled, switchEnabled, rootSupplier, builtInNamesSupplier, ownerResolver, loaderSupplier,
             moduleResultSupplier, settingsListenerAttacher, codeSourceResolver, approvalsSupplier, false);
    }

    ExternalToolRegistry(BooleanSupplier featureEnabled, BooleanSupplier switchEnabled,
                         Supplier<FileObject> rootSupplier, Supplier<Set<String>> builtInNamesSupplier,
                         Function<Class<?>, ModuleInfo> ownerResolver,
                         Supplier<ClassLoader> loaderSupplier,
                         Supplier<Lookup.Result<ModuleInfo>> moduleResultSupplier,
                         Consumer<PreferenceChangeListener> settingsListenerAttacher,
                         Function<Class<?>, URL> codeSourceResolver,
                         Supplier<ExternalToolApprovals> approvalsSupplier,
                         boolean allowDirectoryCodeSources) {
        this.featureEnabled = Objects.requireNonNull(featureEnabled, "featureEnabled");
        this.switchEnabled = Objects.requireNonNull(switchEnabled, "switchEnabled");
        this.rootSupplier = Objects.requireNonNull(rootSupplier, "rootSupplier");
        this.builtInNamesSupplier = Objects.requireNonNull(builtInNamesSupplier, "builtInNamesSupplier");
        this.ownerResolver = Objects.requireNonNull(ownerResolver, "ownerResolver");
        this.loaderSupplier = Objects.requireNonNull(loaderSupplier, "loaderSupplier");
        this.moduleResultSupplier = moduleResultSupplier;
        this.settingsListenerAttacher = Objects.requireNonNull(settingsListenerAttacher, "settingsListenerAttacher");
        this.codeSourceResolver = Objects.requireNonNull(codeSourceResolver, "codeSourceResolver");
        this.approvalsSupplier = Objects.requireNonNull(approvalsSupplier, "approvalsSupplier");
        this.allowDirectoryCodeSources = allowDirectoryCodeSources;
    }

    public static ExternalToolRegistry getDefault() {
        return DEFAULT;
    }

    /**
     * Starts listening for the global switch when the compile-time feature is enabled. The settings listener is
     * attached permanently because it is cheap and reads nothing from the layer. This method does not scan when the
     * feature is disabled.
     */
    public void start() {
        if (!featureEnabled.getAsBoolean()) {
            return;
        }
        synchronized (lock) {
            if (!settingsListenerAttached) {
                settingsListenerAttacher.accept(settingsListener);
                settingsListenerAttached = true;
            }
        }
        refresh();
    }

    /**
     * Returns the current immutable snapshot.
     */
    public ExternalToolSnapshot snapshot() {
        synchronized (lock) {
            return snapshot;
        }
    }

    /**
     * Returns registrations visible to a session. A registration is visible only when the global feature/switch gates
     * pass, the registration is valid, its module is approved for the current fingerprint, and it is enabled for the
     * session/template.
     */
    public ExternalToolSnapshot forSession(Set<String> enabledRegistrationIds) {
        if (!isActive()) {
            return ExternalToolSnapshot.empty();
        }
        return filterRegistrationsForSession(snapshot(), enabledRegistrationIds);
    }

    ExternalToolSnapshot filterRegistrationsForSession(ExternalToolSnapshot current, Set<String> enabledRegistrationIds) {
        Set<String> enabled = enabledRegistrationIds == null ? Collections.emptySet() : enabledRegistrationIds;
        ExternalToolApprovals approvals = approvalsSupplier.get();
        if (approvals == null) {
            approvals = ExternalToolApprovals.EMPTY;
        }
        return filterRegistrationsForSession(current, approvals, enabled);
    }

    ExternalToolSnapshot filterRegistrationsForSession(ExternalToolSnapshot current, ExternalToolApprovals approvals,
                                                       Set<String> enabledRegistrationIds) {
        List<ExternalModuleSnapshot> modules = new ArrayList<>();
        for (ExternalModuleSnapshot module : current.modules()) {
            List<ExternalRegistrationSnapshot> registrations = new ArrayList<>();
            for (ExternalRegistrationSnapshot registration : module.registrations()) {
                if (registration.valid()
                        && approvals.isApproved(module.codeNameBase(), module.fingerprint())
                        && enabledRegistrationIds.contains(registration.id())) {
                    registrations.add(registration);
                }
            }
            if (!registrations.isEmpty()) {
                modules.add(new ExternalModuleSnapshot(module.codeNameBase(), module.moduleDisplayName(),
                                                       module.specificationVersion(), module.implementationVersion(), module.fingerprint(),
                                                       registrations));
            }
        }
        return new ExternalToolSnapshot(modules);
    }

    public ExternalModuleStatus statusOf(ExternalModuleSnapshot module) {
        if (module == null || module.registrations().isEmpty()) {
            return ExternalModuleStatus.INVALID;
        }
        boolean allInvalid = true;
        for (ExternalRegistrationSnapshot registration : module.registrations()) {
            if (registration.valid()) {
                allInvalid = false;
                break;
            }
        }
        if (allInvalid) {
            return ExternalModuleStatus.INVALID;
        }
        ExternalToolApprovals approvals = approvalsSupplier.get();
        if (approvals == null) {
            approvals = ExternalToolApprovals.EMPTY;
        }
        if (approvals.isApproved(module.codeNameBase(), module.fingerprint())) {
            return ExternalModuleStatus.APPROVED;
        }
        if (approvals.hasApproval(module.codeNameBase())) {
            return ExternalModuleStatus.CHANGED;
        }
        return ExternalModuleStatus.PENDING;
    }

    Function<String, String> handlerFor(ExternalModuleSnapshot module, ExternalRegistrationSnapshot registration) {
        if (module == null || registration == null || !registration.valid() || !isActive()) {
            return null;
        }
        if (statusOf(module) != ExternalModuleStatus.APPROVED) {
            return null;
        }
        String cacheKey = registration.id() + "\u0000" + module.fingerprint();
        FutureTask<Function<String, String>> task = new FutureTask<>(
                () -> createHandler(module, registration));
        FutureTask<Function<String, String>> existing = handlerTasks.putIfAbsent(cacheKey, task);
        if (existing == null) {
            existing = task;
            try {
                handlerExecutor.execute(task);
            }
            catch (RejectedExecutionException e) {
                handlerTasks.remove(cacheKey, task);
                return null;
            }
        }
        if (hungTasks.get(cacheKey) == existing && !existing.isDone()) {
            return null;
        }
        try {
            Function<String, String> handler = existing.get(handlerTimeoutMillis, TimeUnit.MILLISECONDS);
            hungTasks.remove(cacheKey, existing);
            if (handler == null) {
                handlerTasks.remove(cacheKey, existing);
            }
            return handler;
        }
        catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        catch (TimeoutException e) {
            if (handlerTasks.get(cacheKey) == existing) {
                hungTasks.put(cacheKey, existing);
            }
            return null;
        }
        catch (ExecutionException | CancellationException e) {
            handlerTasks.remove(cacheKey, existing);
            hungTasks.remove(cacheKey, existing);
            LOG.log(Level.FINE, "Could not create external tool handler " + registration.handlerClassName(), e);
            return null;
        }
    }

    private Function<String, String> createHandler(ExternalModuleSnapshot module, ExternalRegistrationSnapshot registration) {
        String className = registration.handlerClassName();
        if (className == null || className.isBlank()) {
            return null;
        }
        try {
            ClassLoader loader = loaderSupplier.get();
            if (loader == null) {
                loader = Lookup.getDefault().lookup(ClassLoader.class);
            }
            if (loader == null) {
                loader = Thread.currentThread().getContextClassLoader();
            }
            if (loader == null) {
                loader = ExternalToolRegistry.class.getClassLoader();
            }
            Class<?> rawType = Class.forName(className, false, loader);
            if (!Function.class.isAssignableFrom(rawType)) {
                return null;
            }
            ModuleInfo owner = ownerResolver.apply(rawType);
            if (owner == null || !owner.isEnabled() || !Objects.equals(owner.getCodeNameBase(), module.codeNameBase())) {
                requestRefresh();
                return null;
            }
            URL codeSource = normalizeCodeSource(codeSourceResolver.apply(rawType));
            String currentHash = jarHashForCodeSource(codeSource);
            String recordedHash = registration.jarHash();
            boolean directoryAllowed = allowDirectoryCodeSources && isDirectoryCodeSource(codeSource)
                    && (recordedHash == null || recordedHash.isBlank()) && (currentHash == null || currentHash.isBlank());
            if (!directoryAllowed) {
                if (recordedHash == null || recordedHash.isBlank() || currentHash == null || currentHash.isBlank() || !recordedHash.equals(currentHash)) {
                    requestRefresh();
                    return null;
                }
            }
            Object instance = rawType.getDeclaredConstructor().newInstance();
            @SuppressWarnings("unchecked")
            Function<String, String> handler = (Function<String, String>) instance;
            return handler;
        }
        catch (Throwable t) {
            LOG.log(Level.FINE, "Could not create external tool handler " + className, t);
            return null;
        }
    }

    /**
     * Refreshes the snapshot from the layer when active. While inactive the registry stays empty and touches nothing.
     */
    public void addPublishListener(Consumer<ExternalToolSnapshot> listener) {
        publishListeners.add(Objects.requireNonNull(listener, "listener"));
    }

    private void publishLocked(ExternalToolSnapshot next) {
        scanFailureStreak = false;
        retryDelayMillis = 0;
        snapshot = next;
        for (Consumer<ExternalToolSnapshot> listener : publishListeners) {
            try {
                listener.accept(next);
            }
            catch (RuntimeException e) {
                LOG.log(Level.WARNING, "External tool snapshot listener failed", e);
            }
        }
    }

    public void refresh() {
        final long generation;
        synchronized (lock) {
            boolean active = isActiveLocked();
            syncListenersLocked(active);
            if (!active) {
                refreshGeneration++;
                handlerTasks.clear();
                hungTasks.clear();
                publishLocked(ExternalToolSnapshot.empty());
                return;
            }
            generation = ++refreshGeneration;
        }
        ExternalToolSnapshot scanned;
        try {
            scanned = scan();
        }
        catch (RuntimeException e) {
            synchronized (lock) {
                if (generation != refreshGeneration) {
                    return;
                }
                if (!scanFailureStreak) {
                    LOG.log(Level.WARNING, "External MCP tool registry scan failed", e);
                    scanFailureStreak = true;
                    retryDelayMillis = Math.max(1, retryInitialMillis);
                }
                else {
                    LOG.log(Level.WARNING, "External MCP tool registry scan failed: {0}", e.toString());
                    retryDelayMillis = (int) Math.min((long) retryMaxMillis, (long) retryDelayMillis * 2);
                }
                refreshTask.schedule(retryDelayMillis);
            }
            return;
        }
        synchronized (lock) {
            if (generation != refreshGeneration) {
                return;
            }
            if (!isActiveLocked()) {
                handlerTasks.clear();
                hungTasks.clear();
                detachListenersLocked();
                publishLocked(ExternalToolSnapshot.empty());
                return;
            }
            evictStaleHandlerTasksLocked(scanned);
            attachListenersLocked();
            publishLocked(scanned);
        }
    }

    private void evictStaleHandlerTasksLocked(ExternalToolSnapshot scanned) {
        Set<String> validKeys = new HashSet<>();
        if (scanned != null) {
            for (ExternalModuleSnapshot module : scanned.modules()) {
                for (ExternalRegistrationSnapshot registration : module.registrations()) {
                    if (registration != null && registration.valid()) {
                        validKeys.add(registration.id() + "\u0000" + module.fingerprint());
                    }
                }
            }
        }
        handlerTasks.keySet().retainAll(validKeys);
        hungTasks.keySet().retainAll(validKeys);
    }

    /**
     * Scans the configured layer root and returns a snapshot. This method performs I/O and class lookup but does not
     * instantiate handlers.
     */
    ExternalToolSnapshot scan() {
        FileObject root = rootSupplier.get();
        if (root == null || !root.isFolder()) {
            return ExternalToolSnapshot.empty();
        }
        scanHook.run();

        Set<String> builtInNames = normalizeNames(builtInNamesSupplier.get());
        List<RegistrationCandidate> candidates = new ArrayList<>();
        for (FileObject child : root.getChildren()) {
            if (child.isFolder()) {
                try {
                    candidates.add(readRegistration(child));
                }
                catch (Throwable t) {
                    LOG.log(Level.WARNING, "Could not scan external MCP registration " + child.getName(), t);
                    candidates.add(RegistrationCandidate.invalid(child.getName(), child.getName(),
                                                                 "registration " + child.getName() + " could not be scanned: " + t.getClass().getName()));
                }
            }
        }

        markIdCollisions(candidates);
        markBuiltInClashes(candidates, builtInNames);

        Map<String, ModuleAccumulator> modules = new LinkedHashMap<>();
        for (RegistrationCandidate candidate : candidates) {
            ModuleKey key = candidate.moduleKey();
            ModuleAccumulator module = modules.get(key.codeNameBase());
            if (module == null) {
                module = new ModuleAccumulator(key);
                modules.put(key.codeNameBase(), module);
            }
            module.registrations.add(candidate);
        }

        List<ExternalModuleSnapshot> moduleSnapshots = new ArrayList<>();
        for (ModuleAccumulator module : modules.values()) {
            module.registrations.sort(Comparator.comparing(RegistrationCandidate::id)
                    .thenComparing(RegistrationCandidate::folderName));
            List<ExternalRegistrationSnapshot> registrations = new ArrayList<>();
            List<JsonObject> rawDescriptors = new ArrayList<>();
            String jarHash = jarHashForModule(module.registrations);
            for (RegistrationCandidate candidate : module.registrations) {
                registrations.add(candidate.toSnapshot());
                if (candidate.rawDescriptor != null) {
                    rawDescriptors.add(candidate.rawDescriptor);
                }
            }
            String fingerprint = ExternalToolFingerprint.moduleFingerprint(module.key.codeNameBase(),
                                                                           module.key.specificationVersion(), module.key.implementationVersion(),
                                                                           jarHash, rawDescriptors);
            moduleSnapshots.add(new ExternalModuleSnapshot(module.key.codeNameBase(), module.key.displayName(),
                                                           module.key.specificationVersion(), module.key.implementationVersion(), fingerprint, registrations));
        }
        moduleSnapshots.sort(Comparator.comparing(ExternalModuleSnapshot::codeNameBase));
        return new ExternalToolSnapshot(moduleSnapshots);
    }

    boolean isActive() {
        synchronized (lock) {
            return isActiveLocked();
        }
    }

    private boolean isActiveLocked() {
        return featureEnabled.getAsBoolean() && switchEnabled.getAsBoolean();
    }

    private void settingsChanged(PreferenceChangeEvent event) {
        if (event == null || event.getKey() == null
                || PluginSettingsKeyEnum.ALLOW_EXTERNAL_MCP_TOOLS.key().equals(event.getKey())) {
            requestRefresh();
        }
    }

    void fireSettingsChangedForTests() {
        settingsChanged(null);
    }

    void awaitRefreshForTests() {
        refreshTask.waitFinished();
    }

    void handleModuleLookupChangeForTests() {
        synchronized (lock) {
            if (!listenersAttached) {
                return;
            }
            syncModuleListenersLocked();
        }
        requestRefresh();
    }

    private void modulesChanged(LookupEvent event) {
        handleModuleLookupChangeForTests();
    }

    private void moduleEnabledChanged(PropertyChangeEvent event) {
        if (event == null || ModuleInfo.PROP_ENABLED.equals(event.getPropertyName())) {
            requestRefresh();
        }
    }

    public void requestRefresh() {
        refreshTask.schedule(REFRESH_DELAY_MS);
    }

    private void refreshSafely() {
        try {
            refresh();
        }
        catch (RuntimeException e) {
            LOG.log(Level.WARNING, "External MCP tool registry refresh failed", e);
        }
    }

    private void syncListenersLocked(boolean active) {
        if (!active) {
            detachListenersLocked();
        }
    }

    private void attachListenersLocked() {
        FileObject root = rootSupplier.get();
        if (root != null && !root.equals(listenedRoot)) {
            removeRecursiveListener(listenedRoot, fileListener);
            addRecursiveListener(root, fileListener);
            listenedRoot = root;
        }
        else if (root != null && listenedRoot == null) {
            addRecursiveListener(root, fileListener);
            listenedRoot = root;
        }

        if (moduleResult == null && moduleResultSupplier != null) {
            moduleResult = moduleResultSupplier.get();
            if (moduleResult != null) {
                moduleResult.addLookupListener(modulesLookupListener);
            }
        }
        syncModuleListenersLocked();
        listenersAttached = true;
    }

    private void detachListenersLocked() {
        removeRecursiveListener(listenedRoot, fileListener);
        listenedRoot = null;
        if (moduleResult != null) {
            moduleResult.removeLookupListener(modulesLookupListener);
            moduleResult = null;
        }
        for (Map.Entry<ModuleInfo, PropertyChangeListener> entry : moduleListeners.entrySet()) {
            entry.getKey().removePropertyChangeListener(entry.getValue());
        }
        moduleListeners.clear();
        listenersAttached = false;
    }

    private static void addRecursiveListener(FileObject root, FileChangeListener listener) {
        if (root == null) {
            return;
        }
        root.addFileChangeListener(listener);
        for (FileObject child : root.getChildren()) {
            if (child.isFolder()) {
                addRecursiveListener(child, listener);
            }
        }
    }

    private static void removeRecursiveListener(FileObject root, FileChangeListener listener) {
        if (root == null) {
            return;
        }
        root.removeFileChangeListener(listener);
        for (FileObject child : root.getChildren()) {
            if (child.isFolder()) {
                removeRecursiveListener(child, listener);
            }
        }
    }

    private void syncModuleListenersLocked() {
        if (moduleResult == null) {
            return;
        }
        Set<ModuleInfo> current = new HashSet<>(moduleResult.allInstances());
        for (ModuleInfo module : current) {
            if (moduleListeners.containsKey(module)) {
                continue;
            }
            PropertyChangeListener listener = this::moduleEnabledChanged;
            module.addPropertyChangeListener(listener);
            moduleListeners.put(module, listener);
        }
        List<ModuleInfo> removed = new ArrayList<>();
        for (ModuleInfo module : moduleListeners.keySet()) {
            if (!current.contains(module)) {
                removed.add(module);
            }
        }
        for (ModuleInfo module : removed) {
            PropertyChangeListener listener = moduleListeners.remove(module);
            if (listener != null) {
                module.removePropertyChangeListener(listener);
            }
        }
    }

    private RegistrationCandidate readRegistration(FileObject folder) {
        String folderName = folder.getName();

        FileObject handlerFile = folder.getFileObject(HANDLER_FILE);
        if (handlerFile == null || handlerFile.isFolder()) {
            return RegistrationCandidate.invalid(folderName, folderName,
                                                 "registration " + folderName + " is missing " + HANDLER_FILE);
        }
        if (isDiskBacked(handlerFile)) {
            return RegistrationCandidate.invalid(folderName, folderName, "ignored: disk-backed entry");
        }
        if (handlerFile.getAttribute(INSTANCE_CREATE) != null) {
            return RegistrationCandidate.invalid(folderName, folderName,
                                                 "registration " + folderName + " must not use instanceCreate");
        }
        if (handlerFile.getAttribute(METHODVALUE) != null) {
            return RegistrationCandidate.invalid(folderName, folderName,
                                                 "registration " + folderName + " must not use methodvalue");
        }

        Object instanceClass = handlerFile.getAttribute(INSTANCE_CLASS);
        if (!(instanceClass instanceof String) || ((String) instanceClass).trim().isEmpty()) {
            return RegistrationCandidate.invalid(folderName, folderName,
                                                 "registration " + folderName + " handler.instance must declare instanceClass");
        }
        String handlerClassName = ((String) instanceClass).trim();

        HandlerIdentity identity = resolveHandler(handlerClassName);
        if (identity.error() != null) {
            return RegistrationCandidate.invalid(folderName, folderName, null, null, handlerClassName,
                                                 identity.moduleKey(), identity.error());
        }

        String descriptorResourcePath = handlerClassName.replace('.', '/') + ".tools.json";
        DescriptorLoadResult descriptorLoad = readDescriptor(identity.handlerClass(), descriptorResourcePath);
        if (descriptorLoad.error() != null) {
            return RegistrationCandidate.invalid(folderName, folderName, null, null, handlerClassName,
                                                 identity.moduleKey(), descriptorLoad.error());
        }

        ExternalToolDescriptorParser.ParseResult parseResult = ExternalToolDescriptorParser.parse(descriptorLoad.json(), folderName);
        String id = parseResult.descriptorOrNull() == null ? folderName : parseResult.descriptorOrNull().id();
        if (!parseResult.isValid()) {
            return RegistrationCandidate.invalid(folderName, id, parseResult.rawJson(),
                                                 parseResult.descriptorOrNull(), handlerClassName, identity.moduleKey(),
                                                 firstError(parseResult.errors(), folderName));
        }

        return RegistrationCandidate.valid(folderName, parseResult.rawJson(), parseResult.descriptorOrNull(),
                                           handlerClassName, identity.moduleKey(), descriptorLoad.jarHash());
    }

    private DescriptorLoadResult readDescriptor(Class<?> handlerClass, String descriptorResourcePath) {
        URL codeSourceLocation = normalizeCodeSource(codeSourceResolver.apply(handlerClass));
        if (codeSourceLocation == null) {
            return DescriptorLoadResult.error("the handler must be in a jar");
        }

        URL resourceUrl = handlerClass.getResource("/" + descriptorResourcePath);
        if (resourceUrl == null) {
            ClassLoader loader = handlerClass.getClassLoader();
            if (loader != null) {
                resourceUrl = loader.getResource(descriptorResourcePath);
            }
        }
        if (resourceUrl == null) {
            return DescriptorLoadResult.error("descriptor " + descriptorResourcePath + " not found next to the handler class");
        }
        if (!isResourceInCodeSource(resourceUrl, codeSourceLocation, descriptorResourcePath)) {
            return DescriptorLoadResult.error("descriptor is not in the handler's jar");
        }
        String jarHash = jarHashForCodeSource(codeSourceLocation);
        if (jarHash.isEmpty()) {
            if (allowDirectoryCodeSources && isDirectoryCodeSource(codeSourceLocation)) {
                jarHash = "";
            }
            else {
                return DescriptorLoadResult.error("the handler must be in a jar");
            }
        }

        String json;
        try (InputStream in = resourceUrl.openStream()) {
            json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e) {
            return DescriptorLoadResult.error("descriptor " + descriptorResourcePath + " could not be read: " + e.getMessage());
        }
        return DescriptorLoadResult.ok(json, jarHash);
    }

    private static URL normalizeCodeSource(URL location) {
        if (location == null) {
            return null;
        }
        try {
            URI uri = location.toURI();
            String part = uri.getRawSchemeSpecificPart();
            if ("jar".equalsIgnoreCase(uri.getScheme()) && part.endsWith("!/")
                    && part.indexOf("!/") == part.length() - 2 && uri.getRawFragment() == null) {
                return URI.create(part.substring(0, part.length() - 2)).toURL();
            }
            return location;
        }
        catch (IOException | URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean isDirectoryCodeSource(URL codeSourceLocation) {
        try {
            Path path = toLocalPath(codeSourceLocation.toURI());
            return path != null && Files.isDirectory(path);
        }
        catch (RuntimeException | URISyntaxException e) {
            return false;
        }
    }

    private static boolean isResourceInCodeSource(URL resourceUrl, URL codeSourceLocation, String descriptorResourcePath) {
        try {
            URI codeSourceUri = codeSourceLocation.toURI();
            URI resourceUri = resourceUrl.toURI();
            Path codeSourcePath = toLocalPath(codeSourceUri);
            if (codeSourcePath == null) {
                return false;
            }
            if (isJarPath(codeSourcePath)) {
                if (!"jar".equalsIgnoreCase(resourceUri.getScheme())) {
                    return false;
                }
                String schemePart = resourceUri.getSchemeSpecificPart();
                int separator = schemePart.indexOf("!/");
                if (separator < 0) {
                    return false;
                }
                URI jarUri = URI.create(schemePart.substring(0, separator));
                Path jarPath = toLocalPath(jarUri);
                if (jarPath == null) {
                    return false;
                }
                String entry = schemePart.substring(separator + 2);
                return normalizePath(jarPath).equals(normalizePath(codeSourcePath))
                        && entry.equals(descriptorResourcePath);
            }
            if (Files.isDirectory(codeSourcePath)) {
                if (!"file".equalsIgnoreCase(resourceUri.getScheme())) {
                    return false;
                }
                Path resourcePath = Paths.get(resourceUri).toAbsolutePath().normalize();
                Path root = codeSourcePath.toAbsolutePath().normalize();
                Path expected = root.resolve(descriptorResourcePath).normalize();
                return resourcePath.equals(expected) && resourcePath.startsWith(root);
            }
            return false;
        }
        catch (RuntimeException | URISyntaxException e) {
            return false;
        }
    }

    private static Path toLocalPath(URI uri) {
        if (!"file".equalsIgnoreCase(uri.getScheme())) {
            return null;
        }
        try {
            return Paths.get(uri).toAbsolutePath().normalize();
        }
        catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isJarPath(Path path) {
        return Files.isRegularFile(path) && path.getFileName() != null
                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar");
    }

    private static Path normalizePath(Path path) {
        return path.toAbsolutePath().normalize();
    }

    String jarHashForCodeSource(URL codeSourceLocation) {
        try {
            Path path = toLocalPath(codeSourceLocation.toURI());
            if (path == null || !isJarPath(path)) {
                return "";
            }
            long size = Files.size(path);
            long lastModified = Files.getLastModifiedTime(path).toMillis();
            String key = normalizePath(path).toString();
            synchronized (jarHashCache) {
                JarHashCacheEntry cached = jarHashCache.get(key);
                if (cached != null && cached.size() == size && cached.lastModified() == lastModified) {
                    return cached.hash();
                }
                String hash = sha256Hex(path);
                jarHashCache.put(key, new JarHashCacheEntry(size, lastModified, hash));
                return hash;
            }
        }
        catch (IOException | URISyntaxException | RuntimeException e) {
            LOG.log(Level.FINE, "Could not hash external MCP handler jar", e);
            return "";
        }
    }

    static String sha256Hex(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(path)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    digest.update(buffer, 0, read);
                }
            }
            byte[] bytes = digest.digest();
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >> 4) & 0xf, 16));
                sb.append(Character.forDigit(b & 0xf, 16));
            }
            return sb.toString();
        }
        catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is not available", e);
        }
    }

    private static String jarHashForModule(List<RegistrationCandidate> candidates) {
        Set<String> hashes = new HashSet<>();
        boolean hasResolvedSource = false;
        for (RegistrationCandidate candidate : candidates) {
            if (candidate.handlerClassName == null) {
                continue;
            }
            hasResolvedSource = true;
            if (candidate.jarHash != null && !candidate.jarHash.isEmpty()) {
                hashes.add(candidate.jarHash);
            }
        }
        if (hashes.isEmpty()) {
            return "";
        }
        if (hashes.size() == 1) {
            return hashes.iterator().next();
        }
        String joined = String.join(",", hashes.stream().sorted().toList());
        for (RegistrationCandidate candidate : candidates) {
            if (candidate.handlerClassName != null) {
                candidate.markInvalid("registrations of one module must come from one jar");
            }
        }
        if (!hasResolvedSource) {
            return "";
        }
        return joined;
    }

    private HandlerIdentity resolveHandler(String handlerClassName) {
        ClassLoader loader = loaderSupplier.get();
        if (loader == null) {
            loader = ExternalToolRegistry.class.getClassLoader();
        }
        Class<?> handlerClass;
        try {
            handlerClass = Class.forName(handlerClassName, false, loader);
        }
        catch (Throwable t) {
            return HandlerIdentity.error("handler class " + handlerClassName + " could not be loaded: " + t.getMessage());
        }
        if (!Function.class.isAssignableFrom(handlerClass)) {
            return HandlerIdentity.error("handler class " + handlerClassName + " must implement java.util.function.Function");
        }
        ModuleInfo owner = ownerResolver.apply(handlerClass);
        if (owner == null) {
            return HandlerIdentity.error("handler class " + handlerClassName + " is not owned by an enabled NetBeans module");
        }
        if (!owner.isEnabled()) {
            return HandlerIdentity.error("module " + owner.getCodeNameBase() + " is disabled");
        }
        ModuleKey key = new ModuleKey(owner.getCodeNameBase(), owner.getDisplayName(),
                                      valueOrEmpty(owner.getSpecificationVersion()), valueOrEmpty(owner.getImplementationVersion()));
        return HandlerIdentity.ok(key, handlerClass);
    }

    private static URL codeSourceLocation(Class<?> type) {
        if (type == null || type.getProtectionDomain() == null || type.getProtectionDomain().getCodeSource() == null) {
            return null;
        }
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    private static ClassLoader defaultClassLoader() {
        ClassLoader loader = Lookup.getDefault().lookup(ClassLoader.class);
        if (loader == null) {
            loader = Thread.currentThread().getContextClassLoader();
        }
        if (loader == null) {
            loader = ExternalToolRegistry.class.getClassLoader();
        }
        return loader;
    }

    private static void markIdCollisions(List<RegistrationCandidate> candidates) {
        Map<String, List<RegistrationCandidate>> byId = new LinkedHashMap<>();
        for (RegistrationCandidate candidate : candidates) {
            byId.computeIfAbsent(candidate.id().toLowerCase(Locale.ROOT), key -> new ArrayList<>()).add(candidate);
        }
        for (Map.Entry<String, List<RegistrationCandidate>> entry : byId.entrySet()) {
            List<RegistrationCandidate> group = entry.getValue();
            if (group.size() < 2) {
                continue;
            }
            String ids = joinIds(group);
            for (RegistrationCandidate candidate : group) {
                candidate.markInvalid("registration id " + candidate.id() + " collides with another registration (" + ids + ")");
            }
        }
    }

    private static void markBuiltInClashes(List<RegistrationCandidate> candidates, Set<String> builtInNames) {
        if (builtInNames.isEmpty()) {
            return;
        }
        Map<String, List<RegistrationCandidate>> byWire = new LinkedHashMap<>();
        for (RegistrationCandidate candidate : candidates) {
            ExternalToolDescriptor descriptor = candidate.descriptor;
            if (descriptor == null) {
                continue;
            }
            for (ExternalToolSpec spec : descriptor.tools()) {
                String wire = descriptor.id() + "_" + spec.name();
                String normalized = wire.toLowerCase(Locale.ROOT);
                if (builtInNames.contains(normalized)) {
                    byWire.computeIfAbsent(normalized, key -> new ArrayList<>()).add(candidate);
                }
            }
        }
        for (Map.Entry<String, List<RegistrationCandidate>> entry : byWire.entrySet()) {
            List<RegistrationCandidate> group = entry.getValue();
            String wire = entry.getKey();
            for (RegistrationCandidate candidate : group) {
                candidate.markInvalid("registration " + candidate.id()
                        + " defines a wire name that clashes with a built-in tool (" + wire + ")");
            }
        }
    }

    private static Set<String> normalizeNames(Set<String> names) {
        if (names == null || names.isEmpty()) {
            return Collections.emptySet();
        }
        Set<String> normalized = new HashSet<>();
        for (String name : names) {
            if (name != null && !name.isBlank()) {
                normalized.add(name.toLowerCase(Locale.ROOT));
            }
        }
        return normalized;
    }

    private static String joinIds(List<RegistrationCandidate> group) {
        List<String> ids = new ArrayList<>();
        for (RegistrationCandidate candidate : group) {
            ids.add(candidate.id());
        }
        return String.join(", ", ids);
    }

    private static String firstError(List<String> errors, String folderName) {
        if (errors == null || errors.isEmpty()) {
            return "registration " + folderName + " is invalid";
        }
        return errors.get(0);
    }

    private static boolean isDiskBacked(FileObject fileObject) {
        return FileUtil.toFile(fileObject) != null;
    }

    private static String valueOrEmpty(Object value) {
        if (value == null) {
            return "";
        }
        String text = String.valueOf(value).trim();
        return text;
    }

    private final class RegistryFileChangeListener implements FileChangeListener {

        @Override
        public void fileFolderCreated(FileEvent fe) {
            synchronized (lock) {
                if (listenersAttached && fe.getFile().isFolder()) {
                    addRecursiveListener(fe.getFile(), fileListener);
                }
            }
            requestRefresh();
        }

        @Override
        public void fileDataCreated(FileEvent fe) {
            requestRefresh();
        }

        @Override
        public void fileChanged(FileEvent fe) {
            requestRefresh();
        }

        @Override
        public void fileDeleted(FileEvent fe) {
            requestRefresh();
        }

        @Override
        public void fileRenamed(FileRenameEvent fe) {
            requestRefresh();
        }

        @Override
        public void fileAttributeChanged(FileAttributeEvent fe) {
            requestRefresh();
        }
    }

    private record ModuleKey(String codeNameBase, String displayName, String specificationVersion,
                             String implementationVersion) {

        private ModuleKey {
            codeNameBase = codeNameBase == null || codeNameBase.isBlank() ? "<unknown-module>" : codeNameBase;
            displayName = displayName == null || displayName.isBlank() ? codeNameBase : displayName;
            specificationVersion = specificationVersion == null ? "" : specificationVersion;
            implementationVersion = implementationVersion == null ? "" : implementationVersion;
        }
    }

    private record HandlerIdentity(ModuleKey moduleKey, Class<?> handlerClass, String error) {

        static HandlerIdentity ok(ModuleKey moduleKey, Class<?> handlerClass) {
            return new HandlerIdentity(moduleKey, handlerClass, null);
        }

        static HandlerIdentity error(String error) {
            return new HandlerIdentity(new ModuleKey("<unknown-module>", "<unknown-module>", "", ""), null, error);
        }
    }

    private record DescriptorLoadResult(String json, String jarHash, String error) {

        static DescriptorLoadResult ok(String json, String jarHash) {
            return new DescriptorLoadResult(json, jarHash, null);
        }

        static DescriptorLoadResult error(String error) {
            return new DescriptorLoadResult(null, "", error);
        }
    }

    private record JarHashCacheEntry(long size, long lastModified, String hash) {

    }

    private static final class ModuleAccumulator {

        private final ModuleKey key;
        private final List<RegistrationCandidate> registrations = new ArrayList<>();

        private ModuleAccumulator(ModuleKey key) {
            this.key = key;
        }
    }

    private static final class RegistrationCandidate {

        private final String folderName;
        private final String id;
        private final JsonObject rawDescriptor;
        private final ExternalToolDescriptor descriptor;
        private final String handlerClassName;
        private final ModuleKey moduleKey;
        private final String jarHash;
        private boolean valid;
        private String invalidReason;

        private RegistrationCandidate(String folderName, String id, JsonObject rawDescriptor,
                                      ExternalToolDescriptor descriptor, String handlerClassName,
                                      ModuleKey moduleKey, String jarHash, boolean valid, String invalidReason) {
            this.folderName = folderName;
            this.id = id;
            this.rawDescriptor = rawDescriptor;
            this.descriptor = descriptor;
            this.handlerClassName = handlerClassName;
            this.moduleKey = moduleKey;
            this.jarHash = jarHash == null ? "" : jarHash;
            this.valid = valid;
            this.invalidReason = invalidReason;
        }

        static RegistrationCandidate valid(String folderName, JsonObject rawDescriptor,
                                           ExternalToolDescriptor descriptor, String handlerClassName,
                                           ModuleKey moduleKey, String jarHash) {
            return new RegistrationCandidate(folderName, descriptor.id(), rawDescriptor, descriptor, handlerClassName,
                                             moduleKey, jarHash, true, null);
        }

        static RegistrationCandidate invalid(String folderName, String id, String reason) {
            return invalid(folderName, id, null, null, null, new ModuleKey("<invalid>", "<invalid>", "", ""), reason);
        }

        static RegistrationCandidate invalid(String folderName, String id, JsonObject rawDescriptor,
                                             ExternalToolDescriptor descriptor, String handlerClassName,
                                             ModuleKey moduleKey, String reason) {
            ModuleKey safeModule = moduleKey == null ? new ModuleKey("<invalid>", "<invalid>", "", "") : moduleKey;
            return new RegistrationCandidate(folderName, id, rawDescriptor, descriptor, handlerClassName, safeModule,
                                             "", false, reason);
        }

        String folderName() {
            return folderName;
        }

        String id() {
            return id;
        }

        ModuleKey moduleKey() {
            return moduleKey;
        }

        void markInvalid(String reason) {
            this.valid = false;
            this.invalidReason = reason;
        }

        ExternalRegistrationSnapshot toSnapshot() {
            String displayName = descriptor == null ? id : descriptor.displayName();
            String description = descriptor == null ? "" : descriptor.description();
            return new ExternalRegistrationSnapshot(id, folderName, displayName, description, handlerClassName,
                                                    descriptor, valid, invalidReason, jarHash);
        }
    }

    public record ExternalToolSnapshot(List<ExternalModuleSnapshot> modules) {

        public ExternalToolSnapshot {
            modules = List.copyOf(modules);
        }

        public static ExternalToolSnapshot empty() {
            return new ExternalToolSnapshot(List.of());
        }
    }

    public record ExternalModuleSnapshot(String codeNameBase, String moduleDisplayName, String specificationVersion,
                                         String implementationVersion, String fingerprint,
                                         List<ExternalRegistrationSnapshot> registrations) {

        public ExternalModuleSnapshot {
            codeNameBase = codeNameBase == null ? "" : codeNameBase;
            moduleDisplayName = moduleDisplayName == null ? "" : moduleDisplayName;
            specificationVersion = specificationVersion == null ? "" : specificationVersion;
            implementationVersion = implementationVersion == null ? "" : implementationVersion;
            fingerprint = fingerprint == null ? "" : fingerprint;
            registrations = List.copyOf(registrations);
        }
    }

    public record ExternalRegistrationSnapshot(String id, String folderName, String displayName, String description,
                                               String handlerClassName, ExternalToolDescriptor descriptor,
                                               boolean valid, String invalidReason, String jarHash) {

        public ExternalRegistrationSnapshot {
            id = id == null ? "" : id;
            folderName = folderName == null ? "" : folderName;
            displayName = displayName == null ? "" : displayName;
            description = description == null ? "" : description;
            invalidReason = invalidReason == null ? "" : invalidReason;
            jarHash = jarHash == null ? "" : jarHash;
        }

        public ExternalRegistrationSnapshot(String id, String folderName, String displayName, String description,
                                            String handlerClassName, ExternalToolDescriptor descriptor,
                                            boolean valid, String invalidReason) {
            this(id, folderName, displayName, description, handlerClassName, descriptor, valid, invalidReason, "");
        }
    }

    public enum ExternalModuleStatus {
        INVALID,
        APPROVED,
        CHANGED,
        PENDING
    }
}
