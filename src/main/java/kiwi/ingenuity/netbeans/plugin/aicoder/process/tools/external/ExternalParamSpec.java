package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

import java.util.Objects;

/**
 * One parameter of an external tool.
 *
 * @param name the parameter name as the tool receives it
 * @param type the declared type
 * @param required whether the caller must supply the parameter
 * @param description the display copy, with control characters removed
 */
public record ExternalParamSpec(String name, ExternalParamType type, boolean required, String description) {

    public ExternalParamSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(description, "description");
    }
}
