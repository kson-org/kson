import {
    Connection,
    DocumentUri,
    InitializeResult,
    TextDocumentSyncKind,
    ServerCapabilities,
    DiagnosticRegistrationOptions,
    DidChangeConfigurationNotification,
} from 'vscode-languageserver';
import { URI } from 'vscode-uri'
import {KsonDocumentsManager} from './core/document/KsonDocumentsManager.js';
import {isKsonSchemaDocument} from './core/document/KsonSchemaDocument.js';
import {KsonTextDocumentService} from './core/services/KsonTextDocumentService.js';
import {KSON_LEGEND} from './core/features/SemanticTokensService.js';
import {getAllCommandIds, toWireCommandId} from './core/commands/CommandType.js';
import { ksonSettingsWithDefaults } from './core/KsonSettings.js';
import {SchemaProvider} from './core/schema/SchemaProvider.js';
import {BundledSchemaProvider, BundledSchemaConfig, BundledMetaSchemaConfig} from './core/schema/BundledSchemaProvider.js';
import {CompositeSchemaProvider} from './core/schema/CompositeSchemaProvider.js';
import {SCHEMA_CONFIG_FILENAME} from "./core/schema/SchemaConfig";
import {notifySchemaChange} from "./core/schema/notifySchemaChange.js";
import {CommandExecutorFactory} from "./core/commands/CommandExecutorFactory";

/**
 * Initialization options passed from the VSCode client.
 */
export interface KsonInitializationOptions {
    /** Bundled schemas to be loaded (matched by file extension) */
    bundledSchemas?: BundledSchemaConfig[];
    /** Bundled metaschemas to be loaded (matched by document $schema content) */
    bundledMetaSchemas?: BundledMetaSchemaConfig[];
    /** Whether bundled schemas are enabled */
    enableBundledSchemas?: boolean;
    /**
     * Identifier under which this server instance's host-visible artifacts are
     * registered: command-id prefix on the wire, diagnostic source, and the
     * configuration section pulled from the client. Defaults to "kson".
     */
    distributionId?: string;
}

type SchemaProviderFactory = (
    workspaceRootUri: URI | undefined,
    logger: { info: (msg: string) => void; warn: (msg: string) => void; error: (msg: string) => void }
) => Promise<SchemaProvider | undefined>;

/**
 * Core KSON Language Server implementation.
 *
 * @param connection The LSP connection
 * @param createSchemaProvider Factory function to create the appropriate schema provider for the environment
 * @param createCommandExecutor Factory function to create the appropriate command executor for the environment
 */
