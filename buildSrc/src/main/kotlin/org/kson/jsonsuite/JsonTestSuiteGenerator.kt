package org.kson.jsonsuite

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.kson.gitcheckout.CleanGitCheckout
import java.io.File
import java.nio.file.Path

/**
 * [JsonTestSuiteGenerator] generates native Kotlin tests based on the tests defined in
 * [JSONTestSuite](https://github.com/nst/JSONTestSuite) and [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite)
 *
 * By generating the tests into pure Kotlin test methods, we not only have the ergonomics of having
 * an actual test method per test from these suites, we also get the benefit of being able to run them across all
 * platforms without wrangling cross-platform file reads
 *
 * See [JsonTestSuiteEditList] for info on the adjustments we make to the JSONTestSuite to suit KSON's needs as a
 * superset of JSON
 *
 * Each [SchemaDraft] gets the JSON-Schema-Test-Suite cases whose [SchemaTestCompatibility] admits it
 *
 * @param jsonSuiteGitCheckout the [JSONTestSuite](https://github.com/nst/JSONTestSuite) checkout (a [CleanGitCheckout])
 * @param schemaSuiteGitCheckout the [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite) checkout (a [CleanGitCheckout])
 * @param sourceRootDir The directory to consider the src root - [classPackage] will be used to determine which
 *   sub-folder relative to [sourceRootDir] to place generated tests into
 * @param classPackage The package to place the generated tests into
 * @param schemaTestExclusions The ids of each draft's schema tests to generate as excluded from the running suite,
 *   in the format described at [schemaTestSuiteExclusions]
 */
class JsonTestSuiteGenerator(
    private val jsonSuiteGitCheckout: CleanGitCheckout,
    private val schemaSuiteGitCheckout: CleanGitCheckout,
    private val projectRoot: Path,
    private val sourceRootDir: Path,
    private val classPackage: String,
    private val schemaTestExclusions: Map<SchemaDraft, Set<String>> = schemaTestSuiteExclusions()
) {
    val jsonTestSourceFilesDir: Path = jsonSuiteGitCheckout.checkoutDir.toPath().resolve("test_parsing")
    val testClassPackageDir = sourceRootDir.resolve(classPackage.replace('.', '/'))
    val generatedJsonSuiteTestPath: Path =
        testClassPackageDir.resolve("JsonSuiteTest.kt")

    fun generate() {
        testClassPackageDir.toFile().mkdirs()

        val jsonTestDataList = JsonTestDataLoader(jsonTestSourceFilesDir, projectRoot).loadTestData()
        generatedJsonSuiteTestPath.toFile()
            .writeText(generateJsonSuiteTestClass(this.javaClass.name, classPackage, jsonTestDataList))

        val schemaTestSourceFilesDir: Path = schemaSuiteGitCheckout.checkoutDir.toPath().resolve("validation/tests")

        for (draft in SchemaDraft.entries) {
            val draftExclusions = schemaTestExclusions[draft].orEmpty()
            val schemaTestDataList = SchemaTestDataLoader(schemaTestSourceFilesDir, draft, projectRoot).loadTestData()
            ensureExclusionsMatchTests(draft, draftExclusions, schemaTestDataList)
            // the suite's files come and go between versions, so clear out classes generated from files now gone
            testClassPackageDir.toFile().listFiles { file -> file.name.startsWith(draft.testClassPrefix + "_") }
                ?.forEach { it.delete() }
            schemaTestDataList.forEach { schemaTestFileData ->
                val testClassName = draft.testClassPrefix + "_" + schemaTestFileData.suitePath.replace("-", "_").replace("/", "_")
                val testClassFile = testClassPackageDir.resolve("$testClassName.kt")
                testClassFile.toFile().writeText(
                    generateSchemaSuiteTestClass(
                        this.javaClass.name,
                        classPackage,
                        testClassName,
                        schemaTestFileData,
                        draft,
                        draftExclusions))
            }
        }
    }
}

/**
 * The properties used to generate the expected results enum in [generateJsonSuiteTestClass]
 */
private class ResultEnumData {
    companion object {
        const val className = "JsonParseResult"
        const val acceptEntry = "ACCEPT"
        const val acceptEntryForKson = "ACCEPT_FOR_KSON"
        const val rejectEntry = "REJECT"
        const val unspecifiedEntry = "UNSPECIFIED"
    }
}

