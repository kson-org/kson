import {after, afterEach, before, describe, it} from 'mocha';
import assert from 'assert';
import {spawnSync} from 'child_process';
import {cpSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'fs';
import {tmpdir} from 'os';
import {basename, extname, join} from 'path';
import {pathToFileURL} from 'url';
import {DiagnosticSeverity} from 'vscode-languageserver-protocol';
import {LanguageServerProcess} from './LanguageServerProcess.js';

interface LspServerConfig {
    command: string;
    args: string[];
    extensionToLanguage: Record<string, string>;
}

/** The server config fields Claude Code accepts; any other makes it skip the whole `.lsp.json` */
const LSP_SERVER_FIELDS = new Set([
    'command', 'extensionToLanguage', 'args', 'transport', 'env', 'initializationOptions', 'settings',
    'workspaceFolder', 'startupTimeout', 'shutdownTimeout', 'requestTimeout', 'restartOnCrash', 'maxRestarts',
    'diagnostics',
]);

const pluginDir = join(import.meta.dirname, '..');
const manifest = readJson(join(pluginDir, '.claude-plugin', 'plugin.json'));
const lspServers: Record<string, LspServerConfig> = readJson(join(pluginDir, '.lsp.json'));
const languageServerVersion: string = readJson(join(pluginDir, '..', '..', 'language-server-protocol', 'package.json')).version;

const isClaudeCliOnPath = spawnSync('claude', ['--version'], {shell: process.platform === 'win32'}).status === 0;

function readJson(path: string) {
    return JSON.parse(readFileSync(path, 'utf8'));
}

describe('Claude Code plugin', () => {
    it('should configure its language servers with only the fields Claude Code accepts', () => {
        for (const [name, config] of Object.entries(lspServers)) {
            assert.deepStrictEqual(Object.keys(config).filter(field => !LSP_SERVER_FIELDS.has(field)), [], `${name}: unknown fields`);
        }
    });

    it('should carry the version of the language server it bundles', () => {
        assert.strictEqual(manifest.version, languageServerVersion);
    });

    it('should serve only .kson files, since KSON cannot parse every .json file', () => {
        const extensions = Object.values(lspServers).flatMap(config => Object.keys(config.extensionToLanguage));
        assert.deepStrictEqual(extensions, ['.kson']);
    });

    (isClaudeCliOnPath ? it : it.skip)('should pass `claude plugin validate --strict` (needs the claude CLI on PATH)', () => {
        const result = spawnSync('claude', ['plugin', 'validate', '--strict', pluginDir], {
            encoding: 'utf8',
            shell: process.platform === 'win32',
        });
        assert.strictEqual(result.status, 0, result.stdout + result.stderr);
    });

    describe('language server', function () {
        this.timeout(60_000);

        let workDir: string;
        let server: LanguageServerProcess;

        before(() => workDir = mkdtempSync(join(tmpdir(), 'kson-claude-code-')));

        afterEach(() => server?.kill());

        after(() => rmSync(workDir, {recursive: true, force: true}));

        it('should start as configured from an installed copy and push syntax and schema diagnostics for .kson files', async () => {
            // Outside this repository, no node_modules can supply a package the bundle lacks
            const pluginRoot = join(workDir, 'plugin');
            cpSync(pluginDir, pluginRoot, {recursive: true, filter: source => basename(source) !== 'node_modules'});
            const expandPluginRoot = (value: string) => value.split('${CLAUDE_PLUGIN_ROOT}').join(pluginRoot);

            const workspace = join(workDir, 'workspace');
            mkdirSync(workspace);
            writeFileSync(
                join(workspace, '.kson-schema.kson'),
                '{"schemas": [{"fileMatch": ["settings.kson"], "schema": "settings.schema.kson"}]}'
            );
            writeFileSync(join(workspace, 'settings.schema.kson'), '{"properties": {"port": {"type": "integer"}}}');

            // Claude Code starts servers in the project, where a path relative to the working directory finds no bundle
            const {command, args, extensionToLanguage} = lspServers.kson;
            server = LanguageServerProcess.spawn(expandPluginRoot(command), args.map(expandPluginRoot), workspace);
            await server.initialize(workspace);

            const open = (fileName: string, text: string) => server.open({
                uri: pathToFileURL(join(workspace, fileName)).href,
                languageId: extensionToLanguage[extname(fileName)],
                text
            });

            assert.deepStrictEqual(await open('broken.kson', 'key: "value" extraValue'), [{
                range: {start: {line: 0, character: 13}, end: {line: 0, character: 23}},
                severity: DiagnosticSeverity.Error,
                source: 'kson',
                message: 'Unexpected trailing content. The previous content parsed as a complete KSON document.'
            }]);
            assert.deepStrictEqual(await open('settings.kson', 'port: "eighty"'), [{
                range: {start: {line: 0, character: 7}, end: {line: 0, character: 13}},
                severity: DiagnosticSeverity.Error,
                source: 'kson',
                message: "Property 'port': Expected one of: integer, but got: string"
            }]);
            assert.strictEqual(await server.shutdown(), 0);
        });
    });
});
