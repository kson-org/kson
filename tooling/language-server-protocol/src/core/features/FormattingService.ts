import {FormattingOptions, Range, TextEdit} from 'vscode-languageserver';
import {KsonDocument} from '../document/KsonDocument.js';
import {FormatOptions, Kson} from 'kson';
import {KsonTooling} from "kson-tooling";

/**
 * Service responsible for formatting KSON documents
 */
export class FormattingService {

    formatDocument(document: KsonDocument, formatOptions: FormatOptions): TextEdit[] {
        const formattedKson = Kson.getInstance().format(document.getText(), formatOptions);

        return [
            TextEdit.replace(document.getFullDocumentRange(), formattedKson)
        ];
    }

    /**
     * Replaces the leading whitespace of [line] with the indent KSON expects there.
     * Returns no edit when there is no indent to suggest, or the line already has it
     */
    indentLine(document: KsonDocument, line: number, options: FormattingOptions): TextEdit[] {
        const indent = KsonTooling.getInstance().indentForLine(
            document.getToolingDocument(), line, options.insertSpaces, options.tabSize
        );
        const lineText = document.getText(Range.create(line, 0, line + 1, 0));
        const currentIndent = lineText.match(/^[ \t]*/)![0];
        if (indent === null || indent === currentIndent) {
            return [];
        }
        return [TextEdit.replace(Range.create(line, 0, line, currentIndent.length), indent)];
    }
}