private class JsonTestData(
    val rawTestName: String,
    val testSource: String,
    val filePathFromProjectRoot: String,
    val testEditType: JsonTestEditType
) {
    val isSkipped = testEditType == JsonTestEditType.SKIP_NEEDS_INVESTIGATION

    /**
     * Create a legal MPP Kotlin test name out of the raw test name by replacing problematic characters
     */
    val testName = rawTestName.replace("-", "DASH").replace(".", "DOT").replace("+", "PLUS").replace("#", "HASH")

    fun parsingRequirement(): String {
        return when (testEditType) {
            JsonTestEditType.ACCEPT_N_FOR_SUPERSET -> {
                if (!rawTestName.startsWith("n_")) {
                    throw RuntimeException("Invalid use of ${JsonTestEditType.ACCEPT_N_FOR_SUPERSET::class.simpleName}: this edit only applies to overriding `n_`-type rejection tests")
                }
                ResultEnumData.acceptEntryForKson
            }
            JsonTestEditType.SKIP_NEEDS_INVESTIGATION, JsonTestEditType.NONE -> {
                when {
                    rawTestName.startsWith("i_") -> ResultEnumData.unspecifiedEntry
                    rawTestName.startsWith("y_") -> ResultEnumData.acceptEntry
                    rawTestName.startsWith("n_") -> ResultEnumData.rejectEntry
                    else -> throw RuntimeException("Unexpected test prefix---should only have i/y/n tests")
                }
            }
        }
    }
}

/**
 * A [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite) test file, holding the
 * [SchemaTestGroup]s of one topic
 */
@Serializable
private data class SchemaTestFile(@SerialName("\$schema") val metaSchema: String? = null,
                                  val description: String,
                                  val comment: String? = null,
                                  val tests: List<SchemaTestGroup>)

/**
 * The [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite) tests are organized
 * into groups where [schema] provides a Json Schema, and the list of [SchemaTestSpec] specify Json data
 * to apply that schema to and whether that data should be considered valid or not.  A group applies to the
 * dialects its [compatibility] admits
 */
@Serializable
private data class SchemaTestGroup(val description: String,
                                   val comment: String? = null,
                                   val compatibility: SchemaTestCompatibility = SchemaTestCompatibility.ALL,
                                   val tags: List<String> = emptyList(),
                                   val schema: JsonElement,
                                   val externalSchemas: JsonObject? = null,
                                   val tests: List<SchemaTestSpec>,
                                   val specification: JsonElement? = null)
@Serializable
private data class SchemaTestSpec(val description: String, val comment: String? = null, val data: JsonElement, val valid: Boolean)

/**
 * The test data we parse out of the test files provided by [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite)
 */
private class SchemaTestData(
    val suitePath: String,
    val filePathFromProjectRoot: String,
    val schemaTestGroups: List<SchemaTestGroup>
) {
    /**
     * The id of [test] from [group] within its draft, in the format of [schemaTestSuiteExclusions]
     */
    fun idWithinDraft(group: SchemaTestGroup, test: SchemaTestSpec) =
        "$suitePath::${group.description}::${test.description}"
}

