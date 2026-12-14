// @vitest-environment happy-dom
import { describe, it, expect, beforeEach } from 'vitest';
import { KsonLspBridge, type KsonLspBridgeOptions, type ServerCapabilities } from './KsonLspBridge.js';
import { editor as monacoStubEditor, languages as monacoStubLanguages } from '../test/monacoStub.js';

/**
 * Stub worker that captures posted messages and lets tests respond to them.
 * Mirrors the helper in JsonRpcConnection.test.ts.
 */
class WorkerStub {
    readonly posted: Array<{ jsonrpc: string; id?: number; method: string; params?: unknown }> = [];
    onmessage: ((event: MessageEvent) => void) | null = null;

    postMessage(message: unknown): void {
        this.posted.push(message as never);
    }

    /** Resolve every initialize request that's been posted so far. */
    respondToInitialize(): void {
        for (const msg of this.posted) {
            if (msg.method === 'initialize' && msg.id !== undefined) {
                this.onmessage?.({ data: { jsonrpc: '2.0', id: msg.id, result: { capabilities: {} } } } as MessageEvent);
            }
        }
    }

    /** Resolve every posted request for `method` with the given result. */
    respondTo(method: string, result: unknown = null): void {
        for (const msg of this.posted) {
            if (msg.method === method && msg.id !== undefined) {
                this.onmessage?.({ data: { jsonrpc: '2.0', id: msg.id, result } } as MessageEvent);
            }
        }
    }
}

interface InitializeParams {
    capabilities: { workspace?: { diagnostics?: { refreshSupport?: boolean } } };
    initializationOptions?: KsonLspBridgeOptions['initializationOptions'];
}

/** Run initialize() with the given options and return the params posted on the wire. */
async function captureInitializeParams(options?: KsonLspBridgeOptions): Promise<InitializeParams> {
    const worker = new WorkerStub();
    const bridge = new KsonLspBridge(worker as unknown as Worker);
    const promise = bridge.initialize(options);
    worker.respondToInitialize();
    await promise;
    const init = worker.posted.find((m) => m.method === 'initialize');
    return init!.params as InitializeParams;
}

describe('KsonLspBridge.initialize — enableBundledSchemas defaulting', () => {
    let worker: WorkerStub;

    beforeEach(() => {
        worker = new WorkerStub();
    });

    it('infers enableBundledSchemas=true when bundledSchemas is non-empty and the flag is omitted', async () => {
        const params = await captureInitializeParams({
            initializationOptions: {
                bundledSchemas: [{ fileExtension: 'kson', schemaContent: '{}' }],
            },
        });

        expect(params.initializationOptions?.enableBundledSchemas).toBe(true);
        expect(params.initializationOptions?.bundledSchemas).toHaveLength(1);
    });

    it('infers enableBundledSchemas=false when bundledSchemas is empty and the flag is omitted', async () => {
        const params = await captureInitializeParams({
            initializationOptions: { bundledSchemas: [] },
        });

        expect(params.initializationOptions?.enableBundledSchemas).toBe(false);
    });

    it('honors an explicit enableBundledSchemas=false even with non-empty bundledSchemas', async () => {
        const params = await captureInitializeParams({
            initializationOptions: {
                bundledSchemas: [{ fileExtension: 'kson', schemaContent: '{}' }],
                enableBundledSchemas: false,
            },
        });

        expect(params.initializationOptions?.enableBundledSchemas).toBe(false);
    });

    it('honors an explicit enableBundledSchemas=true with empty bundledSchemas', async () => {
        const params = await captureInitializeParams({
            initializationOptions: {
                bundledSchemas: [],
                enableBundledSchemas: true,
            },
        });

        expect(params.initializationOptions?.enableBundledSchemas).toBe(true);
    });

    it('omits enableBundledSchemas entirely when initializationOptions is undefined', async () => {
        // No options passed at all — nothing to infer from, so the field stays absent.
        const promise = new KsonLspBridge(worker as unknown as Worker).initialize();
        worker.respondToInitialize();
        await promise;

        const init = worker.posted.find((m) => m.method === 'initialize');
        const params = init!.params as { initializationOptions?: unknown };
        expect(params.initializationOptions).toBeUndefined();
    });

    it('infers enableBundledSchemas=false when bundledSchemas is absent and the flag is omitted', async () => {
        const params = await captureInitializeParams({
            initializationOptions: { bundledMetaSchemas: [] },
        });

        // Inference only fires when initializationOptions is provided; treat absent
        // bundledSchemas as "no schemas" → false.
        expect(params.initializationOptions?.enableBundledSchemas).toBe(false);
    });
});

