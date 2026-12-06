package kiwi.ingenuity.netbeans.plugin.aicoder;

/**
 * Compile-time switches for features that are still being built. A feature stays off until it is complete and
 * live-tested, and then a developer changes its default. There is deliberately no user setting and no system property,
 * so neither a user's config nor an AI can switch one on.
 */
public enum FeatureEnum {

    /**
     * MCP tools contributed by other NetBeans plugins. See docs-private/2026-12-05-external-mcp-tools-plan.md.
     */
    EXTERNAL_MCP_TOOLS(true);

    private final boolean enabled;

    FeatureEnum(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isEnabled() {
        return enabled;
    }
}
