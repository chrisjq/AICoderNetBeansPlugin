# AI Coder external MCP tools sample

This standalone NetBeans module demonstrates a read tool, a reviewed write proposal and an action tool. It has no dependency on AI Coder and is not included in the root build.

From this directory, run:

```sh
mvn clean package
```

Install the generated NBM from `target/` using NetBeans' Plugins manager. In **Options → AI Coder → External Plugins**, approve the sample module. Then enable its **notes** registration in the session's MCP tool settings. External tools must be available and enabled in AI Coder for this to work.

The `notes_SaveNote` action stores its required `note` string in the sample module's Java preferences and returns a note count. AI Coder asks you to allow each call unless the session's auto-accept rule allows it automatically. It cannot preview or undo this change. Older AI Coder versions that do not support `action` show this registration as invalid.

The sample labels its text so you can see where each UI value comes from:

| UI place | Source in the sample |
|---|---|
| Options → AI Coder → External Plugins | The module name from `OpenIDE-Module-Name`, then the registration's `displayName`, then its tools. |
| Session settings → External plugins | The registration's `displayName`, `id`, `description` and tools from `NotesTools.tools.json`. |
| The model's tool list | The wire name `notes_CountLines` (registration id + tool name) and that tool's `description`. |

Changing the descriptor changes the approval fingerprint, so approve the module again after installing the changed sample.

Copy `AiCoderTools.java` into your own module's handler package and adapt the layer entry and descriptor.