private fun generateJsonSuiteTestClass(
    generatorClassName: String,
    testClassPackage: String,
    tests: List<JsonTestData>
): String {
    return """package $testClassPackage

import org.kson.KsonCore
import org.kson.parser.LoggedMessage
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * DO NOT MANUALLY EDIT.  This class is GENERATED by `./gradlew generateJsonTestSuite` task 
 * which calls [$generatorClassName]---see that class for more info.
 */
class JsonSuiteTest {

${
        tests.joinToString("\n\n") {
            val theComment = """
        |    /**
        |     * Test generated by [$generatorClassName] based on ${it.rawTestName} in JSONTestSuite (see: ${it.filePathFromProjectRoot})
        |""".trimMargin() +
                    if (it.isSkipped) {
                        "     *\n" +
                                "     * To uncomment and include this test in the running suite, remove it from\n" +
                                "     * [${JsonTestSuiteEditList::class.qualifiedName}] and regenerate this file\n"
                    } else {
                        ""
                    } +
                    """
        |     */
        |""".trimMargin()

            val theTest = """
        |    @Test
        |""".trimMargin() +
                    "    fun ${it.testName}() {\n" +
                    "        assertParseResult(\n" + "            " +
                    "${ResultEnumData.className}.${it.parsingRequirement()},\n" +
                    "            \"\"\"" + escapeControlCharacters(it.testSource) + "\"\"\"\n" +
                    "        )\n" +
                    "    }"

            theComment + if (it.isSkipped) {
                // comment out our skipped tests
                theTest.split('\n').joinToString("\n//", "//")
            } else {
                theTest
            }
        }
    }
}

private enum class ${ResultEnumData.className} {
    /**
     * Parser must accept the given source as valid JSON
     */
    ${ResultEnumData.acceptEntry},
    
    /**
     * Parser must accept this invalid JSON because it is valid KSON (part of KSON being a superset of JSON)
     */
     ${ResultEnumData.acceptEntryForKson},

    /**
     * Parser must reject the given source as invalid JSON
     */
    ${ResultEnumData.rejectEntry},

    /**
     * The JSON spec does not define a correct response to the given source.
     * i.e. A spec-compliant JSON parser is free accept or reject the given source
     */
    ${ResultEnumData.unspecifiedEntry}
}

private fun assertParseResult(
    expectedParseResult: JsonParseResult,
    source: String
) {
    val parseResult = KsonCore.parseToAst(source)

    when (expectedParseResult) {
        ${ResultEnumData.className}.${ResultEnumData.acceptEntry}, ${ResultEnumData.className}.${ResultEnumData.acceptEntryForKson} -> assertFalse(
            parseResult.hasErrors(),
            "Should have accepted `" + source + "`, but rejected as invalid.  Errors produced:\n\n" + LoggedMessage.print(parseResult.messages)
        )
        ${ResultEnumData.className}.${ResultEnumData.rejectEntry} -> assertTrue(
            parseResult.hasErrors(),
            "Should have rejected `" + source + "`, but accepted as valid KSON.  Do we a new entry in ${JsonTestSuiteEditList::class.simpleName}?"
        )
        ${ResultEnumData.className}.${ResultEnumData.unspecifiedEntry} -> {
            // no-op: doesn't matter if we accept or reject as long as we didn't blow up
        }
    }
}
"""
}

/**
 * Return [source] with each control character other than `\n` written as a string template, for use in a raw
 * string literal with no interpolation prefix.
 */
internal fun escapeControlCharacters(source: String) = buildString {
    for (char in source) {
        if (char.isISOControl() && char != '\n') {
            val hexCode = "%04X".format(char.code)
            append($$"""${'\u$$hexCode'}""")
        } else {
            append(char)
        }
    }
}

/**
 * Ensures each of [draftExclusions] is the id of one of [draft]'s tests in [draftTestData], so that a mistyped
 * exclusion fails generation rather than silently excluding nothing
 */
private fun ensureExclusionsMatchTests(draft: SchemaDraft, draftExclusions: Set<String>, draftTestData: List<SchemaTestData>) {
    val draftTestIds = draftTestData.flatMap { testData ->
        testData.schemaTestGroups.flatMap { group -> group.tests.map { test -> testData.idWithinDraft(group, test) } }
    }.toSet()
    val unmatchedExclusions = draftExclusions - draftTestIds
    if (unmatchedExclusions.isNotEmpty()) {
        throw RuntimeException(
            "Invalid schema test exclusions for ${draft.name}: no ${draft.name} test has these ids:\n" +
                    unmatchedExclusions.joinToString(",\n") { "\"$it\"" })
    }
}

