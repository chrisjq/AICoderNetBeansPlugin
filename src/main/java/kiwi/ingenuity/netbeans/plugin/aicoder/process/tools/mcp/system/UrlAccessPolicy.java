package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.mcp.system;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import kiwi.ingenuity.netbeans.plugin.aicoder.WebRequestAccessOptionEnum;
import kiwi.ingenuity.netbeans.plugin.aicoder.ai.settings.AiSessionSettings;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.McpArgumentException;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolAccess;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure.McpToolGroupEnum;

/**
 * The web-request destination policy shared by WebRequest and, later, external MCP tools that declare a {@code url}
 * parameter.
 * <p>
 * The entry point is {@link #denialOrNull(AiSessionSettings, String)}: it returns null when the session may fetch the
 * URL, or the refusal text otherwise. The per-address check is exposed separately as {@link #denialOrNull(URI, Set)} so
 * a redirect can be re-checked against the same policy.
 */
public final class UrlAccessPolicy {

    /**
     * The policy for {@code url}, or null when the session may fetch it. The checks run in WebRequest's order: the
     * session's web-request access first, then the URL scheme, then every resolved address.
     */
    public static String denialOrNull(AiSessionSettings settings, String url) {
        AiSessionSettings effective = settings == null ? new AiSessionSettings() : settings;
        String access = accessDenialOrNull(effective);
        if (access != null) {
            return access;
        }
        URI uri;
        try {
            uri = parseUrl(url);
        }
        catch (McpArgumentException e) {
            return e.getMessage();
        }
        return denialOrNull(uri, permittedOptions(effective));
    }

    /**
     * Why the session may not use web requests at all, or null when it may. This is the group and configuration gate
     * that sits above the URL's own scheme and address checks.
     */
    static String accessDenialOrNull(AiSessionSettings settings) {
        return McpToolAccess.refusalMessage(settings, McpToolGroupEnum.WEB);
    }

    /**
     * The address policy for {@code uri}: null when every address it resolves to is permitted, otherwise the refusal
     * text. A non-http(s) URI cannot pass {@link #parseUrl(String)} and is rejected here for its missing host.
     */
    public static String denialOrNull(URI uri, Set<WebRequestAccessOptionEnum> permitted) {
        Set<WebRequestAccessOptionEnum> allowed = permitted == null
                                                  ? EnumSet.noneOf(WebRequestAccessOptionEnum.class) : permitted;
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return "URL must include a host";
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        }
        catch (UnknownHostException e) {
            return "Cannot resolve host: " + host;
        }
        if (addresses.length == 0) {
            return "Cannot resolve host: " + host;
        }
        for (InetAddress address : addresses) {
            BlockedAddressCategoryEnum category = BlockedAddressCategoryEnum.classify(address);
            if (category == null) {
                continue;
            }
            WebRequestAccessOptionEnum option = category.governingOption();
            if (option != null && allowed.contains(option)) {
                continue;
            }
            return refusalMessage(category, host, address);
        }
        return null;
    }

    /**
     * Parses {@code url} and enforces http or https. Throws so WebRequest keeps its existing argument errors.
     */
    static URI parseUrl(String url) throws McpArgumentException {
        if (url == null || url.isBlank()) {
            throw new McpArgumentException(-32602, "url must include http:// or https://");
        }
        try {
            URI uri = new URI(url);
            String scheme = uri.getScheme();
            if (scheme == null) {
                throw new McpArgumentException(-32602, "url must include http:// or https://");
            }
            String normalised = scheme.toLowerCase(Locale.ROOT);
            if (!"http".equals(normalised) && !"https".equals(normalised)) {
                throw new McpArgumentException(-32602, "Only http:// and https:// URLs are supported");
            }
            return uri;
        }
        catch (URISyntaxException e) {
            throw new McpArgumentException(-32602, "Invalid URL: " + e.getMessage());
        }
    }

    /**
     * The destination options this session grants.
     */
    static Set<WebRequestAccessOptionEnum> permittedOptions(AiSessionSettings settings) {
        AiSessionSettings effective = settings == null ? new AiSessionSettings() : settings;
        Set<WebRequestAccessOptionEnum> permitted = EnumSet.noneOf(WebRequestAccessOptionEnum.class);
        for (WebRequestAccessOptionEnum option
             : new WebRequestAccessOptionEnum[]{WebRequestAccessOptionEnum.LOCALHOST,
                    WebRequestAccessOptionEnum.PRIVATE_NETWORKS}) {
            if (effective.effectiveAllowWebRequestAccess(option)) {
                permitted.add(option);
            }
        }
        return permitted;
    }

    static boolean isBlockedAddress(InetAddress address) {
        return BlockedAddressCategoryEnum.classify(address) != null;
    }

    private static String refusalMessage(BlockedAddressCategoryEnum category, String host,
                                         InetAddress address) {
        StringBuilder message = new StringBuilder(category.label())
                .append(" refused: ").append(host).append(" resolves to ")
                .append(address.getHostAddress()).append(".");
        WebRequestAccessOptionEnum option = category.governingOption();
        if (option == null) {
            message.append(" No setting permits this address class.");
        }
        else {
            message.append(" Enable \"").append(option.label().displayLabel())
                    .append("\" in this session's settings to permit it.");
        }
        return message.toString();
    }

    private UrlAccessPolicy() {
    }
}
