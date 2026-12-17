[← Back to README](../../README.md)

# Authoring an external tool

See also: [Using external tools](USING.md) · [v1 contract](REFERENCE.md)

A registration is one folder under `AiCoder/McpTools/v1/` in your module's layer. The folder holds a handler instance. The folder name is the registration id. The descriptor is a resource in the same jar as the handler class. AI Coder discovers the folder, reads the descriptor, and loads the handler only after the module is approved.

Start with the example below, then replace the tools and handler with your own.

## Layer entries

Add the folder to your module's `layer.xml`:

```xml
<folder name="AiCoder">
  <folder name="McpTools">
    <folder name="v1">
      <folder name="notes">
        <file name="handler.instance">
          <attr name="instanceClass" stringvalue="com.example.notes.NotesTools"/>
          <attr name="instanceOf" stringvalue="java.util.function.Function"/>
        </file>
      </folder>
    </folder>
  </folder>
</folder>
```

The file name `handler.instance` is fixed, and `instanceClass` names the handler class. Factory attributes are rejected. Other files in the folder are ignored.

The descriptor lives in the handler's jar, not in the layer. NetBeans merges same-named layer folders from different modules, so a layer file cannot prove which module supplied it. Keeping the descriptor beside the handler class ties the two together. A registration whose descriptor is missing, or is in a different jar from the handler, is invalid.

For several registrations, add one folder per registration, each with its own descriptor and handler. Approval applies to the whole module; each tool has its own switch in MCP templates and sessions. New tools start off. Changing a tool to a riskier kind (**read < write < action**) requires the user to switch it on again after re-approval.

## Descriptor

Put the descriptor in your module's resources. Its path is the handler's binary name with dots replaced by slashes, plus `.tools.json`. For the handler `com.example.notes.NotesTools` in a Maven NBM project, the file is `src/main/resources/com/example/notes/NotesTools.tools.json`. It must be in the same jar as the handler class.

```json
{
  "aicoderTools": 1,
  "id": "notes",
  "displayName": "Notes",
  "description": "Read and propose plain-text notes.",
  "tools": [
    {
      "name": "ReadNote",
      "description": "Read a note. Takes its absolute filePath.",
      "kind": "read",
      "parameters": [
        {
          "name": "filePath",
          "type": "filePath",
          "required": true,
          "description": "Absolute path of the note to read."
        }
      ]
    },
    {
      "name": "ProposeNote",
      "description": "Propose replacing a note with new content. The person reviews the edit.",
      "kind": "write",
      "parameters": [
        {
          "name": "filePath",
          "type": "filePath",
          "required": true,
          "description": "Absolute path of the note to change."
        },
        {
          "name": "content",
          "type": "string",
          "required": true,
          "description": "Full new content of the note."
        }
      ]
    }
  ]
}
```

The folder and `id` must match. See the [v1 contract reference](REFERENCE.md) for every field and limit.

## Handler

A handler is a concrete public class owned by your module, with a public no-argument constructor. It implements `java.util.function.Function<String,String>` (the helper base class does this for you): one JSON request in, one JSON response out. It is instantiated only after approval.

The optional helper file provides `AiCoderTools`, `ToolRequest` and `ToolResponse`, plus a JSON reader and writer. Copy it into the same package; it has no AI Coder dependency.

```java
package com.example.notes;

import java.nio.file.Files;

public final class NotesTools extends AiCoderTools {

    @Override
    protected ToolResponse call(ToolRequest request) throws Exception {
        return switch (request.tool()) {
            case "ReadNote" -> ToolResponse.text(
                    Files.readString(request.path("filePath")));
            case "ProposeNote" -> ToolResponse.create(
                    request.path("filePath"), request.string("content"));
            default -> ToolResponse.error("Unknown tool: " + request.tool());
        };
    }
}
```

A read or action may return text or an error; neither may return a proposal. Declare `kind: "action"` for changes outside files, such as a database update. AI Coder prompts before running an action, following the session's auto-accept rule, and cannot preview or undo its effects. A write must return a proposal; it must not write the file itself. If an exception escapes, AI Coder returns it as an error without a stack trace.

## Request and response

The request has fixed keys: `aicoderTools`, `tool`, `arguments`, `projectRoots` and `ext`. `tool` is the bare tool name. `arguments` holds only the declared parameters, and an omitted optional parameter is absent, not null. `ext` is always an object and is empty in v1. Map `arguments` and `ext` as maps, not fixed classes, and ignore fields you do not know, especially future additions under `ext`.

A read or action returns:

```json
{"text": "Note contents"}
```

A write returns an edit list:

```json
{"proposal": {"edits": [
  {"filePath": "/real/path/Note.txt", "oldString": "old", "newString": "new", "replaceAll": false}
]}}
```

or a create:

```json
{"proposal": {"create": {"filePath": "/real/path/New.txt", "content": "New note"}}}
```

`oldString` must match exactly and be unique unless `replaceAll` is true. Each proposed path must be one of the call's `filePath` arguments. AI Coder rechecks it and applies the proposal through the diff panel, in order, as one all-or-nothing patch. The handler never gets a write API.

An error returns:

```json
{"error": "No note at that path"}
```

## No dependency on AI Coder

Your module does not depend on AI Coder. If AI Coder is absent, the layer entries are inert: nothing reads the descriptor and the handler is never instantiated.

Optionally, declare a soft ordering hint in your manifest:

```text
OpenIDE-Module-Recommends: kiwi.ingenuity.aicoder.mcptools.v1
```

AI Coder provides that token. Do not use `OpenIDE-Module-Requires` for it; a hard requirement stops your module from enabling without AI Coder.

If your own UI needs to know whether AI Coder is present, look up its code name base with the NetBeans `Modules` API and check that it is enabled. The manifest token, not that lookup, is the contract.

## Handler rules

- Return a proposal for every write. Do not write, delete, move or rename files directly.
- Use only the paths in the request. AI Coder has already checked them, and checks them again before applying a proposal.
- Keep one handler per registration. Do not share a handler class between registrations, and do not use a lambda, proxy or shared factory.
- Keep the class in your own module and give it a public no-argument constructor.
- Treat every call as JSON in and JSON out. Unknown request fields and unknown response fields must not break the handler.
- A `url` argument is checked once, when the call is made. Your handler performs the fetch, so do not follow redirects to another host, and do not resolve the host again. Either refuse redirects, or check each redirect target against the same address rules before following it. A redirect or a second DNS lookup can reach an internal address that the first check would have refused.