private fun generateSchemaSuiteTestClass(
    generatorClassName: String,
    testClassPackage: String,
    testClassName: String,
    tests: SchemaTestData,
    draft: SchemaDraft,
    draftExclusions: Set<String>
): String {
    var testNum = 1
    fun isExcluded(group: SchemaTestGroup, test: SchemaTestSpec) =
        draftExclusions.contains(tests.idWithinDraft(group, test))

    val hasExcludedTests = tests.schemaTestGroups.any { group ->
        group.tests.any { test -> isExcluded(group, test) }
    }
    val imports = listOfNotNull(
        "org.kson.schema.JsonSchemaTest",
        "kotlin.test.Ignore".takeIf { hasExcludedTests },
        "kotlin.test.Test"
    )
    return """package $testClassPackage

${imports.joinToString("\n") { "import $it" }}

/**
 * DO NOT MANUALLY EDIT.  This class is GENERATED by `./gradlew generateJsonTestSuite` task 
 * which calls [$generatorClassName]---see that class for more info.
 *
 * TODO expand the testing here as we implement Json Schema support by 
 *   removing exclusions from [org.kson.jsonsuite.schemaTestSuiteExclusions]
 */
@Suppress("ClassName")
class $testClassName : JsonSchemaTest {

${    run {
        val theTests = ArrayList<String>()
        for (schema in tests.schemaTestGroups) {
            val schemaComment = if (schema.comment != null) "// " + schema.comment else ""
            for (test in schema.tests) {
                // construct a unique ID for this test
                val schemaTestId = tests.idWithinDraft(schema, test)
                val excluded = isExcluded(schema, test)
                val exclusionTodo = if (excluded) {
                    """
                    |
                    |     *
                    |     * TODO implement the schema functionality under test, then run this test by removing its
                    |     *   exclusion entry from [org.kson.jsonsuite.schemaTestSuiteExclusions]""".trimMargin()
                } else {
                    ""
                }
                val ignoreAnnotation = if (excluded) "\n    @Ignore" else ""
                val dataJson = formatForTest(test.data, "                ")
                val schemaJson = formatForTest(schemaForDraft(schema.schema, draft), "                ")
                val testCode = """
                    |    /**
                    |     * Test generated by [$generatorClassName] based on `${tests.filePathFromProjectRoot}`:
                    |     *     "${schema.description} -> ${test.description}"
                    |     *
                    |     * Test ID: "$schemaTestId"$exclusionTodo
                    |     */$ignoreAnnotation
                    |    @Test
                    |    fun jsonSchemaSuiteTest_${testNum++}() {
                    |        $schemaComment
                    |        assertKsonEnforcesSchema(
                    |            ${interpolationPrefixFor(dataJson)}${"\"\"\""}
                    |                $dataJson
                    |            ${"\"\"\""},
                    |            ${interpolationPrefixFor(schemaJson)}${"\"\"\""}
                    |                $schemaJson
                    |            ${"\"\"\""},
                    |            ${test.valid},
                    |            ${interpolationPrefixFor(schemaTestId)}${"\"\"\""}    schemaTestId: "$schemaTestId"    ${"\"\"\""}${externalSchemaSourcesArgument(schema, draft)})
                    |    }
                    """.trimMargin()
                theTests.add(testCode)
            }
        }
        theTests.joinToString("\n\n")
    }}
}
"""
}

/**
 * The `externalSchemaSources` argument giving the tests of [group] its `externalSchemas` by retrieval URI, each
 * designated [draft]'s dialect as [schemaForDraft] designates the group's schema, or nothing if it has none.  The
 * suite scopes external schemas to their test case, as one URI may name different schemas in different cases.
 */
private fun externalSchemaSourcesArgument(group: SchemaTestGroup, draft: SchemaDraft): String {
    val externalSchemas = group.externalSchemas ?: return ""
    return externalSchemas.entries.joinToString(
        separator = ",\n",
        prefix = ",\n            externalSchemaSources = mapOf(\n",
        postfix = "\n            )"
    ) { (uri, externalSchema) ->
        val schemaJson = formatForTest(schemaForDraft(externalSchema, draft), "                    ")
        "                ${interpolationPrefixFor(uri)}\"$uri\" to ${interpolationPrefixFor(schemaJson)}\"\"\"\n" +
                "                    $schemaJson\n" +
                "                \"\"\""
    }
}

/**
 * This class manages loading and transforming the [JSONTestSuite](https://github.com/nst/JSONTestSuite)
 * tests to facilitate writing them as native, platform-independent, Kotlin tests in [JsonTestSuiteGenerator]
 *
 * Property [jsonTestSuiteEditList] contains the list of tests we currently skip
 *
 * @param testDefinitionFilesDir the [Path] on disk to the [JSONTestSuite](https://github.com/nst/JSONTestSuite) test files
 * @param projectRoot the [Path] on disk of the project containing [testDefinitionFilesDir] - used to write out
 *                      machine-independent file paths relative to the project root
 */