describe('KsonLspBridge.initialize — client capabilities', () => {
    it('declares support for the diagnostic refresh request, which it answers by pulling again', async () => {
        const params = await captureInitializeParams();

        expect(params.capabilities.workspace?.diagnostics?.refreshSupport).toBe(true);
    });
});

describe('KsonLspBridge.registerLspCommands — format indentation injection', () => {
    const TARGET_URI = 'file:///doc.kson';

    beforeEach(() => {
        monacoStubEditor.__reset();
    });

    /**
     * Attach a bridge to a fake editor so the server's commands get registered,
     * and register the target model (tabs, size 4) that those commands address.
     */
    function registerServerCommands(commands: string[]): { worker: WorkerStub; bridge: KsonLspBridge } {
        const worker = new WorkerStub();
        const bridge = new KsonLspBridge(worker as unknown as Worker);
        const model = {
            uri: { toString: () => TARGET_URI },
            getValue: () => '',
            onDidChangeContent: () => ({ dispose: () => {} }),
            getOptions: () => ({ insertSpaces: false, tabSize: 4 }),
        };
        monacoStubEditor.__setModel(TARGET_URI, model);
        bridge.attachToEditor(
            { getModel: () => model } as unknown as Parameters<KsonLspBridge['attachToEditor']>[0],
            'kson',
            { executeCommandProvider: { commands } } as ServerCapabilities,
        );
        return { worker, bridge };
    }

    it('injects the target model insertSpaces/tabSize into a format command', async () => {
        const { worker, bridge } = registerServerCommands(['kson.plainFormat']);

        const handler = monacoStubEditor.__getCommand('kson.plainFormat');
        expect(handler).toBeDefined();
        const pending = handler!(null, { documentUri: TARGET_URI, formattingStyle: 'plain' });
        worker.respondTo('workspace/executeCommand');
        await pending;

        const exec = worker.posted.find((m) => m.method === 'workspace/executeCommand');
        expect(exec?.params).toEqual({
            command: 'kson.plainFormat',
            arguments: [{
                documentUri: TARGET_URI,
                formattingStyle: 'plain',
                insertSpaces: false,
                tabSize: 4,
            }],
        });

        bridge.dispose();
    });

    it('falls back to spaces/tabSize 2 when the target model is not resolvable', async () => {
        const { worker, bridge } = registerServerCommands(['kson.plainFormat']);

        // documentUri addresses a model that was never registered → getModel returns null.
        const handler = monacoStubEditor.__getCommand('kson.plainFormat');
        const pending = handler!(null, { documentUri: 'file:///untracked.kson', formattingStyle: 'plain' });
        worker.respondTo('workspace/executeCommand');
        await pending;

        const exec = worker.posted.find((m) => m.method === 'workspace/executeCommand');
        expect(exec?.params).toEqual({
            command: 'kson.plainFormat',
            arguments: [{
                documentUri: 'file:///untracked.kson',
                formattingStyle: 'plain',
                insertSpaces: true,
                tabSize: 2,
            }],
        });

        bridge.dispose();
    });

    it('passes a non-format command through without injecting indentation', async () => {
        const { worker, bridge } = registerServerCommands(['kson.associateSchema']);

        const handler = monacoStubEditor.__getCommand('kson.associateSchema');
        expect(handler).toBeDefined();
        const pending = handler!(null, { documentUri: TARGET_URI, schemaPath: 'config' });
        worker.respondTo('workspace/executeCommand');
        await pending;

        const exec = worker.posted.find((m) => m.method === 'workspace/executeCommand');
        expect(exec?.params).toEqual({
            command: 'kson.associateSchema',
            arguments: [{ documentUri: TARGET_URI, schemaPath: 'config' }],
        });

        bridge.dispose();
    });
});

