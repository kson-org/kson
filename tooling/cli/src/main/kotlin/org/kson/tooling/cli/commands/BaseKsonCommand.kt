package org.kson.tooling.cli.commands

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.file
import org.kson.Kson
import org.kson.Message
import org.kson.SchemaResult
import org.kson.SchemaValidator
import java.io.IOException

abstract class BaseKsonCommand(
    name: String? = null
) : CliktCommand(name = name) {
    private val inputFile by option("-i", "--input", help = "Input file (default: stdin)")
        .file(mustExist = true, canBeDir = false, mustBeReadable = true)

    private val outputFile by option("-o", "--output", help = "Output file (default: stdout)")
        .file(canBeDir = false)

    private val schema by option("-s", "--schema", help = "Path to KSON schema file for validation")
        .file(mustExist = true, canBeDir = false, mustBeReadable = true)

    protected val errorFormat = { error: Message ->
        "${error.render()}\n"
    }

    protected fun getFilePath(): String? = inputFile?.path

    /**
     * Checks if we should show help instead of processing.
     * Shows help when:
     * - Input is stdin AND
     * - No data is immediately available AND
     * - Running in an interactive terminal (not piped)
     *
     * Subclasses should call super.run() at the beginning of their run() method.
     */
    override fun run() {
        if (inputFile == null && System.`in`.available() == 0 && System.console() != null) {
            echo(getFormattedHelp())
            throw ProgramResult(0)
        }
    }

    /**
     * Reads input from the configured source (file or stdin).
     * @return The content read from the input source
     */
    protected fun readInput(): String {
        val source = inputFile?.inputStream() ?: System.`in`
        return source.bufferedReader().use { it.readText() }
    }

    /**
     * Writes [content] to the configured destination: [outputFile], or stdout when it is absent or `-`.
     *
     * [outputFile] is only opened here, once there is a result to write, because opening it empties it. Opening it
     * any earlier loses the input when formatting in place, and loses the previous output when a command fails.
     */
    protected fun writeOutput(content: String) {
        val file = outputFile
        if (file == null || file.path == "-") {
            System.out.write(content.toByteArray())
            System.out.flush()
            return
        }

        try {
            file.writeText(content)
        } catch (e: IOException) {
            echo("Error writing output: ${e.message}", err = true)
            throw ProgramResult(1)
        }
    }

    /**
     * Returns [schema] parsed into a [SchemaValidator], or null when [schema] is null.
     * An invalid non-null [schema] will exit reporting the errors that prevented parsing.
     */
    protected fun schemaValidator(): SchemaValidator? {
        val schemaContent = (schema ?: return null).readText()

        return when (val schemaResult = Kson.parseSchema(schemaContent)) {
            is SchemaResult.Success -> schemaResult.schemaValidator
            is SchemaResult.Failure -> {
                echo("Failed to parse schema:", err = true)
                schemaResult.errors.forEach { error ->
                    echo("  ${errorFormat(error)}", err = true)
                }
                throw ProgramResult(1)
            }
        }
    }

    /**
     * Validates [ksonContent] against [schemaValidator], exiting on any schema validation problems, reporting those
     * problems.  Says nothing when the document conforms: commands which transpile write their result to stdout,
     * so anything said there on success lands in the middle of that result.
     */
    protected fun validateWithSchema(ksonContent: String) {
        val schemaValidator = schemaValidator() ?: return

        val validationErrors = schemaValidator.validate(ksonContent, getFilePath())
        if (validationErrors.isNotEmpty()) {
            echo("Validation errors:", err = true)
            validationErrors.forEach { error ->
                echo("  ${errorFormat(error)}", err = true)
            }
            throw ProgramResult(1)
        }
    }
}
