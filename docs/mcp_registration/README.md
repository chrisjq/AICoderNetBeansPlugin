[← Back to README](../../README.md)

# Custom MCP tools from other plugins

See also: [Using external tools](USING.md) · [Authoring an external tool](AUTHORING.md) · [v1 contract](REFERENCE.md)

Other NetBeans modules (NBMs) can register their own MCP tools. With the global switch on and the module approved, AI Coder lists each tool switched on for the session alongside its built-in tools. This is for NetBeans plugin authors who want to expose a small, project-aware action to an AI session, and for users who install such plugins.

## What a tool can do

| Kind | What it does |
|---|---|
| Read | Reads data and returns text. It never changes a file. |
| Write | Returns a proposed edit. AI Coder applies it through the diff panel, with the same Accept/Reject rules as a built-in write. |
| Action | Changes something outside files, such as a database. AI Coder asks before each call unless auto-accept is on. It cannot preview or undo the change. |

There is no kind that runs a command. A plugin cannot use this feature to start a process, run a build or execute a script.

## Safety model

- External tools are off by default. First turn on **Allow other plugins to register MCP tools** in **Options → AI Coder → External Plugins**, then approve the owning module, then switch on individual tools under **External Plugin Tools** in an MCP template or the session's **MCP Tools** tab.
- While the switch is off, nothing from other plugins is read or loaded. Turning it off removes their tools immediately.
- Approval is per module and fingerprint-based; a plugin update needs re-approval. Unapproved plugins are hidden from templates and sessions and cannot be used by any AI.
- Each tool starts off. MCP templates set switches for new sessions; session switches affect only that session. Each plugin has **All On** / **All Off** buttons. Config templates do not carry plugin switches.
- A riskier tool kind (**read < write < action**) clears its switch until it is enabled again. Saving drops switches for hidden tools; applying a template copies only currently approved tools.
- An external tool gets the same path checks, permission scope, file locks and persistence vetoes as a built-in tool. It cannot replace a built-in tool or another registration.
- An AI cannot approve a plugin while its session is restricted to project directories. If you turn that restriction off, the AI can write anywhere, including the IDE settings that hold approvals.
- Approving a plugin is a statement of trust. The plugin's code runs inside the IDE, so it can still read, write or connect however its own code chooses. The rules stop the assistant from misusing the tool; they do not sandbox the plugin.

## Pages

- [Using external tools](USING.md) — allow plugins, approve a module, understand its status, and switch on tools.
- [Authoring an external tool](AUTHORING.md) — layer entries, descriptor, handler and a complete example.
- [v1 contract reference](REFERENCE.md) — every field, type, limit and compatibility promise.
