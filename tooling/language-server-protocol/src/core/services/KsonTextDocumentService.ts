import {
    ClientCapabilities,
    Connection,
    SemanticTokens,
    TextEdit,
    SemanticTokensParams,
    DocumentFormattingParams,
    DocumentOnTypeFormattingParams,
    Diagnostic,
    DocumentDiagnosticParams,
    DocumentDiagnosticReport,
    DocumentHighlight,
    DocumentHighlightParams,
    DocumentSymbol,
    DocumentSymbolParams,
    CodeLens,
    CodeLensParams,
    ExecuteCommandParams,
    Hover,
    HoverParams,
    CompletionList,
    CompletionParams,
    DefinitionParams,
    DefinitionLink,
    FoldingRange,
    FoldingRangeParams,
    SelectionRange,
    SelectionRangeParams,
} from 'vscode-languageserver';
import {KsonDocument} from '../document/KsonDocument.js';
import {KsonDocumentsManager} from '../document/KsonDocumentsManager.js';
import {FormattingService} from '../features/FormattingService.js';
import {DiagnosticService} from '../features/DiagnosticService.js';
import {SemanticTokensService} from '../features/SemanticTokensService.js';
import {CodeLensService} from '../features/CodeLensService.js';
import {DocumentHighlightService} from '../features/DocumentHighlightService.js';
import {DocumentSymbolService} from '../features/DocumentSymbolService.js';
import {HoverService} from '../features/HoverService.js';
import {CompletionService} from '../features/CompletionService.js';
import {DefinitionService} from '../features/DefinitionService.js';
import {FoldingRangeService} from '../features/FoldingRangeService.js';
import {SelectionRangeService} from '../features/SelectionRangeService.js';
import {CommandExecutorBase} from '../commands/CommandExecutor.base.js';
import { CommandExecutorFactory } from '../commands/CommandExecutorFactory.js';
import {
    fromWireCommandId,
    toWireCommandId,
} from '../commands/CommandType.js';
import {KsonSettings, ksonSettingsWithDefaults} from '../KsonSettings.js';
import {FormatOptions, IndentType} from 'kson';


/**
 * This is the coordinator for all the service classes.
 */
export class KsonTextDocumentService {
    private connection!: Connection;

    readonly clientPullsDiagnostics: boolean;

    private readonly clientSupportsDiagnosticsRefresh: boolean;

    private readonly formattingService: FormattingService;
    private diagnosticService: DiagnosticService;
    private semanticTokensService: SemanticTokensService;
    private codeLensService: CodeLensService;
    private documentHighlightService: DocumentHighlightService;
    private documentSymbolService: DocumentSymbolService;
    private hoverService: HoverService;
    private completionService: CompletionService;
    private definitionService: DefinitionService;
    private foldingRangeService: FoldingRangeService;
    private selectionRangeService: SelectionRangeService;
    private commandExecutor!: CommandExecutorBase;
    private configuration: Required<KsonSettings>;

    /**
     * @param clientCapabilities What the client declared on initialize; a capability it leaves out
     *   counts as unsupported.
     */
    constructor(
        private documentManager: KsonDocumentsManager,
        private createCommandExecutor: CommandExecutorFactory,
        private workspaceRoot: string | null = null,
        private distributionId: string,
        clientCapabilities: ClientCapabilities
    ) {
        this.formattingService = new FormattingService();
        this.diagnosticService = new DiagnosticService(distributionId);
        this.clientPullsDiagnostics = clientCapabilities.textDocument?.diagnostic !== undefined;
        this.clientSupportsDiagnosticsRefresh = clientCapabilities.workspace?.diagnostics?.refreshSupport === true;
        this.semanticTokensService = new SemanticTokensService();
        this.codeLensService = new CodeLensService();
        this.documentHighlightService = new DocumentHighlightService();
        this.documentSymbolService = new DocumentSymbolService();
        this.hoverService = new HoverService();
        this.completionService = new CompletionService(
            clientCapabilities.textDocument?.completion?.completionItem?.snippetSupport ?? false
        );
        this.definitionService = new DefinitionService();
        this.foldingRangeService = new FoldingRangeService();
        this.selectionRangeService = new SelectionRangeService();

        // Default configuration
        this.configuration = ksonSettingsWithDefaults();

        this.keepClientDiagnosticsCurrent();
    }

