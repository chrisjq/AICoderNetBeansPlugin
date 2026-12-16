[← Back to README](../../README.md)

# Using external tools

See also: [Custom MCP tools](README.md) · [v1 contract](REFERENCE.md) · How-to: [Limit session access](../howto/LIMIT_ACCESS.md)

External tools come from other NetBeans modules. A module can register one or more tool sets. You allow external plugins, approve the module once, then choose which registrations each session may use.

## Allowing plugins

First, open **Options → AI Coder → External Plugins** and tick **Allow other plugins to register MCP tools**. It is off by default.

While the switch is off, nothing from other plugins is read or loaded. The module list, approvals and session checkboxes are hidden. Turning it off removes their tools immediately. Approvals and per-registration settings are kept, so turning it back on restores them; anything whose fingerprint changed in the meantime returns to pending.

## Approving a module

With the switch on, open **Options → AI Coder → External Plugins**. The tab lists each discovered module by display name, with its code name base and its registrations. Each registration shows its tools, their kinds and their parameter types.

**Approve** and **Revoke** only change the panel. The approval is saved when you press **Apply** or **OK**. **Cancel** changes nothing.

An AI cannot approve a plugin while its session is restricted to project directories. If you turn that restriction off, the AI can write anywhere, including the IDE settings that hold approvals.

A plugin's `url` tools are only as safe as the plugin's own fetch code, which is part of what you approve.

| Status | Meaning |
|---|---|
| Pending | The module is valid but has not been approved. Its tools are not offered to any session. |
| Approved | The module matches the approval. Its registrations can be switched on per session. |
| Changed since approval | A registration, handler class, module version or module JAR changed after approval. Its tools are hidden until you approve the module again. |
| Invalid | A descriptor is invalid. The reason is shown, and nothing from that registration is loaded. |
| Module disabled | The owning module is disabled in the IDE. Its tools are unavailable until it is enabled again. |

A module with no registration is not listed. An invalid descriptor is listed with its reason.

## Re-approval

Any of these changes returns the whole owning module to **Changed since approval**:

- adding, removing or editing a registration;
- changing a descriptor, including its descriptions;
- changing the handler class;
- installing a module update that changes its specification or implementation version or its JAR.

Approve the module again after checking the new tools and parameters. Until then, its tools are absent from every session.

## Enabling a registration

Approval does not switch anything on. Each registration has its own checkbox in **⚙ > Session Configuration > MCP Tools**, under the owning module. It is off by default. An **MCP template** carries the same switches, so a template can pre-enable registrations for sessions created from it.

A tool is listed and callable only when all of these hold:

- the global switch is on;
- the owning module is enabled;
- its descriptor is valid;
- its approval matches the current module and registrations;
- the registration is enabled for the session.

If any condition fails, the tool is absent from the tool list. A call to it is refused.

External tools are not offered to Ollama (Local) sessions.

## Changes proposed by tools

A write tool does not change files directly. Its proposed change opens in the review diff, labelled with the tool and plugin name. You accept or reject it there.

An **action** tool changes something outside files, such as a database or service. AI Coder shows an **Allow/Deny** prompt with the tool description and arguments before each call, following the session's auto-accept rule. A denied call never runs. AI Coder cannot preview or undo these changes. Actions return text or an error.

Older AI Coder versions that do not support `action` show registrations containing action tools as invalid; the plugin itself still loads.

## Timeouts and suspension

Actions use the 120-second write timeout. A tool that times out is suspended: a write or action tool on its first timeout, a read tool after three timeouts in a row. Its calls are refused until you press **Apply** in **Options → AI Coder → External Plugins**, which clears all suspensions.

## In GetInstructions

When the switch is on and a registration is enabled, its tools appear in **GetInstructions** in their own section, titled with the registration's display name and marked as an external plugin. The section is built from the descriptor, so it describes the tools the session can actually call.
