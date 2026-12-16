[← Back to README](../../README.md)

# v1 contract reference

See also: [Using external tools](USING.md) · [Authoring an external tool](AUTHORING.md)

This page is the exact contract for a descriptor version 1 registration. A registration is one folder under `AiCoder/McpTools/v1/`, with a handler instance. Its JSON descriptor is a resource in the handler's jar.

## Descriptor

The descriptor is one JSON object. Unknown fields make the registration invalid. Every field in the tables below is required.

The descriptor is the classpath resource at the handler's binary name with dots replaced by slashes, plus `.tools.json`. For `com.example.notes.NotesTools` it is `com/example/notes/NotesTools.tools.json`. The resource must be in the same jar as the handler class. The registration is invalid when the resource is missing or comes from another jar.

## Invalid registrations

A registration is listed as invalid, with its reason, when any of these holds:

- the descriptor is missing, is not in the handler's jar, or is not valid JSON;
- the descriptor has an unknown field, or `aicoderTools` is not `1`;
- `id` does not match the folder name, or uses a reserved prefix;
- two registrations have the same id;
- a tool name, parameter name, parameter type or `kind` is not allowed, or a description is missing or over its limit;
- the handler class is not owned by the module, or is created by a factory.

An invalid registration loads nothing.

| Field | Type | Notes |
|---|---|---|
| `aicoderTools` | integer | Must be `1`. |
| `id` | string | Registration id. Must match the folder name. |
| `displayName` | string | Shown in Options and as the section title in GetInstructions. |
| `description` | string | Plugin description, at most 300 characters. |
| `tools` | array | One or more tool objects. |

### Tool object

| Field | Type | Notes |
|---|---|---|
| `name` | string | Bare tool name. |
| `description` | string | At most 1,000 characters. |
| `kind` | string | `read`, `write` or `action`. Any other value is invalid. |
| `parameters` | array | May be empty. |

### Parameter object

| Field | Type | Notes |
|---|---|---|
| `name` | string | Unique within the tool. |
| `type` | string | One of the types below. |
| `required` | boolean | `true` or `false`. |
| `description` | string | At most 300 characters. |

Control characters are stripped from descriptions. A description is capped at the length shown in its table.

### Parameter types

| Type | Meaning |
|---|---|
| `string` | A plain string. |
| `integer` | A whole number. A fractional value is rejected. |
| `number` | An integer or fractional number. |
| `boolean` | `true` or `false`. |
| `filePath` | A file path, checked like a built-in file tool. |
| `directoryPath` | A directory path, checked like a built-in directory tool. |
| `projectPath` | An open project root in the session's scope. |
| `url` | An `http` or `https` URL, checked by the WebRequest address policy. |

One-level arrays of `string`, `integer`, `number` and `boolean` are supported. Arrays of semantic types, objects, nested arrays and unknown types are invalid.

Semantic parameter checks are the same as the matching built-in tool:

- `filePath` on a read uses the GetFileContent checks. On a write it uses the WriteFile checks. Persistence vetoes apply. The handler receives the normalised real path.
- `directoryPath` uses the directory checks.
- `projectPath` must be an open project root in scope, and is normalised.
- `url` must use `http` or `https`, its host must resolve, and it is subject to the WebRequest address policy. Blocked addresses are refused unless the session allows localhost or private networks; the refusal names the setting. The check runs once, when the call is made. A handler that fetches the URL must not follow redirects to another host or resolve the host again; see [Handler rules](AUTHORING.md#handler-rules).

## Names

| Item | Rule |
|---|---|
| Registration id | 1–10 characters, `[a-z][a-z0-9]{0,9}`. |
| Reserved id prefixes | `ai`, `nb` and `mcp`. |
| Tool name | 1–20 characters, `[A-Z][A-Za-z0-9]{0,19}`. |
| Wire name | `<id>_<Tool>`, at most 31 characters. |
| Uniqueness | Tool names are unique ignoring case within a registration. |
| Duplicate ids | Two registrations with the same id are both invalid. |
| Built-in clash | A built-in tool wins. An external registration cannot replace a built-in tool. |
| Both versions | If one module has v1 and v2, only the highest supported version is read. |

The MCP server name stays `aicoder-nb-ki-plugin`. The wire name separator and the request and response keys are frozen.

## Request

AI Coder sends one JSON object:

| Field | Type | Notes |
|---|---|---|
| `aicoderTools` | integer | `1`. |
| `tool` | string | Bare tool name, without the wire prefix. |
| `arguments` | object | Declared parameters only. An omitted optional parameter is absent, not null. Integers have no fractional part. |
| `projectRoots` | array of strings | Absolute real paths. Context only. |
| `ext` | object | Always present. `{}` in v1. Future optional fields may appear here. |

There is no session id, secret key, trusted root or permission flag in the request. Handlers must ignore unknown fields, especially future additions under `ext`.

## Response

A handler returns exactly one JSON object. Unknown response fields are ignored.

### Read and action

Reads and actions return text or an error. A proposal is invalid for either kind.

```json
{"text": "..."}
```

### Error

```json
{"error": "..."}
```

A thrown exception is reported as text beginning with `Error:` and never includes a stack trace. A refusal is a normal result.

### Action confirmation

An action changes something outside files, such as a database or service. After checking its arguments, AI Coder shows an **Allow/Deny** prompt labelled with the wire name and module, including the tool description and arguments. The prompt follows the session's auto-accept rule. Denying the call returns an error without running the handler. AI Coder cannot preview or undo an action's effects.

### Write

A write must return a proposal. It must not return text on success.

An edit list:

```json
{"proposal": {"edits": [
  {"filePath": "/real/path/Note.txt", "oldString": "old", "newString": "new", "replaceAll": false}
]}}
```

Each `oldString` must match exactly and be unique unless `replaceAll` is true. The list is applied in order as one all-or-nothing patch.

A create:

```json
{"proposal": {"create": {"filePath": "/real/path/New.txt", "content": "..."}}}
```

A create carries the full content. AI Coder applies it through the diff panel and may refuse it under the normal write rules.

For both forms, every proposed path must already be one of the call's `filePath` arguments. AI Coder rechecks it before applying, and the same persistence vetoes apply after the handler returns. A handler never receives a write API.

## Paths

Paths are absolute. AI Coder normalises a path by taking the real path of its longest existing prefix and appending the remaining segments when they stay under that prefix. OS case is preserved; it is not case-folded for the lock key. Paths in `projectRoots` use the same form.

## Limits

These are guaranteed minimums. They may rise in v1, but not fall.

| Item | Minimum |
|---|---|
| Read timeout | 30 seconds |
| Write or action timeout | 120 seconds |
| Result size | 256 KB |
| Each argument | 64 KB |
| Plugin description | 300 characters |
| Tool description | 1,000 characters |
| Parameter description | 300 characters |
| Wire name | 31 characters |

A read or action result over 256 KB in UTF-8 is stored in the session's tool results and a pointer with its byte size and absolute path is returned. If the session or spool file is unavailable, AI Coder returns an error asking for a smaller result.

A tool that times out is suspended: a write or action tool on its first timeout, a read tool after three timeouts in a row. Pressing **Apply** in **Options → AI Coder → External Plugins** clears all suspensions.

## Compatibility

Older AI Coder versions that do not recognise `action` show a registration containing it as invalid. The contributing plugin still loads.

- v1 stays supported for the life of the feature. A breaking change is a new folder version, not a change to v1.
- Within v1, additions are optional request fields under `ext`, and AI Coder ignores unknown response fields. No new descriptor fields, parameter types, kinds or required request fields will be added to v1.
- Unknown descriptor fields are rejected, so adding one cannot be mistaken for a valid old descriptor.
- Default values never change meaning.
- Permission policy is not part of the contract. Scope, vetoes and prompts may only get stricter in v1, and a handler must treat a refusal or error as a normal result.
- Names and the wire format are frozen.
- Approvals survive AI Coder upgrades. The stored fingerprint format is versioned.

## Approval fingerprint

The fp1 fingerprint hashes the owning module's code name base, specification and implementation versions, the SHA-256 of the handler jar, and canonical JSON descriptors (including descriptions) sorted by registration id and canonical text. The handler classes and layer are covered by the hashed jar. A change to these inputs requires the whole module to be approved again.
