package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Resolves user-configurable folder locations.
 */
public final class FolderProperty {

    private static final Logger LOG = Logger.getLogger(FolderProperty.class.getName());
    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    private FolderProperty() {
    }

    public static Path resolve(String property, Path fallback) {
        Path home = Path.of(System.getProperty("user.home")).toAbsolutePath().normalize();
        Path result = fallback.toAbsolutePath().normalize();
        String value = System.getProperty(property);
        String trimmed = value == null ? "" : value.strip();
        if (!trimmed.isEmpty()) {
            try {
                Path candidate = candidateFor(property, trimmed, home);
                if (candidate != null) {
                    candidate = candidate.normalize();
                    if (Files.exists(candidate) && !Files.isDirectory(candidate)) {
                        LOG.log(Level.WARNING, "Folder configured by {0} is not a directory: {1}",
                                new Object[]{property, candidate});
                    }
                    else {
                        result = candidate;
                    }
                }
            }
            catch (InvalidPathException ex) {
                LOG.log(Level.WARNING, "Invalid folder configured by " + property, ex);
            }
        }
        if (LOGGED.add(property)) {
            LOG.log(Level.INFO, "Effective folder for {0}: {1}", new Object[]{property, result});
        }
        return result;
    }

    /**
     * Maps a trimmed, non-empty setting to the folder it names, or returns {@code null} after logging a warning when
     * the setting cannot name a folder. Only {@code ~}, {@code ~/...} and {@code ~\...} refer to the home folder; any
     * other value starting with {@code ~} is rejected rather than guessed at (for example {@code ~user/x}). A relative
     * path is resolved against the home folder, and a path with a root that is not absolute (such as {@code C:foo} on
     * Windows) is rejected.
     */
    private static Path candidateFor(String property, String value, Path home) {
        if (value.equals("~")) {
            return home;
        }
        if (value.startsWith("~/") || value.startsWith("~\\")) {
            return home.resolve(value.substring(2));
        }
        if (value.startsWith("~")) {
            LOG.log(Level.WARNING, "Folder configured by {0} must be ~, or start with ~/ or ~\\ to use the home folder: {1}",
                    new Object[]{property, value});
            return null;
        }
        Path path = Path.of(value);
        if (path.isAbsolute()) {
            return path;
        }
        if (path.getRoot() != null) {
            LOG.log(Level.WARNING, "Folder configured by {0} is not an absolute path: {1}",
                    new Object[]{property, value});
            return null;
        }
        return home.resolve(path);
    }
}
