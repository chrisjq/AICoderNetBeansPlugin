# AI Coder external MCP tools sample

This standalone NetBeans module demonstrates a read tool and a reviewed write proposal. It has no dependency on AI Coder and is not included in the root build.

From this directory, run:

```sh
mvn clean package
```

Install the generated NBM from `target/` using NetBeans' Plugins manager. In **Options → AI Coder → MCP Tools → External plugins**, approve the sample module. Then enable its **notes** registration in the session's MCP tool settings. External tools must be available and enabled in AI Coder for this to work.

Copy `AiCoderTools.java` into your own module's handler package and adapt the layer entry and descriptor.