    /**
     * Connects the document service to a given {@link Connection} instance.
     * This method initializes the language features (e.g., formatting, semantic tokens, diagnostics)
     * provided by the {@link KsonTextDocumentService} by binding them to the LSP connection.
     *
     * @param connection - The {@link Connection} instance used to register language features and log messages.
     *
     * @remarks
     * This method should be called after creating an instance of {@link KsonTextDocumentService}.
     * It ensures that the necessary language server features are set up and ready to handle client requests.
     */
    connect(connection: Connection): void {
        this.connection = connection;

        // Initialize CommandExecutor using the factory
        this.commandExecutor = this.createCommandExecutor(
            this.connection,
            this.documentManager,
            this.formattingService,
            this.workspaceRoot
        );

        this.setupLanguageFeatures();
    }

    /**
     * Updates the configuration for the text document service.
     * @param config - The new configuration to apply
     */
    updateConfiguration(config: Required<KsonSettings>): void {
        this.configuration = config;
        this.connection.console.info('Text document service configuration updated');
    }

    private setupLanguageFeatures(): void {
        /**
         * Bind the {@link Connection} to specific methods that handle the requests.
         */
        this.connection.onDocumentFormatting(this.onDocumentFormatting.bind(this));
        this.connection.onDocumentOnTypeFormatting(this.onDocumentOnTypeFormatting.bind(this));
        this.connection.languages.semanticTokens.on(this.onSemanticTokensFull.bind(this));
        if (this.clientPullsDiagnostics) {
            this.connection.languages.diagnostics.on(this.onDiagnostic.bind(this));
        }
        this.connection.onCodeLens(this.onCodeLens.bind(this));
        this.connection.onExecuteCommand(this.onExecuteCommand.bind(this));
        this.connection.onDocumentHighlight(this.onDocumentHighlight.bind(this));
        this.connection.onDocumentSymbol(this.onDocumentSymbol.bind(this));
        this.connection.onHover(this.onHover.bind(this));
        this.connection.onCompletion(this.onCompletion.bind(this));
        this.connection.onDefinition(this.onDefinition.bind(this));
        this.connection.onFoldingRanges(this.onFoldingRanges.bind(this));
        this.connection.onSelectionRanges(this.onSelectionRanges.bind(this));
    }

    // Register during construction so reconnecting does not add duplicate listeners.
    private keepClientDiagnosticsCurrent(): void {
        if (this.clientPullsDiagnostics) {
            if (this.clientSupportsDiagnosticsRefresh) {
                this.documentManager.onDidRefreshDocumentSchemas(
                    () => this.connection.sendRequest('workspace/diagnostic/refresh').catch(
                        error => this.connection.console.error(`Error requesting diagnostics refresh: ${error}`)
                    )
                );
            }
        } else {
            // Fires when a document opens, too
            this.documentManager.onDidChangeContent(({document}) => this.publishDiagnostics(document));
            this.documentManager.onDidRefreshDocumentSchemas(
                () => this.documentManager.all().forEach(document => this.publishDiagnostics(document))
            );
            this.documentManager.onDidClose(
                ({document}) => this.connection.sendDiagnostics({uri: document.uri, diagnostics: []})
            );
        }
    }