export function startKsonServer(
    connection: Connection,
    createSchemaProvider: SchemaProviderFactory,
    createCommandExecutor: CommandExecutorFactory
): void {
    /**
     * Default distribution id, used when the client hasn't supplied one via
     * initializationOptions.
     */
    const DEFAULT_DISTRIBUTION_ID = "kson";


    // Variables to store state during initialization
    let workspaceRootUri: URI | undefined;
    let hasConfigurationCapability = false;
    let distributionId: string;

    // Create logger that uses the connection
    const logger = {
        info: (message: string) => connection.console.info(message),
        warn: (message: string) => connection.console.warn(message),
        error: (message: string) => connection.console.error(message)
    };

    // Initialize core components (documentManager will be created after onInitialize)
    let documentManager: KsonDocumentsManager;
    let textDocumentService: KsonTextDocumentService;
    let bundledSchemaProvider: BundledSchemaProvider | undefined;

    // Setup connection event handlers
    connection.onInitialize(async (params): Promise<InitializeResult> => {
        // Capture workspace root from initialization parameters
        const stringUri = params.workspaceFolders?.[0]?.uri
        if (stringUri) {
            workspaceRootUri = URI.parse(stringUri)
        }

        // Detect if the client supports workspace/configuration requests
        hasConfigurationCapability = !!(params.capabilities.workspace?.configuration);

        // Extract bundled schema configuration from initialization options
        const initOptions = params.initializationOptions as KsonInitializationOptions | undefined;
        const bundledSchemas = initOptions?.bundledSchemas ?? [];
        const bundledMetaSchemas = initOptions?.bundledMetaSchemas ?? [];
        const enableBundledSchemas = initOptions?.enableBundledSchemas ?? true;
        distributionId = initOptions?.distributionId ?? DEFAULT_DISTRIBUTION_ID;

        // Create the appropriate schema provider for this environment (file system or no-op)
        const fileSystemSchemaProvider = await createSchemaProvider(workspaceRootUri, logger);

        // Create bundled schema provider if schemas or metaschemas are configured
        let schemaProvider: SchemaProvider | undefined;
        if (bundledSchemas.length > 0 || bundledMetaSchemas.length > 0) {
            bundledSchemaProvider = new BundledSchemaProvider({
                schemas: bundledSchemas,
                metaSchemas: bundledMetaSchemas,
                enabled: enableBundledSchemas,
                logger
            });

            // Create composite provider: file system takes priority over bundled
            const providers: SchemaProvider[] = [];
            if (fileSystemSchemaProvider) {
                providers.push(fileSystemSchemaProvider);
            }
            providers.push(bundledSchemaProvider);

            schemaProvider = new CompositeSchemaProvider(providers, logger);
            logger.info(`Created composite schema provider with ${providers.length} providers`);
        } else {
            schemaProvider = fileSystemSchemaProvider;
        }

        // Now that we have workspace root and schema provider, create the document manager
        documentManager = new KsonDocumentsManager(schemaProvider);

        // Extract workspace root path from URI if available
        const workspaceRoot = workspaceRootUri ? workspaceRootUri.fsPath : null;

        textDocumentService = new KsonTextDocumentService(
            documentManager,
            createCommandExecutor,
            workspaceRoot,
            distributionId,
            params.capabilities
        );

        // Setup document handling and connect services
        documentManager.listen(connection);
        // Clients such as Claude Code send no watched-file changes, so a save is the only sign a schema changed
        documentManager.onDidSave(({document}) => reloadSchemasAffectedBy([document.uri]));
        textDocumentService.connect(connection);

        const capabilities: ServerCapabilities = {
            // Document synchronization
            textDocumentSync: TextDocumentSyncKind.Full,

            // Semantic tokens
            semanticTokensProvider: {
                legend: KSON_LEGEND,
                full: true,
            },

            // Document formatting
            documentFormattingProvider: true,

            // Re-indent the new line after ENTER
            documentOnTypeFormattingProvider: {
                firstTriggerCharacter: '\n',
            },

            diagnosticProvider: textDocumentService.clientPullsDiagnostics ? {
                identifier: distributionId,
                interFileDependencies: false,
                workspaceDiagnostics: false
            } as DiagnosticRegistrationOptions : undefined,

            // Code lens
            codeLensProvider: {
                resolveProvider: false
            },

            // Execute command — advertise ids prefixed by the active
            // distribution id
            executeCommandProvider: {
                commands: getAllCommandIds().map(id => toWireCommandId(id, distributionId))
            },

            // Folding ranges
            foldingRangeProvider: true,

            // Selection ranges (smart expand/shrink)
            selectionRangeProvider: true,

            // Document highlight
            documentHighlightProvider: true,

            // Document symbols
            documentSymbolProvider: true,

            // Hover information
            hoverProvider: true,

            // Go to definition
            definitionProvider: true,

            workspace: {
                workspaceFolders: {
                    supported: true,
                    changeNotifications: true
                }
            },

            completionProvider: {
                /**
                 * Not ':', ',', '{' or '[': after `key:` the next keystroke is
                 * often Enter, which must insert a newline, not accept a
                 * suggestion. Newline and space are answered only at an
                 * empty slot instead; see {@link shouldOfferCompletions}.
                 */
                triggerCharacters: ['"', "'", '\n', ' '],
                resolveProvider: false
            }
        };

        return {capabilities};
    });

    // Pull configuration from the client
    async function pullConfiguration(): Promise<void> {
        const settings = await connection.workspace.getConfiguration(distributionId);
        const configuration = ksonSettingsWithDefaults(settings);
        textDocumentService.updateConfiguration(configuration);
    }

    // Called after initialization is complete
    connection.onInitialized(async () => {
        if (hasConfigurationCapability) {
            // Register for configuration change notifications
            connection.client.register(DidChangeConfigurationNotification.type, {
                section: distributionId
            });
            // Pull initial configuration
            await pullConfiguration();
        }
        logger.info('KSON Language Server initialized');
    });

    // Handle custom request to get schema information for a document
    connection.onRequest('kson/getDocumentSchema', (params: { uri: string }) => {
        try {
            const doc = documentManager.get(params.uri);
            const schemaDocument = doc
                ? isKsonSchemaDocument(doc) ? doc.getMetaSchemaDocument() : doc.getSchemaDocument()
                : undefined;
            if (schemaDocument) {
                const schemaUri = schemaDocument.uri;
                // Extract readable path from URI
                const schemaPath = schemaUri.startsWith('file://') ? URI.parse(schemaUri).fsPath : schemaUri;
                return {
                    schemaUri,
                    schemaPath,
                    hasSchema: true
                };
            }
            return {
                schemaUri: undefined,
                schemaPath: undefined,
                hasSchema: false
            };
        } catch (error) {
            logger.error(`Error getting schema for document: ${error}`);
            return {
                schemaUri: undefined,
                schemaPath: undefined,
                hasSchema: false
            };
        }
    });

    function reloadSchemasAffectedBy(changedUris: DocumentUri[]): void {
        const schemaProvider = documentManager.getSchemaProvider();
        let schemaChanged = false;

        for (const uri of changedUris) {
            // Check if schema configuration file or any schema file changed
            if (uri.endsWith(SCHEMA_CONFIG_FILENAME)) {
                logger.info('Schema configuration file changed, reloading...');
                documentManager.reloadSchemaConfiguration();
                schemaChanged = true;
            } else if (schemaProvider.isSchemaFile(uri)) {
                logger.info('Schema file changed, reloading schemas...');
                schemaChanged = true;
            }
        }

        if (schemaChanged) {
            notifySchemaChange(connection, documentManager);
        }
    }

    connection.onDidChangeWatchedFiles(({changes}) => reloadSchemasAffectedBy(changes.map(change => change.uri)));

    // Handle configuration changes. Per LSP, the push model sends the full
    // settings object, so our slice arrives at `change.settings.<distributionId>`.
    connection.onDidChangeConfiguration(async (change) => {
        const scoped = change.settings?.[distributionId];

        if (hasConfigurationCapability) {
            // Pull configuration from the client (pull model)
            await pullConfiguration();
        } else {
            textDocumentService.updateConfiguration(ksonSettingsWithDefaults(scoped));
        }

        if (bundledSchemaProvider && scoped?.enableBundledSchemas !== undefined) {
            bundledSchemaProvider.setEnabled(scoped.enableBundledSchemas);
            notifySchemaChange(connection, documentManager);
        }

        connection.console.info('Configuration updated');
    });

    // Start listening for requests
    connection.listen();
    connection.console.info('KSON Language Server started and listening');
}
