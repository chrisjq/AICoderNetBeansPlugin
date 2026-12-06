package kiwi.ingenuity.netbeans.plugin.aicoder.process.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.AiTypeEnum;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The path resolution behind every scope check, exercised through {@link SessionFileScopeRegistry#isFileAllowed}. A
 * restricted session is given one project directory, and a path is judged by where it physically resolves, so a
 * symbolic link, a '..' or a file that does not exist yet cannot take it out of the project.
 */
class SessionFileScopeRealPathTest {

    private static final String SESSION = "realpath-test";

    @TempDir
    Path temp;

    private SessionFileScopeRegistry registry(Path project) {
        SessionFileScopeRegistry registry = new SessionFileScopeRegistry();
        registry.registerScope(SESSION, AiTypeEnum.CLAUDE, List.of(project.toFile()), true);
        return registry;
    }

    @Test
    void aNewFileUnderAnExistingDirectoryIsAllowed() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));

        assertTrue(registry(project).isFileAllowed(SESSION, project.resolve("new.txt").toString()));
    }

    @Test
    void aDanglingLinkInsideTheProjectThatPointsOutsideIsDenied() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path outside = Files.createDirectory(temp.resolve("outside"));
        Path link = project.resolve("evil");
        createLink(link, outside.resolve("missing.txt"));

        assertFalse(registry(project).isFileAllowed(SESSION, link.toString()));
    }

    @Test
    void aDanglingLinkInsideTheProjectThatPointsInsideIsAllowed() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path link = project.resolve("ok");
        createLink(link, project.resolve("missing.txt"));

        assertTrue(registry(project).isFileAllowed(SESSION, link.toString()));
    }

    @Test
    void aSymbolicLoopIsDenied() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path a = project.resolve("a");
        Path b = project.resolve("b");
        createLink(a, b);
        createLink(b, a);

        assertFalse(registry(project).isFileAllowed(SESSION, a.toString()));
    }

    @Test
    void dotDotThroughASymlinkedDirectoryResolvesPhysically() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path outsideChild = Files.createDirectories(temp.resolve("outside/child"));
        Path linkDir = project.resolve("linkdir");
        createLink(linkDir, outsideChild);

        // linkdir/../x.txt is outside/x.txt physically, although it looks like project/x.txt lexically.
        assertFalse(registry(project).isFileAllowed(SESSION, linkDir.resolve("../x.txt").toString()));
    }

    @Test
    void aPathUnderARegularFileIsJudgedByScopeSoTheToolCanRefuseIt() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path blocker = Files.writeString(project.resolve("blocker"), "not a directory");

        assertTrue(registry(project).isFileAllowed(SESSION, blocker.resolve("child").toString()));
    }

    @Test
    void aDanglingLinkIsRealPathResolvedToItsTarget() throws Exception {
        Path project = Files.createDirectory(temp.resolve("project"));
        Path link = project.resolve("dangling");
        createLink(link, project.resolve("missing.txt"));

        assertEquals(project.toRealPath().resolve("missing.txt"),
                     SessionFileScopeRegistry.realPathOrNull(link.toString()));
    }

    @Test
    void aNullBlankOrUnrepresentablePathHasNoRealPath() {
        assertNull(SessionFileScopeRegistry.realPathOrNull(null));
        assertNull(SessionFileScopeRegistry.realPathOrNull("   "));
        assertNull(SessionFileScopeRegistry.realPathOrNull("bad" + (char) 0 + "path"));
    }

    private static void createLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        }
        catch (IOException | UnsupportedOperationException | SecurityException ex) {
            assumeTrue(false, "Symbolic links unavailable: " + ex);
        }
    }
}