    private async onSemanticTokensFull(params: SemanticTokensParams): Promise<SemanticTokens> {
        try {
            this.connection.console.info(`Semantic tokens requested for ${params.textDocument.uri}`);
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return {data: []};
            }
            const result = this.semanticTokensService.getSemanticTokens(document.getToolingDocument());
            this.connection.console.info(`Semantic tokens result: ${result.data.length} tokens`);
            return result;
        } catch (error) {
            this.connection.console.error(`Error providing semantic tokens: ${error}`);
            return {data: []};
        }
    }

    private async onDocumentFormatting(params: DocumentFormattingParams): Promise<TextEdit[] | null> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            // The editor's indentation arrives per-request; it is the source of truth.
            const indentType = params.options.insertSpaces
                ? new IndentType.Spaces(params.options.tabSize)
                : IndentType.Tabs;
            const formatOptions = new FormatOptions(indentType, this.configuration.formattingStyle);
            return this.formattingService.formatDocument(document, formatOptions);
        } catch (error) {
            this.connection.console.error(`Error formatting document: ${error}`);
            return [];
        }
    }

    private async onDocumentOnTypeFormatting(params: DocumentOnTypeFormattingParams): Promise<TextEdit[]> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            return this.formattingService.indentLine(document, params.position.line, params.options);
        } catch (error) {
            this.connection.console.error(`Error indenting line: ${error}`);
            return [];
        }
    }

    private async onDiagnostic(params: DocumentDiagnosticParams): Promise<DocumentDiagnosticReport> {
        try {
            this.connection.console.info(`Diagnostics requested for ${params.textDocument.uri}`);
            const document = this.documentManager.get(params.textDocument.uri);
            const result = this.diagnosticService.createDocumentDiagnosticReport(document);
            this.connection.console.info(`Diagnostics result: ${'items' in result ? result.items.length : 0} items`);
            return result;
        } catch (error) {
            this.connection.console.error(`Error providing diagnostics: ${error}`);
            return {
                kind: 'full',
                items: []
            };
        }
    }

    private publishDiagnostics(document: KsonDocument): void {
        let diagnostics: Diagnostic[] = [];
        try {
            diagnostics = this.diagnosticService.getDiagnostics(document);
        } catch (error) {
            this.connection.console.error(`Error publishing diagnostics: ${error}`);
        }
        this.connection.sendDiagnostics({uri: document.uri, version: document.version, diagnostics});
    }

    private async onCodeLens(params: CodeLensParams): Promise<CodeLens[]> {
        try {
            if (!this.configuration.codeLensEnabled) {
                return [];
            }
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            return this.codeLensService.getCodeLenses(document).map(lens => ({
                ...lens,
                command: lens.command
                    ? {...lens.command, command: toWireCommandId(lens.command.command, this.distributionId)}
                    : lens.command,
            }));
        } catch (error) {
            this.connection.console.error(`Error providing code lenses: ${error}`);
            return [];
        }
    }

    private async onExecuteCommand(params: ExecuteCommandParams): Promise<any> {
        try {
            const commandType = fromWireCommandId(params.command, this.distributionId);
            return await this.commandExecutor.execute(
                commandType ? {...params, command: commandType} : params
            );
        } catch (error) {
            this.connection.console.error(`Error executing command: ${error}`);
            this.connection.window.showErrorMessage(`Command execution failed: ${error}`);
        }
    }

    private async onDocumentHighlight(params: DocumentHighlightParams): Promise<DocumentHighlight[]> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            return this.documentHighlightService.getDocumentHighlights(document.getToolingDocument(), params.position);
        } catch (error) {
            this.connection.console.error(`Error providing document highlights: ${error}`);
            return [];
        }
    }

    private async onDocumentSymbol(params: DocumentSymbolParams): Promise<DocumentSymbol[]> {
        try {
            this.connection.console.info(`Document symbols requested for ${params.textDocument.uri}`);
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            const documentSymbols = this.documentSymbolService.getDocumentSymbols(document.getToolingDocument())
            this.connection.console.info(`Document symbols result: ${documentSymbols.length} symbols`);
            return documentSymbols
        } catch (error) {
            this.connection.console.error(`Error providing document symbols: ${error}`);
            return [];
        }
    }

    private async onHover(params: HoverParams): Promise<Hover | null> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return null;
            }
            const result = this.hoverService.getHover(document, params.position);
            return result;
        } catch (error) {
            this.connection.console.error(`Error providing hover info: ${error}`);
            return null;
        }
    }

    private async onCompletion(params: CompletionParams): Promise<CompletionList | null> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return null;
            }
            const result = this.completionService.getCompletions(document, params.position, params.context);
            return result;
        } catch (error) {
            this.connection.console.error(`Error providing completions: ${error}`);
            return null;
        }
    }

    private async onDefinition(params: DefinitionParams): Promise<DefinitionLink[] | null> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return null;
            }
            const result = this.definitionService.getDefinition(document, params.position);
            return result;
        } catch (error) {
            this.connection.console.error(`Error providing definition: ${error}`);
            return null;
        }
    }

    private async onFoldingRanges(params: FoldingRangeParams): Promise<FoldingRange[]> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            return this.foldingRangeService.getFoldingRanges(document.getToolingDocument());
        } catch (error) {
            this.connection.console.error(`Error providing folding ranges: ${error}`);
            return [];
        }
    }

    private async onSelectionRanges(params: SelectionRangeParams): Promise<SelectionRange[]> {
        try {
            const document = this.documentManager.get(params.textDocument.uri);
            if (!document) {
                return [];
            }
            return this.selectionRangeService.getSelectionRanges(document.getToolingDocument(), params.positions);
        } catch (error) {
            this.connection.console.error(`Error providing selection ranges: ${error}`);
            return [];
        }
    }
}
