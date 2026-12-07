import {afterEach, beforeEach, describe, it} from 'mocha';
import assert from 'assert';
import {mkdtempSync, rmSync, writeFileSync} from 'fs';
import {tmpdir} from 'os';
import {basename, join} from 'path';
import {URI} from 'vscode-uri';
import {
    ClientCapabilities,
    Disposable,
    InitializeError,
    InitializeParams,
    InitializeResult,
    ServerRequestHandler,
} from 'vscode-languageserver';
import {ConnectionStub, NOOP_DISPOSABLE} from './ConnectionStub.js';
import {startKsonServer} from '../startKsonServer.js';
import {createCommandExecutor} from '../core/commands/createCommandExecutor.node.js';
import {createSchemaProvider} from '../core/schema/createSchemaProvider.node.js';
import {PULL_DIAGNOSTICS_CAPABILITIES} from './TestHelpers.js';

/**
 * A {@link ConnectionStub} that also accepts the lifecycle and workspace registrations
 * {@link startKsonServer} makes, capturing its initialize handler so tests can run the handshake.
 */
class ServerConnectionStub extends ConnectionStub {
    public initializeHandler: ServerRequestHandler<InitializeParams, InitializeResult, never, InitializeError>;

    override onInitialize(handler: ServerRequestHandler<InitializeParams, InitializeResult, never, InitializeError>): Disposable {
        this.initializeHandler = handler;
        return NOOP_DISPOSABLE;
    }

    // Registered by startKsonServer, but not exercised by these tests
    override onInitialized(): Disposable {
        return NOOP_DISPOSABLE;
    }

    override onRequest(): Disposable {
        return NOOP_DISPOSABLE;
    }

    override onDidChangeWatchedFiles(): Disposable {
        return NOOP_DISPOSABLE;
    }

    override onDidChangeConfiguration(): Disposable {
        return NOOP_DISPOSABLE;
    }

    override listen(): void {
    }

    async requestInitialize(capabilities: ClientCapabilities = {}, workspaceFolder?: string): Promise<InitializeResult> {
        const workspaceFolders = workspaceFolder
            ? [{uri: URI.file(workspaceFolder).toString(), name: basename(workspaceFolder)}]
            : undefined;
        return await this.initializeHandler(
            {processId: null, rootUri: null, capabilities, workspaceFolders},
            {} as any, {} as any, undefined
        ) as InitializeResult;
    }
}

describe('startKsonServer', () => {
    it('should declare quotes, newline and space as completion trigger characters', async () => {
        const connection = new ServerConnectionStub();
        startKsonServer(connection, async () => undefined, createCommandExecutor);

        const {capabilities} = await connection.requestInitialize();

        assert.deepStrictEqual(capabilities.completionProvider?.triggerCharacters, ['"', "'", '\n', ' ']);
    });

    it('should advertise pull diagnostics to a client that can pull them', async () => {
        const connection = new ServerConnectionStub();
        startKsonServer(connection, async () => undefined, createCommandExecutor);

        const {capabilities} = await connection.requestInitialize(PULL_DIAGNOSTICS_CAPABILITIES);

        assert.deepStrictEqual(
            capabilities.diagnosticProvider,
            {identifier: 'kson', interFileDependencies: false, workspaceDiagnostics: false}
        );
    });

    it('should not advertise pull diagnostics to a client that cannot pull them', async () => {
        const connection = new ServerConnectionStub();
        startKsonServer(connection, async () => undefined, createCommandExecutor);

        const {capabilities} = await connection.requestInitialize({});

        assert.strictEqual(capabilities.diagnosticProvider, undefined);
    });

    describe('schema changes', () => {
        const SCHEMA_CONFIGURATION = 'schemas: [{ fileMatch: ["settings.kson"], schema: "settings.schema.kson" }]';
        const INTEGER_PORT_SCHEMA = 'properties: { port: { type: integer } }';
        const STRING_PORT_SCHEMA = 'properties: { port: { type: string } }';
        const PORT_IS_NOT_AN_INTEGER = "Property 'port': Expected one of: integer, but got: string";

        let workspace: string;
        let connection: ServerConnectionStub;

        beforeEach(() => workspace = mkdtempSync(join(tmpdir(), 'kson-server-')));

        afterEach(() => rmSync(workspace, {recursive: true, force: true}));

        /** Starts a server, for a client that cannot pull diagnostics, in a workspace holding `files` */
        async function startServerWith(files: Record<string, string>) {
            for (const [fileName, text] of Object.entries(files)) {
                write(fileName, text);
            }
            connection = new ServerConnectionStub();
            startKsonServer(connection, createSchemaProvider, createCommandExecutor);
            await connection.requestInitialize({}, workspace);
        }

        function write(fileName: string, text: string) {
            writeFileSync(join(workspace, fileName), text);
        }

        function uriOf(fileName: string): string {
            return URI.file(join(workspace, fileName)).toString();
        }

        function open(fileName: string, text: string) {
            connection.didOpenHandler({textDocument: {uri: uriOf(fileName), languageId: 'kson', version: 1, text}});
        }

        /** Writes a file and reports the edit as Claude Code does for a file it has not opened yet: by opening it, then saving it */
        function edit(fileName: string, text: string) {
            write(fileName, text);
            open(fileName, text);
            connection.didSaveHandler({textDocument: {uri: uriOf(fileName)}});
        }

        /** The file name and messages of each diagnostics notification published so far */
        function publishedDiagnostics() {
            return connection.publishedDiagnostics.map(({uri, diagnostics}) =>
                [basename(URI.parse(uri).fsPath), diagnostics.map(diagnostic => diagnostic.message)]
            );
        }

        it('should re-check open documents when a schema is saved with new content', async () => {
            await startServerWith({
                '.kson-schema.kson': SCHEMA_CONFIGURATION,
                'settings.schema.kson': INTEGER_PORT_SCHEMA,
            });
            open('settings.kson', 'port: "eighty"');

            edit('settings.schema.kson', STRING_PORT_SCHEMA);

            assert.deepStrictEqual(publishedDiagnostics(), [
                ['settings.kson', [PORT_IS_NOT_AN_INTEGER]],
                ['settings.schema.kson', []],
                ['settings.kson', []],
                ['settings.schema.kson', []],
            ]);
        });

        it('should re-check open documents when the schema configuration is saved with a new mapping', async () => {
            await startServerWith({'settings.schema.kson': INTEGER_PORT_SCHEMA});
            open('settings.kson', 'port: "eighty"');

            edit('.kson-schema.kson', SCHEMA_CONFIGURATION);

            assert.deepStrictEqual(publishedDiagnostics(), [
                ['settings.kson', []],
                ['.kson-schema.kson', []],
                ['settings.kson', [PORT_IS_NOT_AN_INTEGER]],
                ['.kson-schema.kson', []],
            ]);
        });

        it('should re-check nothing when a document under a schema is saved', async () => {
            await startServerWith({
                '.kson-schema.kson': SCHEMA_CONFIGURATION,
                'settings.schema.kson': INTEGER_PORT_SCHEMA,
            });

            edit('settings.kson', 'port: "eighty"');

            assert.deepStrictEqual(publishedDiagnostics(), [['settings.kson', [PORT_IS_NOT_AN_INTEGER]]]);
        });
    });
});
