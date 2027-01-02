# KSON plugin for Claude Code

A [Claude Code](https://code.claude.com/docs/en/plugins/code-intelligence) plugin that shows Claude the diagnostics the
[KSON language server](../../language-server-protocol) reports for the `.kson` files it edits: syntax errors, and schema
violations in files that a `.kson-schema.kson` at the project root maps to a schema.

## Requirements

- Node.js, with `node` on your `PATH`

## Use

The plugin runs the language server from a bundle in `dist/`. From the repository root, build it:

```shell
./gradlew tooling:lsp-clients:npm_run_buildClaudeCode
```

Then start Claude Code with the plugin:

```shell
claude --plugin-dir tooling/lsp-clients/claude-code
```

Distributing the built plugin is not set up yet.

## Limitations

- `.kson` files only: the server would report errors on `.json` files KSON can't parse, such as a `tsconfig.json` with
  comments.
- Claude Code shows the model diagnostics only when the Bash tool is available.
- Diagnostics for a turn's last edit may arrive after the model has finished.

## Development

This task runs the tests of every LSP client, this plugin's included:

```shell
./gradlew tooling:lsp-clients:npm_run_test
```

The test that runs `claude plugin validate` is skipped when the `claude` CLI is not on your `PATH`.
