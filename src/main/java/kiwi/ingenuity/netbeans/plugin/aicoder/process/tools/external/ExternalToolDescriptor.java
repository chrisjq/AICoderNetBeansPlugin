package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import java.util.List;
import java.util.Objects;

/**
 * A validated external tool descriptor: one plugin's id, display name and tools.
 *
 * @param contractVersion the contract version the descriptor declared; always {@link #CONTRACT_VERSION} here
 * @param id the plugin id, which equals the layer folder name
 * @param displayName the display copy, with control characters removed
 * @param description the display copy, with control characters removed
 * @param tools the tools in declared order
 */
public record ExternalToolDescriptor(int contractVersion, String id, String displayName, String description,
                                     List<ExternalToolSpec> tools) {

    /**
     * The only contract version this code understands.
     */
    public static final int CONTRACT_VERSION = 1;

    public ExternalToolDescriptor {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(displayName, "displayName");
        Objects.requireNonNull(description, "description");
        tools = List.copyOf(tools);
    }
}
