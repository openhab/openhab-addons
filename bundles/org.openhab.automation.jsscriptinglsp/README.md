# JavaScript Language Server

This optional automation add-on provides language-server support for openHAB
JavaScript rules. Its service ID is `org.openhab.lsp.javascript`.

The authenticated WebSocket endpoint is available at
`/ws/jsscriptinglsp` when enabled. It uses the existing openHAB HTTP(S) listener
and authentication; it does not open a separate port. The initial
implementation supports LSP initialization, full document synchronization,
JavaScript syntax diagnostics using the installed JavaScript scripting
engine, and type-backed completion and hover using the openhab-js declarations.
The optional language-service resources include the TypeScript compiler and
the declarations from the version used by the JavaScript scripting add-on.

## Installation dependencies

The add-on's Karaf feature declares dependencies on JavaScript Scripting,
the core WebSocket and LSP4J features, and the required GraalJS runtime bundles.
Copying the add-on JAR directly into the `addons` directory does not install
these dependencies.
For manual JAR testing, install the JavaScript Scripting add-on and ensure
the WebSocket and LSP4J features are available in the openHAB runtime.
The JavaScript Scripting feature can also be installed from the openHAB console
with `feature:install openhab-automation-jsscripting`.

The endpoint accepts JavaScript source for parsing only; it does not execute
rule content. Completion and hover analyze document text with the TypeScript
language service in a restricted GraalJS context; they do not execute it.
The language service warms up in the background when a document is opened.
Requests made before warm-up completes may take longer.
The WebSocket connection closes after five minutes of inactivity; clients
should send WebSocket keepalives while idle.
Syntax errors can also be logged by the JavaScript scripting engine, including
excerpts of the editor source.
