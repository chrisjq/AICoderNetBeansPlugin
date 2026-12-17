package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpInstructionOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.modules.Dependency;
import org.openide.modules.ModuleInfo;
import org.openide.modules.SpecificationVersion;

class ExternalToolCatalogTest {

    @Test
    void visibilityRequiresEveryGate() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = approvedRegistry(approvals);
        TestSession enabled = newSession(settingsWith("notes"));
        String name = "notes_ReadNote";

        assertTrue(ExternalToolCatalog.find(enabled, name, registry, () -> true, () -> true) != null);
        assertNull(ExternalToolCatalog.find(enabled, name, registry, () -> false, () -> true));
        assertNull(ExternalToolCatalog.find(enabled, name, registry, () -> true, () -> false));
        assertNull(ExternalToolCatalog.find(newSession(settingsWith()), name, registry, () -> true, () -> true));
        assertNull(ExternalToolCatalog.find(newSession(null), name, registry, () -> true, () -> true));
        assertTrue(ExternalToolCatalog.toolsFor(newSession(null), registry, () -> true, () -> true).isEmpty());
        assertTrue(ExternalToolCatalog.toolsFor(newSession(settingsWith()), registry, () -> true, () -> true).isEmpty());
        approvals.set(ExternalToolApprovals.EMPTY);
        assertNull(ExternalToolCatalog.find(enabled, name, registry, () -> true, () -> true));
    }

    @Test
    void moduleAndToolSwitchControlVisibilityAndRefusal() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = approvedRegistry(approvals);
        AiSessionSettings settings = new AiSessionSettings();
        settings.setMcpToolConfig(McpToolConfig.ALL_ENABLED.withExternalTool(
                new ExternalToolKey("other.module", "notes_ReadNote", ExternalToolKind.ACTION), true));
        TestSession session = newSession(settings);
        assertNull(ExternalToolCatalog.find(session, "notes_ReadNote", registry, () -> true, () -> true));
        AtomicReference<Boolean> called = new AtomicReference<>(false);
        String refused = ExternalToolCatalog.call(null, session, "notes_ReadNote", new JsonObject(), registry,
                                                  (s, entry, args) -> {
                                                      called.set(true);
                                                      return "called";
                                                  }, () -> true, () -> true);
        assertEquals("Error: " + ExternalToolCatalog.switchedOffMessage("notes_ReadNote"), refused);
        assertEquals(false, called.get());

        settings.setMcpToolConfig(settings.mcpToolConfig().withExternalTool(
                new ExternalToolKey("test.module", "notes_ReadNote", ExternalToolKind.READ), true));
        assertTrue(ExternalToolCatalog.find(session, "notes_ReadNote", registry, () -> true, () -> true) != null);
        approvals.set(ExternalToolApprovals.EMPTY);
        assertNull(ExternalToolCatalog.find(session, "notes_ReadNote", registry, () -> true, () -> true));
        assertEquals("Error: unknown tool notes_ReadNote", ExternalToolCatalog.call(null, session,
                                                                                    "notes_ReadNote", new JsonObject(), registry,
                                                                                    (s, entry, args) -> {
                                                                                        called.set(true);
                                                                                        return "called";
                                                                                    }, () -> true, () -> true));
        assertEquals(false, called.get());
    }

    @Test
    void templateFilteringKeepsOnlyApprovedAndNonEscalatedTools() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = approvedRegistry(approvals);
        ExternalToolKey approved = new ExternalToolKey("test.module", "notes_ReadNote", ExternalToolKind.ACTION);
        ExternalToolKey hidden = new ExternalToolKey("different.module", "notes_ReadNote", ExternalToolKind.READ);
        McpToolConfig input = McpToolConfig.of(Set.of(), Set.of(approved, hidden));
        McpToolConfig result = ExternalToolCatalog.filterApproved(input, registry.forSession());
        assertEquals(Set.of(new ExternalToolKey("test.module", "notes_ReadNote", ExternalToolKind.READ)),
                     result.enabledExternalTools());
        approvals.set(ExternalToolApprovals.EMPTY);
        assertTrue(ExternalToolCatalog.filterApproved(input, registry.forSession()).enabledExternalTools().isEmpty());
    }

    @Test
    void schemaForEachParamType() {
        ExternalToolCatalog.ExternalToolEntry entry = typedEntry();

        JsonObject properties = entry.inputSchema().getAsJsonObject("properties");
        assertEquals("string", properties.getAsJsonObject("path").get("type").getAsString());
        assertEquals("string", properties.getAsJsonObject("dir").get("type").getAsString());
        assertEquals("string", properties.getAsJsonObject("project").get("type").getAsString());
        assertEquals("string", properties.getAsJsonObject("url").get("type").getAsString());
        assertEquals("string", properties.getAsJsonObject("name").get("type").getAsString());
        assertEquals("integer", properties.getAsJsonObject("count").get("type").getAsString());
        assertEquals("number", properties.getAsJsonObject("ratio").get("type").getAsString());
        assertEquals("boolean", properties.getAsJsonObject("flag").get("type").getAsString());

        JsonObject tags = properties.getAsJsonObject("tags");
        assertEquals("array", tags.get("type").getAsString());
        assertEquals("string", tags.getAsJsonObject("items").get("type").getAsString());

        JsonObject nums = properties.getAsJsonObject("nums");
        assertEquals("array", nums.get("type").getAsString());
        assertEquals("integer", nums.getAsJsonObject("items").get("type").getAsString());

        JsonObject schema = ExternalToolCatalog.schemaObject(entry, Set.of(McpInstructionOptionEnum.CREDENTIALS));
        JsonObject schemaProps = schema.getAsJsonObject("inputSchema").getAsJsonObject("properties");
        assertTrue(schemaProps.has("sessionId"));
        assertTrue(schemaProps.has("secretKey"));
    }

    @Test
    void toolsSortedByRegistrationIdThenToolName() {
        ExternalToolRegistry.ExternalRegistrationSnapshot regB = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "beta", "beta", "B", "B", "x.Handler",
                new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, "beta", "B", "B",
                                           List.of(new ExternalToolSpec("Zeta", "z", ExternalToolKind.READ, List.of()),
                                                   new ExternalToolSpec("Alpha", "a", ExternalToolKind.READ, List.of()))),
                true, null, "");
        ExternalToolRegistry.ExternalRegistrationSnapshot regA = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "alpha", "alpha", "A", "A", "x.Handler",
                new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, "alpha", "A", "A",
                                           List.of(new ExternalToolSpec("Beta", "b", ExternalToolKind.READ, List.of()))),
                true, null, "");
        ExternalToolRegistry.ExternalModuleSnapshot module = new ExternalToolRegistry.ExternalModuleSnapshot(
                "test.module", "Test", "1.0.0", "1.0.0", "fp", List.of(regB, regA));

        List<ExternalToolCatalog.ExternalToolEntry> entries = ExternalToolCatalog.entriesFor(
                new ExternalToolRegistry.ExternalToolSnapshot(List.of(module)));

        assertEquals(List.of("alpha_Beta", "beta_Alpha", "beta_Zeta"),
                     entries.stream().map(ExternalToolCatalog.ExternalToolEntry::wireName).toList());
    }

    @Test
    void unknownWireNameGivesError() {
        ExternalToolRegistry registry = registry(() -> ExternalToolApprovals.EMPTY);
        String result = ExternalToolCatalog.call(null, newSession(settingsWith()), "nope_Tool", new JsonObject(),
                                                 registry, new ExternalToolAdapter(), () -> true, () -> true);
        assertEquals("Error: unknown tool nope_Tool", result);
    }

    @Test
    void refusalMessageDistinguishesSwitchedOffFromUnknownAndUnavailable() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = approvedRegistry(approvals);
        String toolName = "notes_ReadNote";

        assertEquals(ExternalToolCatalog.switchedOffMessage(toolName),
                     ExternalToolCatalog.refusalMessage(toolName, registry, () -> true, () -> true));

        approvals.set(ExternalToolApprovals.EMPTY);
        assertNull(ExternalToolCatalog.refusalMessage(toolName, registry, () -> true, () -> true));
        assertNull(ExternalToolCatalog.refusalMessage("nope_Tool", registry, () -> true, () -> true));

        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module",
                                                               registry.snapshot().modules().get(0).fingerprint()));
        assertNull(ExternalToolCatalog.refusalMessage(toolName, registry, () -> false, () -> true));
        assertNull(ExternalToolCatalog.refusalMessage(toolName, registry, () -> true, () -> false));
    }

    @Test
    void schemaAddsPathAndUrlFormats() {
        ExternalToolCatalog.ExternalToolEntry entry = typedEntry();
        JsonObject properties = entry.inputSchema().getAsJsonObject("properties");
        assertEquals("filePath", properties.getAsJsonObject("path").get("format").getAsString());
        assertEquals("uri", properties.getAsJsonObject("url").get("format").getAsString());
    }

    @Test
    void callStripsSessionCredentialsAndDeepCopiesArgs() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        ExternalToolRegistry registry = approvedRegistry(approvals);
        AtomicReference<JsonObject> seen = new AtomicReference<>();

        JsonObject args = new JsonObject();
        args.addProperty("sessionId", "sid");
        args.addProperty("secretKey", "sec");
        args.addProperty("q", "x");
        String result = ExternalToolCatalog.call(null, newSession(settingsWith("notes")), "notes_ReadNote", args,
                                                 registry,
                                                 (session, entry, callArgs) -> {
                                                     seen.set(callArgs.deepCopy());
                                                     return "ok";
                                                 },
                                                 () -> true, () -> true);

        assertEquals("ok", result);
        assertTrue(args.has("sessionId"));
        assertTrue(args.has("secretKey"));
        assertTrue(seen.get() != null);
        assertTrue(!seen.get().has("sessionId"));
        assertTrue(!seen.get().has("secretKey"));
        assertEquals("x", seen.get().get("q").getAsString());
    }

    @Test
    void publishedSnapshotRetainsOnlyValidRegistrationIds() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        FileObject good = root.createFolder("notes").createData("handler.instance");
        good.setAttribute("instanceClass", ExternalToolRegistryTest.ValidHandler.class.getName());
        root.createFolder("invalid");
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, () -> true, () -> root, Collections::emptySet,
                                                                 type -> new FakeModuleInfo(), ExternalToolCatalogTest.class::getClassLoader, () -> null,
                                                                 listener -> {
                                                                 }, ExternalToolCatalogTest::codeSourceLocation, approvals::get, true);
        AtomicReference<Set<String>> retained = new AtomicReference<>();
        ExternalToolCatalog.registerPoolRetention(registry, retained::set);
        registry.refresh();
        assertTrue(registry.snapshot().modules().stream().flatMap(module -> module.registrations().stream())
                .anyMatch(registration -> registration.id().equals("invalid") && !registration.valid()));
        assertEquals(Set.of("notes"), retained.get());
    }

    @Test
    void invocationFailureReturnsErrorAndVirtualMachineErrorPropagates() throws Exception {
        ExternalToolRegistry registry = approvedRegistry(new AtomicReference<>(ExternalToolApprovals.EMPTY));
        TestSession session = newSession(settingsWith("notes"));
        assertEquals("Error: notes_ReadNote failed: java.lang.IllegalStateException",
                     ExternalToolCatalog.call(null, session, "notes_ReadNote", new JsonObject(), registry,
                                              (s, e, args) -> {
                                                  throw new IllegalStateException();
                                              }, () -> true, () -> true));
        assertThrows(OutOfMemoryError.class,
                     () -> ExternalToolCatalog.call(null, session, "notes_ReadNote", new JsonObject(), registry,
                                                    (s, e, args) -> {
                                                        throw new OutOfMemoryError();
                                                    }, () -> true, () -> true));
    }

    @Test
    void handlerFailureReturnsCouldNotStart() throws Exception {
        AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
        AtomicReference<Boolean> available = new AtomicReference<>(true);
        ExternalToolRegistry registry = approvedRegistry(approvals, available);
        ExternalToolRegistry.ExternalModuleSnapshot module = registry.snapshot().modules().get(0);
        approvals.set(ExternalToolApprovals.EMPTY.withApproval(module.codeNameBase(), module.fingerprint()));
        available.set(false);
        String result = ExternalToolCatalog.call(null, newSession(settingsWith("notes")), "notes_ReadNote",
                                                 new JsonObject(), registry, new ExternalToolAdapter(), () -> true, () -> true);
        assertEquals("Error: Test Module could not be started", result);
    }

    @Test
    void schemaIncludesDescriptionsAndRejectsAdditionalProperties() {
        JsonObject schema = typedEntry().inputSchema();
        assertEquals("A file", schema.getAsJsonObject("properties").getAsJsonObject("path").get("description").getAsString());
        assertTrue(!schema.get("additionalProperties").getAsBoolean());
    }

    private static ExternalToolRegistry registry(Supplier<ExternalToolApprovals> approvalsSupplier) {
        FileObject root = FileUtil.createMemoryFileSystem().getRoot();
        return new ExternalToolRegistry(() -> true, () -> true, () -> root, Collections::emptySet,
                                        type -> null,
                                        ExternalToolCatalogTest.class::getClassLoader,
                                        () -> null,
                                        listener -> {
                                        },
                                        type -> null,
                                        approvalsSupplier);
    }

    /**
     * Builds a registry that really scans a registration folder: the handler's descriptor is the test resource
     * ExternalToolRegistryTest$ValidHandler.tools.json (id notes, tool ReadNote). Directory code sources are allowed
     * because the test classes live in a directory. The module is approved with its real fingerprint after refresh.
     */
    private static ExternalToolRegistry approvedRegistry(AtomicReference<ExternalToolApprovals> approvals) throws IOException {
        return approvedRegistry(approvals, new AtomicReference<>(true));
    }

    private static ExternalToolRegistry approvedRegistry(AtomicReference<ExternalToolApprovals> approvals,
                                                         AtomicReference<Boolean> available) throws IOException {
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        FileObject folder = root.createFolder("notes");
        FileObject handler = folder.createData("handler.instance");
        handler.setAttribute("instanceClass", ExternalToolRegistryTest.ValidHandler.class.getName());
        handler.setAttribute("instanceOf", Function.class.getName());
        ExternalToolRegistry registry = new ExternalToolRegistry(() -> true, () -> true, () -> root, Collections::emptySet,
                                                                 type -> available.get() ? new FakeModuleInfo() : null,
                                                                 ExternalToolCatalogTest.class::getClassLoader,
                                                                 () -> null,
                                                                 listener -> {
                                                                 },
                                                                 ExternalToolCatalogTest::codeSourceLocation,
                                                                 approvals::get, true);
        registry.refresh();
        String fingerprint = registry.snapshot().modules().get(0).fingerprint();
        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module", fingerprint));
        return registry;
    }

    private static URL codeSourceLocation(Class<?> type) {
        if (type == null || type.getProtectionDomain() == null || type.getProtectionDomain().getCodeSource() == null) {
            return null;
        }
        return type.getProtectionDomain().getCodeSource().getLocation();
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

    private static ExternalToolRegistry.ExternalModuleSnapshot module(String fingerprint,
                                                                      List<ExternalToolRegistry.ExternalRegistrationSnapshot> registrations) {
        return new ExternalToolRegistry.ExternalModuleSnapshot("test.module", "Test", "1.0.0", "1.0.0", fingerprint, registrations);
    }

    private static ExternalToolRegistry.ExternalRegistrationSnapshot registration(String id, String toolName) {
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, id, id, id,
                                                                       List.of(new ExternalToolSpec(toolName, toolName, ExternalToolKind.READ, List.of())));
        return new ExternalToolRegistry.ExternalRegistrationSnapshot(id, id, id, id, "x.Handler", descriptor, true, null, "");
    }

    private static AiSessionSettings settingsWith(String... ids) {
        AiSessionSettings settings = new AiSessionSettings();
        McpToolConfig config = McpToolConfig.ALL_ENABLED;
        for (String id : ids) {
            config = config.withExternalTool(new ExternalToolKey("test.module", id + "_ReadNote", ExternalToolKind.READ), true);
        }
        settings.setMcpToolConfig(config);
        return settings;
    }

    private static TestSession newSession(AiSessionSettings settings) {
        return new TestSession(settings);
    }

    private static ExternalToolCatalog.ExternalToolEntry typedEntry() {
        ExternalToolDescriptor descriptor = new ExternalToolDescriptor(ExternalToolDescriptor.CONTRACT_VERSION, "notes", "Notes", "Notes",
                                                                       List.of(new ExternalToolSpec("Typed", "Typed", ExternalToolKind.READ, List.of(
                                                                                                    new ExternalParamSpec("path", ExternalParamType.FILE_PATH, true, "A file"),
                                                                                                    new ExternalParamSpec("dir", ExternalParamType.DIRECTORY_PATH, false, "A dir"),
                                                                                                    new ExternalParamSpec("project", ExternalParamType.PROJECT_PATH, false, "A project"),
                                                                                                    new ExternalParamSpec("url", ExternalParamType.URL, false, "A url"),
                                                                                                    new ExternalParamSpec("name", ExternalParamType.STRING, false, "A name"),
                                                                                                    new ExternalParamSpec("count", ExternalParamType.INTEGER, false, "A count"),
                                                                                                    new ExternalParamSpec("ratio", ExternalParamType.NUMBER, false, "A ratio"),
                                                                                                    new ExternalParamSpec("flag", ExternalParamType.BOOLEAN, false, "A flag"),
                                                                                                    new ExternalParamSpec("tags", ExternalParamType.STRING_ARRAY, false, "Tags"),
                                                                                                    new ExternalParamSpec("nums", ExternalParamType.INTEGER_ARRAY, false, "Nums")))));
        ExternalToolRegistry.ExternalRegistrationSnapshot registration = new ExternalToolRegistry.ExternalRegistrationSnapshot(
                "notes", "notes", "Notes", "Notes", "x.Handler", descriptor, true, null, "");
        ExternalToolRegistry.ExternalModuleSnapshot module = new ExternalToolRegistry.ExternalModuleSnapshot(
                "test.module", "Test", "1.0.0", "1.0.0", "fp", List.of(registration));
        ExternalToolSpec spec = descriptor.tools().get(0);
        return new ExternalToolCatalog.ExternalToolEntry("notes_Typed", spec.description(),
                                                         ExternalToolCatalog.inputSchema(spec),
                                                         spec.kind(), spec, registration, descriptor, "Test", module);
    }

    private static final class TestSession extends AbstractAiSession {

        private final AiSessionSettings settings;

        private TestSession(AiSessionSettings settings) {
            super(AiSession.create(null, AiTypeEnum.CLAUDE));
            this.settings = settings;
        }

        @Override
        public String getId() {
            return "test-session";
        }

        @Override
        public AiProcessEventListener getAiProcessEventListener() {
            return null;
        }

        @Override
        public AiSessionSettings getSettings() {
            return settings;
        }

        @Override
        public Map<McpToolEnum, McpToolInterface> getMcpToolHandlers() {
            return Map.of();
        }
    }
}
