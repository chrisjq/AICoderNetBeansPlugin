package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.providers.netbeans;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitProviderCeilingTest {

    @TempDir
    Path base;

    @Test
    void withNoCeilingTheParentRepositoryIsFound() throws IOException {
        Path outer = repositoryWithChild();

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), null);

        assertEquals(outer, found.toPath());
    }

    @Test
    void withTheParentListedAsACeilingNothingIsFound() throws IOException {
        Path outer = repositoryWithChild();

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), outer.toString());

        assertNull(found);
    }

    @Test
    void theStartingDirectoryIsCheckedEvenWhenItIsACeiling() throws IOException {
        Path outer = repositoryWithChild();

        File found = GitProvider.findGitRoot(outer.toFile(), outer.toString());

        assertEquals(outer, found.toPath());
    }

    @Test
    void blankAndEmptyCeilingEntriesAreIgnored() throws IOException {
        Path outer = repositoryWithChild();
        String ceilings = File.pathSeparator + " " + File.pathSeparator;

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), ceilings);

        assertEquals(outer, found.toPath());
    }

    @Test
    void aCeilingAboveTheRepositoryDoesNotHideIt() throws IOException {
        Path outer = repositoryWithChild();

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), base.toString());

        assertEquals(outer, found.toPath());
    }

    @Test
    void aMatchingCeilingAfterANonMatchingEntryStillStopsTheWalk() throws IOException {
        Path outer = repositoryWithChild();
        String ceilings = base.resolve("unrelated") + File.pathSeparator + outer;

        assertNull(GitProvider.findGitRoot(outer.resolve("child").toFile(), ceilings));
    }

    @Test
    void relativeCeilingsAreIgnored() throws IOException {
        Path outer = repositoryWithChild();
        String relative = Path.of("").toAbsolutePath().relativize(outer.toAbsolutePath()).toString();

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), relative);

        assertEquals(outer, found.toPath());
    }

    @Test
    void invalidCeilingsAreIgnoredWithoutDiscardingValidEntries() throws IOException {
        Path outer = repositoryWithChild();
        String invalid = "invalid" + (char) 0 + "path";

        File found = GitProvider.findGitRoot(outer.resolve("child").toFile(), invalid);
        assertEquals(outer, found.toPath());
        assertNull(GitProvider.findGitRoot(outer.resolve("child").toFile(),
                                           invalid + File.pathSeparator + outer));
    }

    /**
     * Creates {@code base/outer} as a repository (it holds a {@code .git} folder) with a child folder {@code child}
     * that has no {@code .git} of its own.
     */
    private Path repositoryWithChild() throws IOException {
        Path outer = Files.createDirectories(base.resolve("outer"));
        Files.createDirectory(outer.resolve(".git"));
        Files.createDirectories(outer.resolve("child"));
        return outer;
    }
}
