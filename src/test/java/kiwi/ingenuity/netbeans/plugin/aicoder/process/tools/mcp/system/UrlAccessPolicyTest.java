package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.system;

import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class UrlAccessPolicyTest {

    private static AiSessionSettings webEnabled() {
        AiSessionSettings settings = new AiSessionSettings();
        settings.setAllowWebRequests(true);
        return settings;
    }

    @Test
    void allowsPublicUrl() {
        assertNull(UrlAccessPolicy.denialOrNull(webEnabled(), "https://8.8.8.8/"));
    }

    @Test
    void blocksLoopbackAndNamesTheEnablingSetting() {
        String denial = UrlAccessPolicy.denialOrNull(webEnabled(), "http://127.0.0.1/");

        assertTrue(denial != null && denial.contains("loopback address refused"), denial);
        assertTrue(denial.contains("Allow localhost destinations"), denial);
    }

    @Test
    void allowsLoopbackWhenLocalhostOptionGranted() {
        AiSessionSettings settings = webEnabled();
        settings.setAllowWebRequestAccess(WebRequestAccessOptionEnum.LOCALHOST, true);

        assertNull(UrlAccessPolicy.denialOrNull(settings, "http://127.0.0.1/"));
    }

    @Test
    void blocksPrivateNetworkAndNamesTheEnablingSetting() {
        String denial = UrlAccessPolicy.denialOrNull(webEnabled(), "http://10.0.0.1/");

        assertTrue(denial != null && denial.contains("private (site-local) address refused"), denial);
        assertTrue(denial.contains("Allow private network destinations"), denial);
    }

    @Test
    void allowsPrivateNetworkWhenOptionGranted() {
        AiSessionSettings settings = webEnabled();
        settings.setAllowWebRequestAccess(WebRequestAccessOptionEnum.PRIVATE_NETWORKS, true);

        assertNull(UrlAccessPolicy.denialOrNull(settings, "http://10.0.0.1/"));
    }

    @Test
    void refusesNonHttpScheme() {
        String denial = UrlAccessPolicy.denialOrNull(webEnabled(), "file:///tmp/test.txt");

        assertTrue(denial != null && denial.contains("Only http:// and https:// URLs are supported"), denial);
    }

    @Test
    void refusesWhenWebRequestsAreDisabledForTheSession() {
        AiSessionSettings settings = webEnabled();
        settings.setAllowWebRequests(false);

        String denial = UrlAccessPolicy.denialOrNull(settings, "https://8.8.8.8/");

        assertTrue(denial != null && denial.contains("Web request access is disabled for this session"), denial);
    }
}
