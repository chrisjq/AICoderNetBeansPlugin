package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

/**
 * What an external tool may do. Only {@link #READ} and {@link #WRITE} exist: running commands is never supported.
 */
public enum ExternalToolKind {

    /**
     * Reads data. Never changes anything.
     */
    READ("read"),

    /**
     * Proposes edits or new files. A change is applied only after the user accepts it in the diff panel.
     */
    WRITE("write");

    private final String jsonName;

    ExternalToolKind(String jsonName) {
        this.jsonName = jsonName;
    }

    /**
     * The spelling used in descriptors.
     */
    public String jsonName() {
        return jsonName;
    }

    /**
     * Returns the kind with the given descriptor spelling, or null when there is none.
     *
     * @param name the descriptor spelling, such as {@code read}
     *
     * @return the matching kind, or null
     */
    public static ExternalToolKind fromJsonName(String name) {
        for (ExternalToolKind kind : values()) {
            if (kind.jsonName.equals(name)) {
                return kind;
            }
        }
        return null;
    }
}
