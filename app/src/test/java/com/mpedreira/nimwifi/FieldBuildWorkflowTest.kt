package com.mpedreira.nimwifi

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * `field-build.yml` builds whatever tag it is given, and a tag name is text an outsider chooses (a pushed tag,
 * or the workflow_dispatch input). These tests run the workflow's own "Validate the tag" script, taken from the
 * YAML, and check that no shell script of the workflow pastes an expression into its text.
 */
class FieldBuildWorkflowTest {
    private val workflow: List<String> = run {
        val file = listOf(".github/workflows/field-build.yml", "../.github/workflows/field-build.yml").map(::File).first { it.isFile }
        file.readLines()
    }

    /** The lines of every `run:` block (also a one-line `run: …`), with the name of its step. */
    private fun runBlocks(): List<Pair<String, List<String>>> {
        val blocks = mutableListOf<Pair<String, List<String>>>()
        var step = ""
        var i = 0
        while (i < workflow.size) {
            val line = workflow[i]
            Regex("""^\s*- name:\s*(.*)$""").matchEntire(line)?.let { step = it.groupValues[1] }
            val m = Regex("""^(\s*)run:\s*(.*)$""").matchEntire(line)
            if (m != null) {
                val indent = m.groupValues[1].length
                val inline = m.groupValues[2]
                if (inline.isNotEmpty() && inline !in setOf("|", "|-", ">", ">-")) {
                    blocks += step to listOf(inline)
                } else {
                    val body = mutableListOf<String>()
                    var j = i + 1
                    while (j < workflow.size && (workflow[j].isBlank() || workflow[j].length - workflow[j].trimStart().length > indent)) {
                        body += workflow[j]; j++
                    }
                    blocks += step to body
                    i = j - 1
                }
            }
            i++
        }
        return blocks
    }

    private fun script(step: String): String {
        val body = runBlocks().first { it.first == step }.second
        val indent = body.filter { it.isNotBlank() }.minOf { it.length - it.trimStart().length }
        return body.joinToString("\n") { if (it.isBlank()) "" else it.substring(indent) } + "\n"
    }

    private class Outcome(val exit: Int, val stdout: String, val githubOutput: String)

    private fun validate(tag: String): Outcome {
        val out = File.createTempFile("github_output", ".txt").apply { deleteOnExit() }
        val p = ProcessBuilder("bash", "-eo", "pipefail", "-c", script("Validate the tag"))
            .redirectErrorStream(true)
            .apply { environment()["RAW_TAG"] = tag; environment()["GITHUB_OUTPUT"] = out.absolutePath }
            .start()
        val text = p.inputStream.bufferedReader().readText()
        assertTrue("validation script hung", p.waitFor(30, TimeUnit.SECONDS))
        return Outcome(p.exitValue(), text, out.readText())
    }

    private fun needBash() = assumeTrue("needs bash", runCatching { ProcessBuilder("bash", "-c", "true").start().waitFor() == 0 }.getOrDefault(false))

    @Test
    fun theValidationIsTheFirstStepSoNothingRunsOnAnUnvalidatedTag() {
        val steps = workflow.filter { Regex("""^\s{6}- (name|uses):""").containsMatchIn(it) }
        assertTrue("first step: ${steps.first()}", steps.first().contains("Validate the tag"))
        // The checkout takes the validated tag, as a tag ref (a branch of the same name is never built).
        val text = workflow.joinToString("\n")
        assertTrue("ref: refs/tags/\${{ steps.version.outputs.tag }}" in text)
    }

    @Test
    fun releaseAndReleaseCandidateTagsAreAccepted() {
        needBash()
        val good = listOf("v4.4.0", "v5.5.0", "v0.0.0", "v10.20.30", "v2099.99.99", "v4.0.0-rc.1", "v4.0.0-rc.98", "v10.20.30-rc.5")
        for (tag in good) {
            val r = validate(tag)
            assertEquals("$tag: ${r.stdout}", 0, r.exit)
            assertEquals("$tag outputs", "tag=$tag\nname=${tag.removePrefix("v")}\n", r.githubOutput)
            // What the workflow accepts is what the app and Gradle understand.
            assertNotNull("$tag is not a version for AppVersions", AppVersions.codeOfTag(tag))
        }
    }

