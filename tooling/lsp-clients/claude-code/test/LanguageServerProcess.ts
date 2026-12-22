import {ChildProcessWithoutNullStreams, spawn} from 'child_process';
import {basename} from 'path';
import {pathToFileURL} from 'url';
import {
    createProtocolConnection,
    Diagnostic,
    DidOpenTextDocumentNotification,
    ExitNotification,
    InitializedNotification,
    InitializeRequest,
    ProtocolConnection,
    PublishDiagnosticsNotification,
    PublishDiagnosticsParams,
    ShutdownRequest,
    StreamMessageReader,
    StreamMessageWriter,
} from 'vscode-languageserver-protocol/node';

export interface OpenedDocument {
    uri: string;
    languageId: string;
    text: string;
}

export class LanguageServerProcess {
    private readonly exitCode: Promise<number | null>;
    private readonly diagnosticsWaiters = new Map<string, (params: PublishDiagnosticsParams) => void>();
    private stderr = '';
    private failure?: Error;

    private constructor(private readonly child: ChildProcessWithoutNullStreams, private readonly connection: ProtocolConnection) {
        this.exitCode = new Promise(resolve => {
            child.once('error', error => {
                this.failure = error;
                resolve(null);
            });
            child.once('exit', resolve);
        });
        child.stderr.setEncoding('utf8').on('data', (chunk: string) => this.stderr += chunk);

        // A reader error means the server wrote something other than the protocol to stdout
        connection.onError(([error]) => {
            this.failure = error;
            child.kill();
        });
        connection.onNotification(PublishDiagnosticsNotification.type, params => {
            this.diagnosticsWaiters.get(params.uri)?.(params);
        });
        connection.listen();
    }

    static spawn(command: string, args: string[], workingDirectory: string): LanguageServerProcess {
        const child = spawn(command, args, {cwd: workingDirectory});
        return new LanguageServerProcess(child, createProtocolConnection(
            new StreamMessageReader(child.stdout),
            new StreamMessageWriter(child.stdin)
        ));
    }

    async initialize(workspaceFolder: string): Promise<void> {
        const uri = pathToFileURL(workspaceFolder).href;
        await this.whileRunning(
            this.connection.sendRequest(InitializeRequest.type, {
                processId: process.pid,
                rootUri: uri,
                workspaceFolders: [{uri, name: basename(workspaceFolder)}],
                capabilities: {textDocument: {publishDiagnostics: {}}},
            }),
            'answering initialize'
        );
        await this.connection.sendNotification(InitializedNotification.type, {});
    }

    async open(document: OpenedDocument): Promise<Diagnostic[]> {
        const published = new Promise<PublishDiagnosticsParams>(resolve => this.diagnosticsWaiters.set(document.uri, resolve));
        await this.connection.sendNotification(DidOpenTextDocumentNotification.type, {
            textDocument: {...document, version: 1}
        });
        return (await this.whileRunning(published, `publishing diagnostics for ${document.uri}`)).diagnostics;
    }

    async shutdown(): Promise<number | null> {
        await this.whileRunning(this.connection.sendRequest(ShutdownRequest.type), 'answering shutdown');
        await this.connection.sendNotification(ExitNotification.type);
        return this.exitCode;
    }

    async kill(): Promise<void> {
        this.child.kill();
        await this.exitCode;
    }

    private whileRunning<T>(operation: Promise<T>, purpose: string): Promise<T> {
        const stopped = this.exitCode.then(code => {
            throw new Error(
                `The language server stopped (exit code ${code}) before ${purpose}` +
                (this.failure ? `: ${this.failure.message}` : '') +
                `\nstderr:\n${this.stderr}`
            );
        });
        return Promise.race([operation, stopped]);
    }
}