private class JsonTestDataLoader(private val testDefinitionFilesDir: Path, private val projectRoot: Path) {
    private val testFiles = (testDefinitionFilesDir.toFile().listFiles()
        ?: throw RuntimeException("Should have ensured these files existed before calling this loader"))

    init {
        val testDefinitionFileNames = testFiles.map { it.name }.toSet()

        // ensure all the test names in jsonTestSuiteSkipList are valid
        for (testFileName in JsonTestSuiteEditList.all()) {
            if (!testDefinitionFileNames.contains(testFileName)) {
                throw RuntimeException("Invalid JSONTestSuite test file name \"$testFileName\".\n" +
                        "File not found amongst test files in ${testFiles.first().parentFile}:\n" +
                        testFiles.joinToString(",\n") { it.name })
            }
        }
    }

    fun loadTestData(): List<JsonTestData> {
        return testFiles.map {
            JsonTestData(
                it.nameWithoutExtension,
                // explicitly note UTF-8 here since the JSON spec specifies that as the proper json encoding.
                // Normalize CRLF: the checkout test suite has no `.gitattributes`, so `core.autocrlf` on Windows
                // would otherwise leak CRLFs into the generated file
                it.readText(Charsets.UTF_8).replace("\r\n", "\n"),
                it.absolutePath.replace(File.separatorChar, '/').replace("${projectRoot.toString().replace(File.separatorChar, '/')}/", ""),
                JsonTestSuiteEditList.get(it.name)
            )
        }.sortedBy { it.rawTestName }
    }
}

/**
 * This class manages loading and transforming the [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite)
 * tests to facilitate writing them as native, platform-independent, Kotlin tests in [JsonTestSuiteGenerator]
 *
 * @param testDefinitionFilesDir the [Path] on disk to the [JSON-Schema-Test-Suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite)
 *        test files.  We load its files and those of its `optional/` subdirectory, but not `proposals/`, which tests
 *        keywords not yet in any release
 *
 * @param draft the draft whose compatible test groups to load from [testDefinitionFilesDir]
 *
 * @param projectRoot the [Path] on disk of the project containing [testDefinitionFilesDir] - used to write out
 *                      machine-independent file paths relative to the project root
 */
private class SchemaTestDataLoader(private val testDefinitionFilesDir: Path, private val draft: SchemaDraft, private val projectRoot: Path) {
    private val testSourceFiles = listOf(testDefinitionFilesDir, testDefinitionFilesDir.resolve("optional")).flatMap {
        (it.toFile().listFiles()
            ?: throw RuntimeException("Should have ensured these files existed before calling this loader"))
            .filter { file -> !file.isDirectory }
    }

    fun loadTestData(): List<SchemaTestData> {
        return testSourceFiles
            .mapNotNull {
                val contents = it.readText(Charsets.UTF_8)
                val testFile: SchemaTestFile = prettyPrintingJson.decodeFromString(contents)
                val draftTestGroups = testFile.tests.filter { group -> group.compatibility.admits(draft) }
                if (draftTestGroups.isEmpty()) {
                    null
                } else {
                    SchemaTestData(
                        testDefinitionFilesDir.relativize(it.toPath()).toString()
                            .replace(File.separatorChar, '/').removeSuffix(".json"),
                        it.absolutePath.replace(File.separatorChar, '/').replace("${projectRoot.toString().replace(File.separatorChar, '/')}/", ""),
                        draftTestGroups,
                    )
                }
            }.sortedBy { it.filePathFromProjectRoot }
    }
}

@OptIn(ExperimentalSerializationApi::class)
private val prettyPrintingJson = Json {
    prettyPrint = true
    // 4 spaces for indentation
    prettyPrintIndent = "    "
}
private fun formatForTest(jsonElement: JsonElement, indent: String): String {
    return prettyPrintingJson.encodeToString(JsonElement.serializer(), jsonElement)
        .split("\n")
        .joinToString(separator = "\n$indent")
}

/**
 * The interpolation prefix that has a raw string read [content] verbatim: one `$` more than [content]'s longest run of
 * `$`, so none of its `$`s interpolate, or no prefix when it has no `$`
 */
internal fun interpolationPrefixFor(content: String): String {
    val longestDollarRun = Regex("\\$+").findAll(content).maxOfOrNull { it.value.length } ?: 0
    return if (longestDollarRun == 0) "" else "$".repeat(longestDollarRun + 1)
}
