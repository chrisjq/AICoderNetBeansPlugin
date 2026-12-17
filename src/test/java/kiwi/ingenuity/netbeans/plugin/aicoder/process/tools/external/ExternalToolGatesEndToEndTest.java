package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.session.AiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpToolEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.events.AiProcessEventListener;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.server.McpHookServer;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.session.AbstractAiSession;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.ExternalToolKey;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolConfig;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.McpToolInterface;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.modules.Dependency;
import org.openide.modules.ModuleInfo;
import org.openide.modules.SpecificationVersion;

class ExternalToolGatesEndToEndTest {

    private static final String WIRE = "notes_ReadNote";
    private final AtomicBoolean feature = new AtomicBoolean(true);
    private final AtomicBoolean global = new AtomicBoolean(true);
    private final AtomicReference<ExternalToolApprovals> approvals = new AtomicReference<>(ExternalToolApprovals.EMPTY);
    private final FakeModule module = new FakeModule();
    private final ExternalToolAdapter adapter = new ExternalToolAdapter();
    private final McpHookServer server = new McpHookServer(0);
    private final AiSessionSettings settings = new AiSessionSettings();
    private final TestSession session = new TestSession(settings);
    private ExternalToolRegistry registry;
    private Function<String, String> handlerInstance;
    private URLClassLoader loader;
    private Path jar;

    @TempDir
    Path temporary;