    @Test
    fun anythingElseIsRejectedBeforeAnOutputIsWritten() {
        needBash()
        val bad = listOf(
            "", "v", "4.4.0", "V4.4.0", "v4.4", "v4.4.0.1", "v04.4.0", "v4.04.0", "v4.4.00",
            "v4.4.0-rc.0", "v4.4.0-rc.99", "v4.4.0-rc.01", "v4.4.0-rc.", "v4.4.0-RC.1", "v4.4.0-rc.1-x", "v4.4.0-dev",
            "v4.4.0-throughput.1", "v2100.0.0", "v12345.0.0", "v4.100.0", "v4.0.100",
            "v4.4.0x", "v4.4.0 ", " v4.4.0", "v4.4.0 --foo", "v4.4.0\t",
            "v4.4.0;id", "v4.4.0&&id", "v4.4.0|id", "v4.4.0\$(id)", "v4.4.0`id`", "v4.4.0\"", "v4.4.0'", "v4.4.0\\", "v4.4.0>x", "v4.4.0\${IFS}x",
            "v4.4.0\nname=evil", "v4.4.0\nsha=0000", "v4.4.0\n::set-output name=x::y", "v4.4.0\n", "v4.4.0\r", "v4.4.0\r\nname=evil",
            "\nv4.4.0", "v4.4.0-rc.1\n", "::error::x", "v4.4.0::warning::x", "v4.4.0-rc.1%0Aname=evil"
        )
        for (tag in bad) {
            val r = validate(tag)
            assertTrue("accepted ${tag.replace("\n", "\\n")}", r.exit != 0)
            assertEquals("outputs written for ${tag.replace("\n", "\\n")}", "", r.githubOutput)
            // The rejected value is never printed back: a line starting with "::" would be a workflow command.
            assertFalse("the value was echoed: ${r.stdout}", tag.trim().length > 3 && r.stdout.contains(tag.trim()))
        }
    }

    @Test
    fun anAcceptedTagCannotAddOrChangeAnOutput() {
        needBash()
        // Every accepted value is one line with only [v0-9.rc-]: the two output lines are all that is ever written.
        for (tag in listOf("v4.4.0", "v4.0.0-rc.7")) {
            val lines = validate(tag).githubOutput.trimEnd('\n').split("\n")
            assertEquals(listOf("tag", "name"), lines.map { it.substringBefore("=") })
            assertTrue(lines.all { Regex("""^[a-z]+=[v0-9.rc-]+$""").matches(it) })
        }
    }

    @Test
    fun noShellScriptHasAnExpressionPastedIntoIt() {
        for ((step, body) in runBlocks()) {
            val bad = body.filter { "\${{" in it }
            assertTrue("step \"$step\" pastes an expression into a shell script: $bad (pass it with env: and quote it)", bad.isEmpty())
        }
    }

    @Test
    fun buildInfoIsWrittenByJqNotByPastingTextIntoJson() {
        val scripts = runBlocks().filter { "build-info.json" in it.second.joinToString("\n") }
        assertEquals(2, scripts.size)
        for ((step, body) in scripts) {
            val text = body.joinToString("\n")
            assertTrue("$step: no jq", "jq -n" in text)
            assertFalse("$step: build-info.json written from a heredoc", Regex("""cat\s*>\s*\S*build-info\.json""").containsMatchIn(text))
        }
    }

    @Test
    fun theTagAndTheVersionComeOnlyFromTheValidatedOutputs() {
        val text = workflow.joinToString("\n")
        // The raw input is read once, by the validation step (and by the concurrency group, which is not a script).
        val raw = workflow.withIndex().filter { "github.event.inputs.tag" in it.value || "github.ref_name" in it.value }
        assertEquals("raw tag used in: ${raw.map { it.value.trim() }}", 2, raw.size)
        assertFalse("a job-level TAG env would carry the raw value to every step", Regex("""(?m)^    env:\s*\n\s+TAG:""").containsMatchIn(text))
    }
}
