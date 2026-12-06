package kiwi.ingenuity.netbeans.plugin.aicoder.process.tools.external;

/**
 * Parameter types a descriptor may declare. Each has a descriptor spelling and the JSON type it is sent as. The
 * semantic path and URL types are sent as plain strings; AI Coder keeps the semantic type for its own checks.
 */
public enum ExternalParamType {

    STRING("string", "string", false),
    INTEGER("integer", "integer", false),
    NUMBER("number", "number", false),
    BOOLEAN("boolean", "boolean", false),
    STRING_ARRAY("string[]", "string", true),
    INTEGER_ARRAY("integer[]", "integer", true),
    NUMBER_ARRAY("number[]", "number", true),
    BOOLEAN_ARRAY("boolean[]", "boolean", true),
    FILE_PATH("filePath", "string", false),
    DIRECTORY_PATH("directoryPath", "string", false),
    PROJECT_PATH("projectPath", "string", false),
    URL("url", "string", false);

    private final String jsonName;
    private final String wireType;
    private final boolean array;

    ExternalParamType(String jsonName, String wireType, boolean array) {
        this.jsonName = jsonName;
        this.wireType = wireType;
        this.array = array;
    }

    /**
     * The spelling used in descriptors.
     */
    public String jsonName() {
        return jsonName;
    }

    /**
     * The JSON Schema type of one value on the wire: string, integer, number or boolean.
     */
    public String wireType() {
        return wireType;
    }

    /**
     * True for the one-level array types, whose schema is an array of {@link #wireType()}.
     */
    public boolean isArray() {
        return array;
    }

    /**
     * Returns the type with the given descriptor spelling, or null when there is none.
     *
     * @param name the descriptor spelling, such as {@code filePath}
     *
     * @return the matching type, or null
     */
    public static ExternalParamType fromJsonName(String name) {
        for (ExternalParamType type : values()) {
            if (type.jsonName.equals(name)) {
                return type;
            }
        }
        return null;
    }
}