    @BeforeEach
    void setUp() throws Exception {
        jar = temporary.resolve("handler.jar");
        String className = Handler.class.getName();
        String classPath = className.replace('.', '/') + ".class";
        String descriptorPath = className.replace('.', '/') + ".tools.json";
        String descriptor = "{\"aicoderTools\":1,\"id\":\"notes\",\"displayName\":\"Notes\","
                + "\"description\":\"Test registration\",\"tools\":[{\"name\":\"ReadNote\","
                + "\"description\":\"Read a note\",\"kind\":\"read\",\"parameters\":[]},"
                + "{\"name\":\"SaveNote\",\"description\":\"Save\",\"kind\":\"action\",\"parameters\":[]}]}";
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar)); InputStream bytes = Handler.class.getResourceAsStream("/" + classPath)) {
            assertNotNull(bytes);
            output.putNextEntry(new JarEntry(classPath));
            bytes.transferTo(output);
            output.closeEntry();
            output.putNextEntry(new JarEntry(descriptorPath));
            output.write(descriptor.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, getClass().getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                synchronized (getClassLoadingLock(name)) {
                    if (name.equals(className)) {
                        Class<?> type = findLoadedClass(name);
                        if (type == null) {
                            type = findClass(name);
                        }
                        if (resolve) {
                            resolveClass(type);
                        }
                        return type;
                    }
                    return super.loadClass(name, resolve);
                }
            }
        };
        FileObject root = FileUtil.createFolder(FileUtil.createMemoryFileSystem().getRoot(), ExternalToolRegistry.ROOT_PATH);
        FileObject handler = root.createFolder("notes").createData("handler.instance");
        handler.setAttribute("instanceClass", className);
        handler.setAttribute("instanceOf", Function.class.getName());
        registry = new ExternalToolRegistry(feature::get, global::get, () -> root, Collections::emptySet,
                                            type -> module, () -> loader, () -> null, listener -> {
                                            },
                                            type -> type.getProtectionDomain().getCodeSource().getLocation(), approvals::get, false);
        settings.setMcpToolConfig(McpToolConfig.ALL_ENABLED.withExternalTool(
                new ExternalToolKey("test.module", WIRE, ExternalToolKind.READ), true));
        registry.refresh();
        ExternalToolRegistry.ExternalModuleSnapshot found = registry.snapshot().modules().get(0);
        assertTrue(found.registrations().get(0).valid(), found.registrations().get(0).invalidReason());
        approvals.set(ExternalToolApprovals.EMPTY.withApproval(found.codeNameBase(), found.fingerprint()));
        handlerInstance = registry.handlerFor(found, found.registrations().get(0));
        assertNotNull(handlerInstance);
    }

    @AfterEach
    void tearDown() throws Exception {
        loader.close();
    }

    @Test
    void allGatesPassAndCredentialsAreStripped() throws Exception {
        assertListed(true);
        JsonObject args = new JsonObject();
        args.addProperty("sessionId", "secret-session");
        args.addProperty("secretKey", "secret-key");
        String response = call(args);
        JsonObject envelope = JsonParser.parseString(response).getAsJsonObject();
        assertFalse(envelope.has("sessionId"));
        assertFalse(envelope.has("secretKey"));
        assertFalse(envelope.getAsJsonObject("arguments").has("sessionId"));
        assertFalse(envelope.getAsJsonObject("arguments").has("secretKey"));
        assertEquals("ReadNote", envelope.get("tool").getAsString());
        assertEquals(1, invocationCount());
    }

    @Test
    void siblingToolsAndKindEscalationAreIndependent() throws Exception {
        String action = "notes_SaveNote";
        assertNotNull(ExternalToolCatalog.find(session, WIRE, registry, feature::get, global::get));
        settings.setMcpToolConfig(settings.mcpToolConfig().withExternalTool(
                new ExternalToolKey("test.module", action, ExternalToolKind.READ), true));
        assertEquals(null, ExternalToolCatalog.find(session, action, registry, feature::get, global::get));
        assertEquals("Error: " + ExternalToolCatalog.switchedOffMessage(action),
                     ExternalToolCatalog.call(server, session, action, new JsonObject(), registry, adapter, feature::get, global::get));
        assertEquals(0, invocationCount());
        settings.setMcpToolConfig(settings.mcpToolConfig().withExternalTool(
                new ExternalToolKey("test.module", action, ExternalToolKind.ACTION), true));
        assertNotNull(ExternalToolCatalog.find(session, action, registry, feature::get, global::get));
        settings.setMcpToolConfig(settings.mcpToolConfig().withExternalTool(
                new ExternalToolKey("test.module", WIRE, ExternalToolKind.READ), false));
        assertEquals(null, ExternalToolCatalog.find(session, WIRE, registry, feature::get, global::get));
        assertNotNull(ExternalToolCatalog.find(session, action, registry, feature::get, global::get));
    }

    @Test
    void featureOffRefusesWithoutInvoking() throws Exception {
        feature.set(false);
        assertRefused();
    }

    @Test
    void globalSwitchOffRefusesWithoutInvoking() throws Exception {
        global.set(false);
        assertRefused();
    }

    @Test
    void unapprovedModuleRefusesWithoutInvoking() throws Exception {
        approvals.set(ExternalToolApprovals.EMPTY);
        assertRefused();
    }

    @Test
    void staleFingerprintRefusesWithoutInvoking() throws Exception {
        approvals.set(ExternalToolApprovals.EMPTY.withApproval("test.module", "stale"));
        assertRefused();
    }

    @Test
    void sessionDisabledRefusesWithoutInvoking() throws Exception {
        settings.setMcpToolConfig(McpToolConfig.ALL_ENABLED);
        assertListed(false);
        assertEquals("Error: " + ExternalToolCatalog.switchedOffMessage(WIRE), call(new JsonObject()));
        assertEquals(0, invocationCount());
    }

    @Test
    void moduleDisableEnableAndChangedJarRecheckApproval() throws Exception {
        assertListed(true);
        module.enabled.set(false);
        registry.refresh();
        assertListed(false);
        assertEquals("Error: unknown tool " + WIRE, call(new JsonObject()));
        module.enabled.set(true);
        registry.refresh();
        assertListed(true);
        Files.write(jar, new byte[]{1}, StandardOpenOption.APPEND);
        registry.refresh();
        assertListed(false);
        assertEquals(ExternalToolRegistry.ExternalModuleStatus.CHANGED,
                     registry.statusOf(registry.snapshot().modules().get(0)));
    }

    @Test
    void handlerLookupRechecksRevokedApproval() {
        ExternalToolRegistry.ExternalModuleSnapshot found = registry.snapshot().modules().get(0);
        assertNotNull(ExternalToolCatalog.find(session, WIRE, registry, feature::get, global::get));
        approvals.set(ExternalToolApprovals.EMPTY);
        assertEquals(null, registry.handlerFor(found, found.registrations().get(0)));
    }

    @Test
    void switchOffTakesEffectOnNextCallWithoutRefresh() throws Exception {
        assertListed(true);
        assertNotNull(ExternalToolCatalog.find(session, WIRE, registry, feature::get, global::get));
        global.set(false);
        assertRefused();
    }

    private void assertRefused() throws Exception {
        assertListed(false);
        assertEquals("Error: unknown tool " + WIRE, call(new JsonObject()));
        assertEquals(0, invocationCount());
    }

    private void assertListed(boolean expected) {
        boolean listed = ExternalToolCatalog.toolsFor(session, registry, feature::get, global::get).stream()
                .anyMatch(entry -> WIRE.equals(entry.wireName()));
        assertEquals(expected, listed);
    }

    private String call(JsonObject args) {
        return ExternalToolCatalog.call(server, session, WIRE, args, registry, adapter, feature::get, global::get);
    }

    private int invocationCount() throws Exception {
        return (int) handlerInstance.getClass().getMethod("count").invoke(handlerInstance);
    }

    /**
     * Loaded from the temporary module JAR so the instance owns its own counter.
     */
    public static final class Handler implements Function<String, String> {

        private int count;

        public Handler() {
        }

        @Override
        public String apply(String request) {
            count++;
            JsonObject reply = new JsonObject();
            reply.addProperty("text", request);
            return reply.toString();
        }

        public int count() {
            return count;
        }
    }

    private static final class FakeModule extends ModuleInfo {

        private final AtomicBoolean enabled = new AtomicBoolean(true);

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
            return enabled.get();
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
        public boolean owns(Class<?> type) {
            return true;
        }
    }

    private static final class TestSession extends AbstractAiSession {

        private final AiSessionSettings settings;

        TestSession(AiSessionSettings settings) {
            super(AiSession.create(null, AiTypeEnum.CLAUDE));
            this.settings = settings;
        }

        @Override
        public String getId() {
            return "external-gates-test";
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
