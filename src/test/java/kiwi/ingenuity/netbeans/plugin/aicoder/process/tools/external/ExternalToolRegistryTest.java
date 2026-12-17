package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.prefs.PreferenceChangeListener;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.filesystems.LocalFileSystem;
import org.openide.modules.Dependency;
import org.openide.modules.ModuleInfo;
import org.openide.modules.SpecificationVersion;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

class ExternalToolRegistryTest {

    @TempDir
    Path tempDir;

    @Test
    void inactiveWhenSwitchOffDoesNotScan() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, false, root, Collections.emptySet());
        registry.refresh();

        assertTrue(registry.snapshot().modules().isEmpty());
        assertTrue(registry.forSession(Set.of("notes")).modules().isEmpty());
    }

    @Test
    void startListensAndSwitchOnActivatesScan() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);

        boolean[] switchOn = new boolean[]{false};
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, () -> switchOn[0], () -> root, Collections::emptySet,
                                                                 type -> new FakeModuleInfo(),
                                                                 ExternalToolRegistryTest.class::getClassLoader,
                                                                 () -> null,
                                                                 listener -> {
                                                                 },
                                                                 ExternalToolRegistryTest::codeSourceLocation);

        registry.start();
        assertTrue(registry.snapshot().modules().isEmpty());

        switchOn[0] = true;
        registry.fireSettingsChangedForTests();
        registry.awaitRefreshForTests();

        ExternalToolRegistry.ExternalToolSnapshot snapshot = registry.snapshot();
        assertEquals(1, snapshot.modules().size());
        assertTrue(snapshot.modules().get(0).registrations().get(0).valid());
    }

    @Test
    void validRegistrationIsGroupedUnderModule() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        writeRegistration(root, "more", MoreHandler.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalToolSnapshot snapshot = registry.snapshot();
        assertEquals(1, snapshot.modules().size());
        ExternalToolRegistry.ExternalModuleSnapshot module = snapshot.modules().get(0);
        assertEquals(2, module.registrations().size());
        assertTrue(module.registrations().stream().allMatch(ExternalToolRegistry.ExternalRegistrationSnapshot::valid));
    }

    @Test
    void idMustEqualFolderName() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        writeRegistration(root, "other", BadIdHandler.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalModuleSnapshot module = registry.snapshot().modules().get(0);
        assertEquals(2, module.registrations().size());
        ExternalToolRegistry.ExternalRegistrationSnapshot other = module.registrations().stream()
                .filter(registration -> "other".equals(registration.folderName()))
                .findFirst()
                .orElseThrow();
        ExternalToolRegistry.ExternalRegistrationSnapshot notes = module.registrations().stream()
                .filter(registration -> "notes".equals(registration.folderName()))
                .findFirst()
                .orElseThrow();
        assertFalse(other.valid());
        assertTrue(other.invalidReason().contains("folder name"));
        assertTrue(notes.valid());
    }

    @Test
    void builtInNameClashIsInvalid() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, true, root, Set.of("notes_readnote"));
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("built-in"));
    }

    @Test
    void instanceCreateIsRejected() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), "instanceCreate");

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("instanceCreate"));
    }

    @Test
    void diskBackedHandlerInstanceIsIgnored() throws Exception {
        Path testRoot = tempDir.resolve("external-mcp-root");
        Files.createDirectories(testRoot);
        LocalFileSystem lfs = new LocalFileSystem();
        lfs.setRootDirectory(testRoot.toFile());
        FileObject root = FileUtil.createFolder(lfs.getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);

        FileObject handler = root.getFileObject("notes/handler.instance");
        assertTrue(handler != null && FileUtil.toFile(handler) != null,
                   "LocalFileSystem file is not disk-backed in this test JVM; cannot verify disk-backed ignore path");

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        assertEquals(1, registry.snapshot().modules().size());
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("disk-backed"));
    }

    @Test
    void missingDescriptorResourceIsInvalid() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", MissingDescriptorHandler.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("not found next to the handler class"));
    }

    @Test
    void codeSourceMismatchIsInvalid() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);

        URL wrongLocation = tempDir.resolve("other-root").toUri().toURL();
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, () -> true, () -> root, Collections::emptySet,
                                                                 type -> new FakeModuleInfo(),
                                                                 ExternalToolRegistryTest.class::getClassLoader,
                                                                 () -> null,
                                                                 listener -> {
                                                                 },
                                                                 type -> wrongLocation);
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("not in the handler's jar"));
    }

    @Test
    void toolsJsonInLayerFolderIsIgnored() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        FileObject folder = root.getFileObject("notes");
        FileObject stray = folder.createData("tools.json");
        try (OutputStream out = stray.getOutputStream()) {
            out.write("not-json".getBytes(StandardCharsets.UTF_8));
        }

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertTrue(registration.valid());
    }

    @Test
    void jarRootCodeSourceScansAndRechecksWithThePlainFileHash() throws Exception {
        Path jar = createHandlerJar();
        URL fileLocation = jar.toUri().toURL();
        URL jarLocation = new URL("jar:" + fileLocation.toExternalForm() + "!/");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{fileLocation}, ClassLoader.getPlatformClassLoader())) {
            FileObject root = FileUtil.createMemoryFileSystem().getRoot();
            writeRegistration(root, "more", MoreHandler.class.getName(), null);
            AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
            ExternalToolRegistry plain = jarRegistry(root, loader, fileLocation, approvals);
            ExternalToolRegistry wrapped = jarRegistry(root, loader, jarLocation, approvals);
            plain.refresh();
            wrapped.refresh();

            ExternalToolRegistry.ExternalModuleSnapshot plainModule = plain.snapshot().modules().get(0);
            ExternalToolRegistry.ExternalModuleSnapshot wrappedModule = wrapped.snapshot().modules().get(0);
            ExternalToolRegistry.ExternalRegistrationSnapshot registration = wrappedModule.registrations().get(0);
            assertTrue(plainModule.registrations().get(0).valid());
            assertTrue(registration.valid(), registration.invalidReason());
            assertEquals(ExternalToolRegistry.sha256Hex(jar), registration.jarHash());
            assertEquals(plainModule.registrations().get(0).jarHash(), registration.jarHash());
            assertEquals(plainModule.fingerprint(), wrappedModule.fingerprint());
            approvals.set(ExternalToolApprovals.EMPTY.withApproval(wrappedModule.codeNameBase(), wrappedModule.fingerprint()));
            assertTrue(wrapped.handlerFor(wrappedModule, registration) != null,
                       "the construction recheck must hash the same normalized code source");
        }
    }

    @Test
    void jarEntryCodeSourceIsRejected() throws Exception {
        Path jar = createHandlerJar();
        URL fileLocation = jar.toUri().toURL();
        URL entryLocation = new URL("jar:" + fileLocation.toExternalForm() + "!/other");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{fileLocation}, ClassLoader.getPlatformClassLoader())) {
            FileObject root = FileUtil.createMemoryFileSystem().getRoot();
            writeRegistration(root, "more", MoreHandler.class.getName(), null);
            ExternalToolRegistry registry = jarRegistry(root, loader, entryLocation,
                                                        new AtomicReference<>(ExternalToolApprovals.EMPTY));
            registry.refresh();

            ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
            assertFalse(registration.valid());
            assertTrue(registration.invalidReason().contains("not in the handler's jar"));
        }
    }

    private Path createHandlerJar() throws IOException {
        Path jar = tempDir.resolve("external-mcp-handler-" + Long.toHexString(System.nanoTime()) + ".jar");
        String handlerPath = MoreHandler.class.getName().replace('.', '/');
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String suffix : List.of(".class", ".tools.json")) {
                String resource = handlerPath + suffix;
                out.putNextEntry(new JarEntry(resource));
                try (InputStream in = ExternalToolRegistryTest.class.getClassLoader().getResourceAsStream(resource)) {
                    if (in == null) {
                        throw new IOException("Missing test resource: " + resource);
                    }
                    in.transferTo(out);
                }
                out.closeEntry();
            }
        }
        return jar;
    }

    private static ExternalToolRegistry jarRegistry(FileObject root, ClassLoader loader, URL codeSource,
                                                    AtomicReference<ExternalToolApprovals> approvals) {
        return new ExternalToolRegistry(() -> true, () -> true, () -> root, Collections::emptySet,
                                        type -> new FakeModuleInfo(), () -> loader, () -> null, listener -> {
                                        }, type -> codeSource, approvals::get);
    }

    @Test
    void jarHashUsesCachedValueForSameJar() throws Exception {
        Path jar = tempDir.resolve("external-mcp-handler-" + Long.toHexString(System.nanoTime()) + ".jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/MANIFEST.MF"));
            out.write("Manifest-Version: 1.0\n\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }

        ExternalToolRegistry registry = newRegistry(true, true,
                                                    FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH),
                                                    Collections.emptySet());

        String first = registry.jarHashForCodeSource(jar.toUri().toURL());
        String second = registry.jarHashForCodeSource(jar.toUri().toURL());
        String direct = ExternalToolRegistry.sha256Hex(jar);

        assertEquals(direct, first);
        assertSame(first, second);
        assertFalse(first.isEmpty());

        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new JarEntry("META-INF/MANIFEST.MF"));
            out.write("Manifest-Version: 1.0\nX-Test: changed\n\n".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        jar.toFile().setLastModified(jar.toFile().lastModified() + 2000);
        String changed = registry.jarHashForCodeSource(jar.toUri().toURL());
        assertNotEquals(first, changed);
    }

    @Test
    void nonFunctionHandlerIsInvalid() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", NotAFunction.class.getName(), null);

        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("Function"));
    }

    @Test
    void manifestDeclaresProvidesToken() throws Exception {
        Path manifest = Path.of("src/main/nbm/manifest.mf");
        String text = Files.readString(manifest, StandardCharsets.UTF_8);
        assertTrue(text.contains("OpenIDE-Module-Provides: kiwi.ingenuity.aicoder.mcptools.v1"));
    }

    @Test
    void forSessionHidesUnapprovedChangedNotEnabledAndInvalid() throws Exception {
        ExternalToolRegistry.ExternalModuleSnapshot module = approvedModule();
        String fingerprint = module.fingerprint();
        ExternalToolRegistry.ExternalRegistrationSnapshot valid = module.registrations().get(0);
        ExternalToolRegistry.ExternalRegistrationSnapshot invalid = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "broken", "broken", "Broken", "Broken", ValidHandler.class.getName(), null, false, "bad");
        ExternalToolRegistry.ExternalModuleSnapshot mixed = new ExternalToolRegistry.ExternalModuleSnapshot(
                module.codeNameBase(), module.moduleDisplayName(), module.specificationVersion(),
                module.implementationVersion(), fingerprint, List.of(valid, invalid));
        ExternalToolRegistry.ExternalToolSnapshot snapshot = new ExternalToolRegistry.ExternalToolSnapshot(List.of(mixed));

        ExternalToolRegistry unapproved = newRegistry(() -> ExternalToolApprovals.EMPTY);
        assertTrue(unapproved.filterRegistrationsForSession(snapshot, Set.of("notes")).modules().isEmpty());

        ExternalToolRegistry changed = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", "different"));
        assertTrue(changed.filterRegistrationsForSession(snapshot, Set.of("notes")).modules().isEmpty());

        ExternalToolRegistry notEnabled = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", fingerprint));
        assertTrue(notEnabled.filterRegistrationsForSession(snapshot, Set.of("other")).modules().isEmpty());
        assertTrue(notEnabled.filterRegistrationsForSession(snapshot, null).modules().isEmpty());

        ExternalToolRegistry approved = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", fingerprint));
        ExternalToolRegistry.ExternalToolSnapshot visible = approved.filterRegistrationsForSession(snapshot, Set.of("notes", "broken"));
        assertEquals(1, visible.modules().size());
        assertEquals(1, visible.modules().get(0).registrations().size());
        assertEquals("notes", visible.modules().get(0).registrations().get(0).id());
    }

    @Test
    void forSessionShowsApprovedAndEnabled() throws Exception {
        ExternalToolRegistry.ExternalModuleSnapshot module = approvedModule();
        ExternalToolRegistry.ExternalToolSnapshot snapshot = new ExternalToolRegistry.ExternalToolSnapshot(List.of(module));
        ExternalToolRegistry registry = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", module.fingerprint()));

        ExternalToolRegistry.ExternalToolSnapshot visible = registry.filterRegistrationsForSession(snapshot, Set.of("notes"));

        assertEquals(1, visible.modules().size());
        assertEquals("notes", visible.modules().get(0).registrations().get(0).id());
    }

    @Test
    void statusOfCoversAllValues() throws Exception {
        ExternalToolRegistry.ExternalModuleSnapshot approvedModule = approvedModule();
        ExternalToolRegistry.ExternalRegistrationSnapshot invalidRegistration = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "broken", "broken", "Broken", "Broken", ValidHandler.class.getName(), null, false, "bad");
        ExternalToolRegistry.ExternalModuleSnapshot invalidModule = new ExternalToolRegistry.ExternalModuleSnapshot(
                approvedModule.codeNameBase(), approvedModule.moduleDisplayName(),
                approvedModule.specificationVersion(), approvedModule.implementationVersion(),
                approvedModule.fingerprint(), List.of(invalidRegistration));

        ExternalToolRegistry approved = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", approvedModule.fingerprint()));
        ExternalToolRegistry changed = newRegistry(() -> ExternalToolApprovals.EMPTY.withApproval("test.module", "different"));
        ExternalToolRegistry pending = newRegistry(() -> ExternalToolApprovals.EMPTY);

        assertEquals(ExternalToolRegistry.ExternalModuleStatus.APPROVED, approved.statusOf(approvedModule));
        assertEquals(ExternalToolRegistry.ExternalModuleStatus.CHANGED, changed.statusOf(approvedModule));
        assertEquals(ExternalToolRegistry.ExternalModuleStatus.PENDING, pending.statusOf(approvedModule));
        assertEquals(ExternalToolRegistry.ExternalModuleStatus.INVALID, pending.statusOf(invalidModule));
        assertEquals(ExternalToolRegistry.ExternalModuleStatus.INVALID, pending.statusOf(null));
    }

    private static ExternalToolRegistry newRegistry(boolean featureEnabled, boolean switchEnabled, FileObject root,
                                                    Set<String> builtInNames) {
        return newRegistry(featureEnabled, switchEnabled, root, builtInNames, () -> ExternalToolApprovals.EMPTY);
    }

    @Test
    void staleScanDoesNotOverwriteNewerSnapshot() throws Exception {
        FileObject oldRoot = FileUtil.createMemoryFileSystem().getRoot();
        FileObject newRoot = FileUtil.createMemoryFileSystem().getRoot();
        writeRegistration(oldRoot, "notes", ValidHandler.class.getName(), null);
        writeRegistration(newRoot, "more", MoreHandler.class.getName(), null);
        AtomicReference<FileObject> root = new AtomicReference<>(oldRoot);
        ExternalToolRegistry registry = testRegistry(root::get, type -> new FakeModuleInfo(),
                                                     ExternalToolRegistryTest::codeSourceLocation, () -> ExternalToolApprovals.EMPTY, true, listener -> {
                                                     });
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger scans = new AtomicInteger();
        registry.scanHook = () -> {
            if (scans.getAndIncrement() == 0) {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("scan timed out");
                    }
                }
                catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(ex);
                }
            }
        };
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> older = executor.submit(registry::refresh);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            root.set(newRoot);
            registry.refresh();
            release.countDown();
            older.get(5, TimeUnit.SECONDS);
            assertEquals("more", registry.snapshot().modules().get(0).registrations().get(0).id());
        }
        finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void failureInOneRegistrationOnlyInvalidatesThatOne() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        writeRegistration(root, "more", MoreHandler.class.getName(), null);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> {
                                                 if (type == MoreHandler.class) {
                                                     throw new IllegalStateException("broken registration");
                                                 }
                                                 return new FakeModuleInfo();
                                             }, ExternalToolRegistryTest::codeSourceLocation, () -> ExternalToolApprovals.EMPTY, true, listener -> {
                                             });

        registry.refresh();

        List<ExternalToolRegistry.ExternalRegistrationSnapshot> registrations = registry.snapshot().modules().stream()
                .flatMap(module -> module.registrations().stream()).toList();
        assertEquals(2, registrations.size());
        assertTrue(registrations.stream().anyMatch(item -> item.folderName().equals("notes") && item.valid()));
        assertTrue(registrations.stream().anyMatch(item -> item.folderName().equals("more")
                && !item.valid() && !item.invalidReason().isBlank()));
    }

    @Test
    void handlerConstructedOnceUnderConcurrentCallsAndEvictedOnPublish() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> new FakeModuleInfo(),
                                                     ExternalToolRegistryTest::codeSourceLocation, approvals::get, true, listener -> {
                                                     });
        registry.refresh();
        ExternalToolRegistry.ExternalModuleSnapshot module = registry.snapshot().modules().get(0);
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = module.registrations().get(0);
        approvals.set(ExternalToolApprovals.EMPTY.withApproval(module.codeNameBase(), module.fingerprint()));
        ValidHandler.constructions.set(0);
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Function<String, String>>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                calls.add(executor.submit(() -> {
                    start.await();
                    return registry.handlerFor(module, registration);
                }));
            }
            start.countDown();
            Function<String, String> first = calls.get(0).get(5, TimeUnit.SECONDS);
            assertTrue(first != null);
            for (Future<Function<String, String>> call : calls) {
                assertSame(first, call.get(5, TimeUnit.SECONDS));
            }
            assertEquals(1, ValidHandler.constructions.get());
            root.getFileObject("notes").delete();
            registry.refresh();
            writeRegistration(root, "notes", ValidHandler.class.getName(), null);
            registry.refresh();
            ExternalToolRegistry.ExternalModuleSnapshot restored = registry.snapshot().modules().get(0);
            Function<String, String> second = registry.handlerFor(restored, restored.registrations().get(0));
            assertTrue(second != null);
            assertNotEquals(first, second);
            assertEquals(2, ValidHandler.constructions.get());
        }
        finally {
            executor.shutdownNow();
        }
    }

    @Test
    void handlerRefusedWhenJarHashChanged() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        Path jar = tempDir.resolve("external-handler-" + Long.toHexString(System.nanoTime()) + ".jar");
        Files.writeString(jar, "first");
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> new FakeModuleInfo(),
                                                     type -> {
                                                         try {
                                                             return jar.toUri().toURL();
                                                         }
                                                         catch (IOException ex) {
                                                             throw new IllegalStateException(ex);
                                                         }
                                                     }, approvals::get, false, listener -> {
                                                     });
        String oldHash = registry.jarHashForCodeSource(jar.toUri().toURL());
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", "Notes", ValidHandler.class.getName(), null, true, null, oldHash);
        ExternalToolRegistry.ExternalModuleSnapshot module = new ExternalToolRegistry.ExternalModuleSnapshot(
                "test.module", "Test Module", null, "1.0", "fingerprint", List.of(registration));
        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module", "fingerprint"));
        Files.writeString(jar, "changed contents");

        assertEquals(null, registry.handlerFor(module, registration));
    }

    @Test
    void directoryCodeSourceRejectedInProductionMode() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> new FakeModuleInfo(),
                                                     ExternalToolRegistryTest::codeSourceLocation, () -> ExternalToolApprovals.EMPTY, false, listener -> {
                                                     });

        registry.refresh();

        ExternalToolRegistry.ExternalRegistrationSnapshot registration = registry.snapshot().modules().get(0).registrations().get(0);
        assertFalse(registration.valid());
        assertTrue(registration.invalidReason().contains("jar"));
    }

    @Test
    void doubleStartAttachesListenersOnce() {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        AtomicInteger settingsAttachments = new AtomicInteger();
        AtomicInteger moduleLookups = new AtomicInteger();
        Lookup.Result<ModuleInfo> modules = Lookups.fixed(new FakeModuleInfo()).lookupResult(ModuleInfo.class);
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, () -> true, () -> root,
                                                                 Collections::emptySet, type -> new FakeModuleInfo(), ExternalToolRegistryTest.class::getClassLoader,
                                                                 () -> {
                                                                     moduleLookups.incrementAndGet();
                                                                     return modules;
                                                                 }, listener -> settingsAttachments.incrementAndGet(), ExternalToolRegistryTest::codeSourceLocation,
                                                                 () -> ExternalToolApprovals.EMPTY, true);

        registry.start();
        registry.start();

        assertEquals(1, settingsAttachments.get());
        assertEquals(1, moduleLookups.get());
    }

    private static ExternalToolRegistry testRegistry(Supplier<FileObject> root,
                                                     Function<Class<?>, ModuleInfo> owner, Function<Class<?>, URL> codeSource,
                                                     Supplier<ExternalToolApprovals> approvals, boolean allowDirectories,
                                                     Consumer<PreferenceChangeListener> settingsAttacher) {
        return new ExternalToolRegistry(() -> true, () -> true, root, Collections::emptySet,
                                        owner, ExternalToolRegistryTest.class::getClassLoader, () -> null, settingsAttacher,
                                        codeSource, approvals, allowDirectories);
    }

    @Test
    void publishedSnapshotsIncludeClearedState() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        AtomicReference<Boolean> enabled = new AtomicReference<>(true);
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, enabled::get, () -> root,
                                                                 Collections::emptySet, type -> new FakeModuleInfo(), ExternalToolRegistryTest.class::getClassLoader,
                                                                 () -> null, listener -> {
                                                                 }, ExternalToolRegistryTest::codeSourceLocation,
                                                                 () -> ExternalToolApprovals.EMPTY, true);
        List<ExternalToolRegistry.ExternalToolSnapshot> published = new ArrayList<>();
        registry.addPublishListener(published::add);
        registry.refresh();
        enabled.set(false);
        registry.refresh();
        assertEquals(2, published.size());
        assertEquals(1, published.get(0).modules().size());
        assertTrue(published.get(1).modules().isEmpty());
    }

    @Test
    void blockedHandlerConstructionTimesOutAndInterruptedWaiterRemainsInterrupted() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> new FakeModuleInfo(),
                                                     ExternalToolRegistryTest::codeSourceLocation, approvals::get, true, listener -> {
                                                     });
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", "Notes", BlockingHandler.class.getName(), null, true, null, "");
        ExternalToolRegistry.ExternalModuleSnapshot module = new ExternalToolRegistry.ExternalModuleSnapshot(
                "test.module", "Test Module", null, "1.0", "fingerprint", List.of(registration));
        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module", "fingerprint"));
        BlockingHandler.entered = new CountDownLatch(1);
        BlockingHandler.release = new CountDownLatch(1);
        registry.handlerTimeoutMillis = 200;
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Function<String, String>> first = executor.submit(() -> registry.handlerFor(module, registration));
            assertTrue(BlockingHandler.entered.await(5, TimeUnit.SECONDS));
            AtomicReference<Boolean> interrupted = new AtomicReference<>(false);
            Thread waiter = new Thread(() -> {
                Thread.currentThread().interrupt();
                registry.handlerFor(module, registration);
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            waiter.start();
            waiter.join(2000);
            assertTrue(interrupted.get());
            Future<Function<String, String>> second = executor.submit(() -> registry.handlerFor(module, registration));
            assertEquals(null, first.get(2, TimeUnit.SECONDS));
            assertEquals(null, second.get(2, TimeUnit.SECONDS));
        }
        finally {
            BlockingHandler.release.countDown();
            executor.shutdownNow();
        }
    }

    public static final class BlockingHandler implements Function<String, String> {

        private static CountDownLatch entered;
        private static CountDownLatch release;

        public BlockingHandler() {
            entered.countDown();
            try {
                release.await();
            }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public String apply(String value) {
            return value;
        }
    }

    @Test
    void scanFailuresBackOffAndSuccessResetsRetryDelay() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Boolean> fail = new AtomicReference<>(true);
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        ExternalToolRegistry registry = testRegistry(() -> {
            calls.incrementAndGet();
            if (fail.get()) {
                throw new IllegalStateException("expected failure");
            }
            return root;
        }, type -> new FakeModuleInfo(), ExternalToolRegistryTest::codeSourceLocation,
                                                     () -> ExternalToolApprovals.EMPTY, true, listener -> {
                                                     });
        registry.retryInitialMillis = 80;
        registry.retryMaxMillis = 320;
        registry.refresh();
        Thread.sleep(230);
        assertTrue(calls.get() >= 2 && calls.get() <= 3);
        fail.set(false);
        registry.awaitRefreshForTests();
        int afterSuccess = calls.get();
        fail.set(true);
        registry.refresh();
        Thread.sleep(120);
        assertTrue(calls.get() >= afterSuccess + 2, "first retry after success uses initial delay");
        fail.set(false);
        registry.awaitRefreshForTests();
    }

    @Test
    void timedOutUninterruptibleConstructorIsReusedAfterCompletion() throws Exception {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = testRegistry(() -> root, type -> new FakeModuleInfo(),
                                                     ExternalToolRegistryTest::codeSourceLocation, approvals::get, true, listener -> {
                                                     });
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", "Notes", UninterruptibleHandler.class.getName(), null, true, null, "");
        ExternalToolRegistry.ExternalModuleSnapshot module = new ExternalToolRegistry.ExternalModuleSnapshot(
                "test.module", "Test Module", null, "1.0", "fingerprint", List.of(registration));
        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module", "fingerprint"));
        UninterruptibleHandler.entered = new CountDownLatch(1);
        UninterruptibleHandler.release = new CountDownLatch(1);
        UninterruptibleHandler.constructions.set(0);
        registry.handlerTimeoutMillis = 300;
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<Function<String, String>> first = executor.submit(() -> registry.handlerFor(module, registration));
            assertTrue(UninterruptibleHandler.entered.await(5, TimeUnit.SECONDS));
            assertEquals(null, first.get(2, TimeUnit.SECONDS));
            long start = System.nanoTime();
            assertEquals(null, registry.handlerFor(module, registration));
            assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 150);
            assertEquals(1, UninterruptibleHandler.constructions.get());
            UninterruptibleHandler.release.countDown();
            Function<String, String> handler = null;
            for (int i = 0; i < 100 && handler == null; i++) {
                Thread.sleep(10);
                handler = registry.handlerFor(module, registration);
            }
            assertTrue(handler != null);
            assertEquals(1, UninterruptibleHandler.constructions.get());
        }
        finally {
            UninterruptibleHandler.release.countDown();
            executor.shutdownNow();
        }
    }

    public static final class UninterruptibleHandler implements Function<String, String> {

        private static CountDownLatch entered;
        private static CountDownLatch release;
        private static final AtomicInteger constructions = new AtomicInteger();

        public UninterruptibleHandler() {
            constructions.incrementAndGet();
            entered.countDown();
            boolean interrupted = false;
            while (true) {
                try {
                    release.await();
                    break;
                }
                catch (InterruptedException ex) {
                    interrupted = true;
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public String apply(String value) {
            return value;
        }
    }

    private static ExternalToolRegistry newRegistry(Supplier<ExternalToolApprovals> approvalsSupplier) {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        return newRegistry(true, true, root, Collections.emptySet(), approvalsSupplier);
    }

    private static ExternalToolRegistry newRegistry(boolean featureEnabled, boolean switchEnabled, FileObject root,
                                                    Set<String> builtInNames,
                                                    Supplier<ExternalToolApprovals> approvalsSupplier) {
        return new ExternalToolRegistry(() -> featureEnabled, () -> switchEnabled, () -> root, () -> builtInNames,
                                        type -> new FakeModuleInfo(),
                                        ExternalToolRegistryTest.class::getClassLoader,
                                        () -> null,
                                        listener -> {
                                        },
                                        ExternalToolRegistryTest::codeSourceLocation,
                                        approvalsSupplier, true);
    }

    private static ExternalToolRegistry.ExternalModuleSnapshot approvedModule() throws Exception {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        writeRegistration(root, "notes", ValidHandler.class.getName(), null);
        ExternalToolRegistry registry = newRegistry(true, true, root, Collections.emptySet());
        registry.refresh();
        return registry.snapshot().modules().get(0);
    }

    private static URL codeSourceLocation(Class<?> type) {
        if (type == null || type.getProtectionDomain() == null || type.getProtectionDomain().getCodeSource() == null) {
            return null;
        }
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    private static void writeRegistration(FileObject root, String folderName, String handlerClass, String extraAttribute)
            throws IOException {
        FileObject folder = root.createFolder(folderName);
        FileObject handler = folder.createData("handler.instance");
        handler.setAttribute("instanceClass", handlerClass);
        handler.setAttribute("instanceOf", Function.class.getName());
        if (extraAttribute != null) {
            handler.setAttribute(extraAttribute, "bad");
        }
    }

    public static final class ValidHandler implements Function<String, String> {

        private static final AtomicInteger constructions = new AtomicInteger();

        public ValidHandler() {
            constructions.incrementAndGet();
        }

        @Override
        public String apply(String value) {
            return value;
        }
    }

    public static final class MoreHandler implements Function<String, String> {

        @Override
        public String apply(String value) {
            return value;
        }
    }

    public static final class BadIdHandler implements Function<String, String> {

        @Override
        public String apply(String value) {
            return value;
        }
    }

    public static final class MissingDescriptorHandler implements Function<String, String> {

        @Override
        public String apply(String value) {
            return value;
        }
    }

    public static final class NotAFunction {

        public String apply(String value) {
            return value;
        }
    }

    private static final class FakeModuleInfo extends ModuleInfo {

        @Override
        public String getCodeNameBase() {
            return "test.module";
        }

        @Override
        public int getCodeNameRelease() {
            return -1;
        }

        @Override
        public String getCodeName() {
            return "test.module";
        }

        @Override
        public String getDisplayName() {
            return "Test Module";
        }

        @Override
        public SpecificationVersion getSpecificationVersion() {
            return null;
        }

        @Override
        public String getImplementationVersion() {
            return "1.0";
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public Object getAttribute(String attr) {
            return null;
        }

        @Override
        public Object getLocalizedAttribute(String attr) {
            return null;
        }

        @Override
        public Set<Dependency> getDependencies() {
            return Collections.emptySet();
        }

        @Override
        public boolean owns(Class<?> clazz) {
            return true;
        }
    }
}
