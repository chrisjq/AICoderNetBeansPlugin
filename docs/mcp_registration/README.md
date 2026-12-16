[← Back to README](../../README.md)

# Custom MCP tools from other plugins

See also: [Using external tools](USING.md) · [Authoring an external tool](AUTHORING.md) · [v1 contract](REFERENCE.md)

Other NetBeans modules (NBMs) can register their own MCP tools. With the switch on, AI Coder lists an approved registration with the session's other tools, and the assistant can call it like any built-in tool. This is for NetBeans plugin authors who want to expose a small, project-aware action to an AI session, and for users who install such plugins.

## What a tool can do

| Kind | What it does |
|---|---|
| Read | Reads data and returns text. It never changes a file. |
| Write | Returns a proposed edit. AI Coder applies it through the diff panel, with the same Accept/Reject rules as a built-in write. |
| Action | Changes something outside files, such as a database. AI Coder asks before each call unless auto-accept is on. It cannot preview or undo the change. |

There is no kind that runs a command. A plugin cannot use this feature to start a process, run a build or execute a script.

## Safety model

- External tools are off by default. First turn on **Allow other plugins to register MCP tools** in **Options → AI Coder → External Plugins**, then approve the owning module, then switch each registration on per session or per template.
- While the switch is off, nothing from other plugins is read or loaded. Turning it off removes their tools immediately.
- Approval is per module. Enablement is per registration and is off by default.
- An external tool gets the same path checks, permission scope, file locks and persistence vetoes as a built-in tool. It cannot replace a built-in tool or another registration.
- An AI cannot approve a plugin while its session is restricted to project directories. If you turn that restriction off, the AI can write anywhere, including the IDE settings that hold approvals.
- Approving a plugin is a statement of trust. The plugin's code runs inside the IDE, so it can still read, write or connect however its own code chooses. The rules stop the assistant from misusing the tool; they do not sandbox the plugin.

## Pages

- [Using external tools](USING.md) — allow plugins, approve a module, understand its status, and enable registrations.
- [Authoring an external tool](AUTHORING.md) — layer entries, descriptor, handler and a complete example.
- [v1 contract reference](REFERENCE.md) — every field, type, limit and compatibility promise.
