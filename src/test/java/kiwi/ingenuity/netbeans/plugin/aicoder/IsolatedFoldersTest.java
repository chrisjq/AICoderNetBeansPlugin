package kiwi.ingenuity.netbeans.plugin.aicoder;

import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

/**
 * Isolates plugin-owned folders for tests run outside Maven too.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
public abstract class IsolatedFoldersTest {

    @TempDir
    Path isolatedRoot;
    private String previousData;
    private String previousConfig;

    @BeforeEach
    void isolateFolders() {
        previousData = System.getProperty("aicoder.data.dir");
        previousConfig = System.getProperty("aicoder.config.dir");
        System.setProperty("aicoder.data.dir", isolatedRoot.resolve("data").toString());
        System.setProperty("aicoder.config.dir", isolatedRoot.resolve("config").toString());
    }

    @AfterEach
    void restoreFolders() {
        restore("aicoder.data.dir", previousData);
        restore("aicoder.config.dir", previousConfig);
    }

    private static void restore(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        }
        else {
            System.setProperty(key, value);
        }
    }
}