describe('KsonLspBridge.registerCompletionProvider — completion context', () => {
    it('sends how completion was triggered, so the server can tell a typed character from invocation', async () => {
        const worker = new WorkerStub();
        const bridge = new KsonLspBridge(worker as unknown as Worker);
        const model = {
            uri: { toString: () => 'file:///doc.kson' },
            getValue: () => 'server:\n  ',
            onDidChangeContent: () => ({ dispose: () => {} }),
            getWordAtPosition: () => null,
        };
        bridge.attachToEditor(
            { getModel: () => model } as unknown as Parameters<KsonLspBridge['attachToEditor']>[0],
            'kson',
            { completionProvider: { triggerCharacters: ['\n'] } } as ServerCapabilities,
        );

        // Enter was pressed and auto-indent followed: Monaco reports the '\n' trigger character
        const provider = monacoStubLanguages.__getCompletionProvider('kson');
        expect(provider).toBeDefined();
        const pending = provider!.provideCompletionItems(
            model, { lineNumber: 2, column: 3 }, { triggerKind: 1, triggerCharacter: '\n' },
        );
        worker.respondTo('textDocument/completion');
        await pending;

        const request = worker.posted.find((m) => m.method === 'textDocument/completion');
        expect(request?.params).toEqual({
            textDocument: { uri: 'file:///doc.kson' },
            position: { line: 1, character: 2 },
            context: { triggerKind: 2, triggerCharacter: '\n' },
        });

        bridge.dispose();
    });
});

describe('KsonLspBridge.registerOnTypeFormattingProvider', () => {
    const model = {
        uri: { toString: () => 'file:///doc.kson' },
        getValue: () => '- one: val\n',
        onDidChangeContent: () => ({ dispose: () => {} }),
    };

    function attach(capabilities: ServerCapabilities) {
        const worker = new WorkerStub();
        const bridge = new KsonLspBridge(worker as unknown as Worker);
        bridge.attachToEditor(
            { getModel: () => model } as unknown as Parameters<KsonLspBridge['attachToEditor']>[0],
            'kson',
            capabilities,
        );
        return { worker, bridge };
    }

    it('triggers on the characters the server advertises and asks the server for edits', async () => {
        const { worker, bridge } = attach({
            documentOnTypeFormattingProvider: { firstTriggerCharacter: '\n', moreTriggerCharacter: ['-'] },
        });

        const provider = monacoStubLanguages.__getOnTypeFormattingProvider('kson');
        expect(provider?.autoFormatTriggerCharacters).toEqual(['\n', '-']);

        // ENTER after `- one: val` leaves the cursor at the start of line 2 (Monaco counts from 1)
        const pending = provider!.provideOnTypeFormattingEdits(
            model, { lineNumber: 2, column: 1 }, '\n', { tabSize: 2, insertSpaces: true },
        );
        worker.respondTo('textDocument/onTypeFormatting');
        await pending;

        const request = worker.posted.find((m) => m.method === 'textDocument/onTypeFormatting');
        expect(request?.params).toEqual({
            textDocument: { uri: 'file:///doc.kson' },
            position: { line: 1, character: 0 },
            ch: '\n',
            options: { tabSize: 2, insertSpaces: true },
        });

        bridge.dispose();
    });

    it('does not register when the server does not advertise on-type formatting', () => {
        const { bridge } = attach({});

        expect(monacoStubLanguages.__getOnTypeFormattingProvider('kson')).toBeUndefined();

        bridge.dispose();
    });
});
