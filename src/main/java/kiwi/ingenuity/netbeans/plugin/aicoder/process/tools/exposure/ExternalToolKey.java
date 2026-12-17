package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.exposure;

import java.util.Objects;
import kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external.ExternalToolKind;

/**
 * A tool switch scoped to its owning module and its approved risk at selection time.
 */
public record ExternalToolKey(String module, String wireName, ExternalToolKind kind) {

    public ExternalToolKey {
        Objects.requireNonNull(module);
        Objects.requireNonNull(wireName);
        Objects.requireNonNull(kind);
    }

    /**
     * Returns whether the tool's current kind is no riskier than the selected kind.
     */
    public boolean permits(ExternalToolKind currentKind) {
        return currentKind != null && currentKind.ordinal() <= kind.ordinal();
    }
}
