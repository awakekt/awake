/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.cli

import com.awakekt.awake.director.DirectorScript
import com.awakekt.awake.project.runtime.PROJECT_MANIFEST
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.BufferedReader
import java.io.File
import kotlin.math.roundToInt

/**
 * `awake`, the command line for an Awake project's files. It validates a project and reads and edits
 * its scenes, with no Studio and no GPU, through the scene codec and validation a played project uses.
 * Every command takes `--json` for output a program reads.
 *
 * Exits 0 when a command succeeds, 1 when it finds errors or refuses an edit, and 2 when the command
 * line itself is wrong.
 */
@Suppress("TooManyFunctions")
class AwakeCli(
    private val out: Appendable,
    private val err: Appendable,
    private val workingDir: File,
    private val input: () -> BufferedReader = { System.`in`.bufferedReader() },
) {

    /** Runs the command [args] and returns its exit code. */
    fun run(args: List<String>): Int = try {
        val arguments = CliArguments.parse(args)
        if (arguments.flag("help")) help() else dispatch(arguments)
    } catch (usage: UsageException) {
        err.appendLine("awake: ${usage.message}")
        err.appendLine("Run 'awake help' for the commands.")
        USAGE
    } catch (failure: CommandFailure) {
        err.appendLine("awake: ${failure.message}")
        FAILED
    }

    private fun dispatch(arguments: CliArguments): Int = when (val command = arguments.words.firstOrNull()) {
        null, "help" -> help()
        "validate" -> validate(arguments)
        "scene" -> scene(arguments)
        "stage" -> stage(arguments)
        "director" -> director(arguments)
        "storyboard" -> storyboard(arguments)
        "capture" -> capture(arguments)
        "record" -> record(arguments)
        "render" -> render(arguments)
        "bundle" -> bundle(arguments)
        "mcp" -> OK.also { AwakeMcp(ProjectScenes(projectRoot(arguments.value("project"))), workingDir).serve(input(), out) }
        else -> throw UsageException("unknown command '$command'")
    }

    private fun scene(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val json = arguments.flag("json")
        return when (val command = arguments.words.getOrNull(1)) {
            "list" -> OK.also { SceneViews(out, project, json).list() }
            "show" -> OK.also { SceneViews(out, project, json).show(project.resolve(arguments.required(2, "scene"))) }
            "set", "add-node", "remove-node", "add-component", "remove-component" -> edit(project, command, arguments)
            null -> throw UsageException("missing scene command")
            else -> throw UsageException("unknown scene command '$command'")
        }
    }

    private fun validate(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.words.getOrNull(1) ?: arguments.value("project")))
        val report = ProjectCheck(project, arguments.value("code")?.let(::classpath)).run()
        if (arguments.flag("json")) {
            out.appendLine(PRETTY_JSON.encodeToString(JsonObject.serializer(), report.toJson()))
        } else {
            report.findings.forEach { out.appendLine(it.line()) }
            out.appendLine(report.summary())
        }
        return if (report.errors.isEmpty()) OK else FAILED
    }

    private fun render(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val scene = project.resolve(arguments.required(1, "scene"))
        val request = RenderRequest(
            scene = scene,
            width = arguments.int("width", DEFAULT_WIDTH, PIXELS),
            height = arguments.int("height", DEFAULT_HEIGHT, PIXELS),
            frames = arguments.int("frames", 1, FRAMES),
            backend = arguments.value("backend")?.let(RenderBackend::named) ?: RenderBackend.default(),
            view = arguments.value("view")?.let(RenderView::named) ?: RenderView.Lit,
            camera = arguments.value("camera"),
        )
        val output = workingDir.resolve(arguments.value("output") ?: "${scene.name.substringBefore('.')}.png")
        ProjectRender(project).render(request).writePng(output)
        if (arguments.flag("json")) {
            val result = buildJsonObject {
                put("written", output.path)
                put("scene", project.relative(scene))
                put("width", request.width)
                put("height", request.height)
                put("frames", request.frames)
                put("backend", request.backend.label)
                put("view", request.view.label)
            }
            out.appendLine(PRETTY_JSON.encodeToString(JsonObject.serializer(), result))
        } else {
            out.appendLine(
                "rendered ${project.relative(scene)} to ${output.path}: ${request.width}x${request.height}, " +
                    "${request.view.label} on ${request.backend.label}, frame ${request.frames}",
            )
        }
        return OK
    }

    private fun bundle(arguments: CliArguments): Int {
        val index = workingDir.resolve(arguments.required(1, "index"))
        if (!index.isFile) throw UsageException("no index ${arguments.words[1]}")
        val output = workingDir.resolve(arguments.value("output") ?: throw UsageException("bundle needs --output <dir>"))
        val report = ProjectBundle(projectRoot(arguments.value("project")), output).run(index, ProjectBundle.writer(arguments, workingDir), prune = arguments.flag("prune"))
        if (arguments.flag("json")) {
            out.appendLine(PRETTY_JSON.encodeToString(JsonObject.serializer(), report.toJson()))
        } else {
            out.appendLine(
                "bundled ${report.files} files into ${report.bundles} bundle${plural(report.bundles)} (${report.bytes} bytes, " +
                    "${report.written} new) and wrote ${report.index.path}",
            )
        }
        return OK
    }

    private fun stage(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val scene = project.resolve(arguments.required(1, "scene"))
        val inspector = StageInspector(project)
        val report = inspector.inspect(scene)
        if (arguments.flag("json")) {
            out.appendLine(inspector.toJson(report))
        } else {
            out.append(inspector.formatHuman(report))
        }
        return OK
    }

    private fun director(arguments: CliArguments): Int {
        val subcommand = arguments.words.getOrNull(1) ?: throw UsageException("missing director command (use validate)")
        if (subcommand != "validate") throw UsageException("unknown director command '$subcommand'")
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val targetArg = arguments.required(2, "director script or reel file")
        val targetFile = resolveExistingFile(project.root, targetArg)
        val sceneFile = arguments.value("scene")?.let(project::resolve)
        val validator = DirectorValidator(project)
        val report = if (targetFile.name.endsWith(".reel.json", ignoreCase = true)) {
            validator.validateReelFile(targetFile)
        } else {
            validator.validateScriptFile(targetFile, sceneFile)
        }
        if (arguments.flag("json")) {
            out.appendLine(validator.toJson(report))
        } else {
            report.errors.forEach { out.appendLine("error    ${it.path}: ${it.message}") }
            report.warnings.forEach { out.appendLine("warning  ${it.path}: ${it.message}") }
            val status = if (report.valid) "valid" else "invalid"
            out.appendLine(
                "${report.file}: $status (${report.shotCount ?: 0} shots, " +
                    "${formatSeconds(report.durationSeconds ?: 0f)}s, " +
                    "${report.errors.size} error${plural(report.errors.size)}, " +
                    "${report.warnings.size} warning${plural(report.warnings.size)})",
            )
        }
        return if (report.valid) OK else FAILED
    }

    private fun storyboard(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val scene = project.resolve(arguments.required(1, "scene"))
        val scriptPath = arguments.value("director") ?: throw UsageException("storyboard needs --director <file>")
        val scriptFile = resolveExistingFile(project.root, scriptPath)
        val script = decodeDirectorScript(scriptFile)
        val take = loadDirectorInputTake(project.root, workingDir, script, arguments.value("take"))
        val shotId = arguments.value("shot")
        val samples = parseSamples(arguments.value("samples"), arguments.value("at"), shotId != null)
        val defaultW = if (shotId != null) DEFAULT_PREVIEW_WIDTH else DEFAULT_TILE_WIDTH
        val defaultH = if (shotId != null) DEFAULT_PREVIEW_HEIGHT else DEFAULT_TILE_HEIGHT
        val request = StoryboardRequest(
            scene = scene,
            script = script,
            inputTake = take,
            tileWidth = arguments.int("width", defaultW, PIXELS),
            tileHeight = arguments.int("height", defaultH, PIXELS),
            samples = samples,
            drawGuides = arguments.flag("guides"),
            backend = arguments.value("backend")?.let(RenderBackend::named) ?: RenderBackend.default(),
            shotFilterId = shotId,
        )
        val result = StoryboardRenderer(project).render(request)
        val output = workingDir.resolve(arguments.value("output") ?: "${scriptFile.name.substringBefore('.')}-storyboard.png")
        output.absoluteFile.parentFile?.mkdirs()
        output.writeBytes(result.pngBytes)
        if (arguments.flag("json")) {
            out.appendLine(PRETTY_JSON.encodeToString(StoryboardReport.serializer(), result.report))
        } else {
            val warnings = result.report.samples.sumOf { it.warnings.size }
            out.appendLine(
                "storyboard ${result.report.scriptName} -> ${output.path} " +
                    "(${result.report.width}x${result.report.height}, ${result.report.samples.size} samples, " +
                    "$warnings warning${plural(warnings)})",
            )
            result.report.samples.forEach { sample ->
                sample.warnings.forEach { w -> out.appendLine("  warning [${sample.shotId} @ ${formatSeconds(sample.timeSeconds)}s]: $w") }
            }
        }
        return OK
    }

    @Suppress("CyclomaticComplexMethod")
    private fun capture(arguments: CliArguments): Int {
        val project = ProjectScenes(projectRoot(arguments.value("project")))
        val preset = arguments.value("preset")?.let(CapturePreset::named)
        val width = arguments.int("width", preset?.width ?: DEFAULT_WIDTH, PIXELS)
        val height = arguments.int("height", preset?.height ?: DEFAULT_HEIGHT, PIXELS)
        val fps = arguments.int("fps", preset?.fps ?: DEFAULT_FPS, FPS_RANGE)
        val reelArg = arguments.value("reel")
        val segments = if (reelArg != null) {
            resolveReelSegments(project, workingDir, resolveExistingFile(project.root, reelArg))
        } else {
            val scene = project.resolve(arguments.required(1, "scene"))
            val scriptPath = arguments.value("director") ?: throw UsageException("capture needs --director <file> or --reel <file>")
            val scriptFile = resolveExistingFile(project.root, scriptPath)
            val script = decodeDirectorScript(scriptFile)
            val take = loadDirectorInputTake(project.root, workingDir, script, arguments.value("take"))
            listOf(CaptureSegment(scene, script, take))
        }
        val defaultOut = if (reelArg != null) "reel-capture.mp4" else "trailer-capture.mp4"
        val output = workingDir.resolve(arguments.value("output") ?: defaultOut)
        val format = CaptureFormat.fromOutputOrLabel(output, arguments.value("format"))
        val hudOverride = when (val hud = arguments.value("hud")?.lowercase()) {
            null -> null
            "show" -> true
            "hide" -> false
            else -> throw UsageException("--hud takes show or hide (got '$hud')")
        }
        val audioOverride = arguments.value("audio")?.let { resolveExistingFile(project.root, it) }
        val request = TrailerCaptureRequest(
            segments = segments,
            output = output,
            format = format,
            width = width,
            height = height,
            fps = fps,
            backend = arguments.value("backend")?.let(RenderBackend::named) ?: RenderBackend.default(),
            audioOverride = audioOverride,
            hudOverride = hudOverride,
            keepFrames = arguments.flag("keep-frames"),
        )
        return printCapture(arguments, TrailerCapture(project).capture(request))
    }

    private fun record(arguments: CliArguments): Int {
        arguments.requireRecordingOptions()
        if (arguments.words.size != 2) throw UsageException("record needs one installed game directory")
        val game = workingDir.resolve(arguments.required(1, "game"))
        val output = workingDir.resolve(arguments.value("output") ?: "game.mp4")
        val request = TrailerCaptureRequest(
            segments = emptyList(),
            output = output,
            format = CaptureFormat.fromOutputOrLabel(output, arguments.value("format")),
            width = arguments.int("width", DEFAULT_WIDTH, PIXELS),
            height = arguments.int("height", DEFAULT_HEIGHT, PIXELS),
            fps = arguments.int("fps", DEFAULT_FPS, 1..RECORD_TICKS),
            keepFrames = arguments.flag("keep-frames"),
        )
        val frames = arguments.int("frames", request.fps * 60, FRAMES)
        return printCapture(arguments, recordGame(game, request, frames))
    }

    private fun printCapture(arguments: CliArguments, report: TrailerCaptureReport): Int {
        if (arguments.flag("json")) {
            out.appendLine(PRETTY_JSON.encodeToString(TrailerCaptureReport.serializer(), report))
        } else {
            out.appendLine(
                "captured ${report.framesCaptured} frames (${formatSeconds(report.durationSeconds)}s @ ${report.fps}fps, " +
                    "${report.width}x${report.height}) via ${report.encoder} -> ${report.output}",
            )
        }
        return OK
    }

    private fun resolveExistingFile(projectRoot: File, path: String): File =
        workingDir.resolve(path).takeIf(File::isFile)
            ?: projectRoot.resolve(path).takeIf(File::isFile)
            ?: throw UsageException("no file $path")

    private fun decodeDirectorScript(file: File): DirectorScript = try {
        DirectorScript.decode(file.readText())
    } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
        throw CommandFailure("could not decode director script ${file.path}: ${error.message}", error)
    }

    private fun parseSamples(samplesArg: String?, atArg: String?, singleShot: Boolean): List<Float> = when {
        atArg != null -> listOf(parseUnitFloat(atArg, "--at"))
        samplesArg != null -> samplesArg.split(',')
            .filter(String::isNotBlank)
            .map { parseUnitFloat(it.trim(), "--samples") }
            .ifEmpty { throw UsageException("--samples cannot be empty") }
        singleShot -> listOf(0.5f)
        else -> DEFAULT_STORYBOARD_SAMPLES
    }

    private fun parseUnitFloat(token: String, flagName: String): Float =
        token.toFloatOrNull()?.takeIf { it in 0f..1f }
            ?: throw UsageException("$flagName takes number(s) from 0.0 to 1.0")

    private fun formatSeconds(value: Float): String {
        val hundredths = (value * HUNDRED).roundToInt()
        return "${hundredths / HUNDRED}.${(hundredths % HUNDRED).toString().padStart(2, '0')}"
    }

    private fun edit(project: ProjectScenes, command: String, arguments: CliArguments): Int {
        val edits = SceneEdits(project, project.resolve(arguments.required(2, "scene")), arguments.flag("dry-run"))
        val edit = when (command) {
            "set" -> edits.set(arguments.required(3, "node"), arguments.required(4, "component.field=value"))
            "add-node" -> edits.addNode(arguments.required(3, "node name"), arguments.value("parent"))
            "remove-node" -> edits.removeNode(arguments.required(3, "node"))
            "add-component" -> edits.addComponent(arguments.required(3, "node"), arguments.required(4, "component type"), arguments.words.getOrNull(5))
            else -> edits.removeComponent(arguments.required(3, "node"), arguments.required(4, "component type"))
        }
        val changes = edit.changes
        val verb = if (arguments.flag("dry-run")) "would change" else "changed"
        if (arguments.flag("json")) {
            out.appendLine(PRETTY_JSON.encodeToString(JsonObject.serializer(), edit.toJson(arguments.flag("dry-run"))))
        } else if (changes.isEmpty()) {
            out.appendLine("no change")
        } else {
            out.appendLine("$verb ${arguments.words[2]}:")
            changes.forEach { out.appendLine("$INDENT$it") }
            if (edit.rewritten) out.appendLine("the file spells that differently, so it is written whole, as Studio saves a scene")
        }
        return OK
    }

    private fun help(): Int {
        out.append(HELP)
        return OK
    }

    /**
     * The class folders and jars [given] names, split as the platform splits a class path, each from where
     * `awake` runs. A class path may name a folder a build never wrote, as a JVM's does, but not only those.
     */
    private fun classpath(given: String): List<File> {
        val entries = given.split(File.pathSeparatorChar).filter(String::isNotBlank).map(workingDir::resolve)
        if (entries.none(File::exists)) throw UsageException("--code names no class folder or jar that exists: $given")
        return entries.filter(File::exists)
    }

    /** [given], or the nearest directory up from where `awake` runs that holds a project manifest. */
    private fun projectRoot(given: String?): File {
        if (given != null) {
            val root = workingDir.resolve(given)
            if (!root.isDirectory) throw UsageException("no directory $given")
            return root
        }
        return generateSequence(workingDir) { it.parentFile }.firstOrNull { it.resolve(PROJECT_MANIFEST).isFile } ?: workingDir
    }

    private companion object {
        const val OK = 0
        const val FAILED = 1
        const val USAGE = 2
        const val INDENT = "  "
        const val DEFAULT_WIDTH = 1280
        const val DEFAULT_HEIGHT = 720
        const val DEFAULT_TILE_WIDTH = 480
        const val DEFAULT_TILE_HEIGHT = 270
        const val DEFAULT_PREVIEW_WIDTH = 960
        const val DEFAULT_PREVIEW_HEIGHT = 540
        const val DEFAULT_FPS = 60
        const val HUNDRED = 100
        val DEFAULT_STORYBOARD_SAMPLES = listOf(0.05f, 0.50f, 0.95f)
        val PIXELS = 16..8192
        val FRAMES = 1..36_000
        val FPS_RANGE = 1..240

        val HELP = """
            |awake: validate an Awake project, and read and edit its scenes.
            |
            |  awake validate [project]                       Check the manifest, the asset lock and every scene.
            |  awake validate [project] --code <classpath>    Also open every scene with the project's own code.
            |  awake scene list                               List the project's scenes.
            |  awake scene show <scene>                       Print a scene's nodes and components.
            |  awake scene set <scene> <node> <c.field=value> Set a component field, or transform.… or name.
            |  awake scene add-node <scene> <name> [--parent <node>]
            |  awake scene remove-node <scene> <node>
            |  awake scene add-component <scene> <node> <type> [fields-json]
            |  awake scene remove-component <scene> <node> <type>
            |  awake stage <scene>                            Inspect a scene's world-space entities, lights, rails, cameras and audio.
            |  awake director validate <file> [--scene <s>]   Validate a .director.json script or .reel.json trailer reel.
            |  awake storyboard <scene> --director <file>     Render a multi-shot storyboard contact sheet PNG and framing report.
            |  awake record <installDir> [--frames <limit>]  Run a trusted compiled game headless (60 ticks/s, default 60 s).
            |  awake capture [scene] --director <f>|--reel <f> Record a deterministic headless gameplay trailer (MP4/WebM/GIF/PNG+WAV).
            |  awake render <scene> [--output <png>]          Play a scene headless and save what its camera sees.
            |  awake bundle <index> --output <dir>            Pack a project index's files into content bundles.
            |  awake mcp                                      Serve these commands to an AI agent over MCP (stdio).
            |
            |  <scene> is a path from the project root, or a name under scenes/. <node> is a path of node
            |  names, such as Player/Camera, with #2 for an unnamed node's index.
            |
            |  --project <dir>  The project (default: the nearest folder up holding awake.project.json).
            |  --json           Output for a program to read.
            |  --dry-run        Report what an edit would change without writing it.
            |  --code <classpath>  The project's built code, class folders and jars split by the platform's
            |                   path separator: each plugin's capabilityClass loads from it, and every scene
            |                   is instantiated, run a step, saved and reopened with it.
            |  --width, --height <pixels>  The render's size (default 1280 by 720).
            |  --frames <n>     How many frames to play before the picture (default 1).
            |  --backend vulkan|webgpu     The GPU backend (default Vulkan; WebGPU on Windows).
            |  --view <view>    lit, clay, normals, depth, albedo, shadows, joint-weights or wireframe.
            |  --camera <name>  Render from the camera on that node instead of the primary one.
            |  --director <file>  Director script (.director.json) for storyboard or trailer capture.
            |  --reel <file>    Multi-scene trailer reel (.reel.json) for capture.
            |  --take <file>    Recorded gameplay input take (.take.json) replayed during capture.
            |  --preset <name>  youtube-1080p, youtube-720p, shorts-1080p, cinemascope-1080p or gif-preview.
            |  --fps <n>        Fixed capture frame rate (default 60).
            |  --format <fmt>   mp4, webm, gif or png-sequence (inferred from --output when omitted).
            |  --audio <wav>    Override soundtrack WAV mixed into the trailer capture.
            |  --hud show|hide  Force HUD visibility on or off for trailer capture.
            |  --guides         Draw Rule-of-Thirds, action-safe box and framing telemetry on storyboards.
            |  --shot <id> --at <0..1>  Render one shot at a normalized timestamp inside storyboard.
            |  --samples <csv>  Comma-separated fractions in 0..1 per shot for storyboard (default 0.05,0.5,0.95).
            |  --keep-frames    Keep rendered PNG frames alongside an encoded MP4/WebM/GIF capture.
            |  --group folder|one  How bundle writes group files (default folder, by top folder).
            |  --depth <n>      How many leading folders name a group (default 1).
            |  --target-mb <n>  The size a bundle fills to before the next starts (default 16).
            |  --opaque-ids --salt <text>  Index and bundles carry salted ids instead of paths.
            |  --prune          Delete .awkb files under the bundle output that the new index doesn't list.
            |  --key-id <id> --key-file <path>|--key-env <variable>  Seal bundle members with the key in a file or variable.
            |  --group-key-file <group>=<id>:<path> | --group-key-env <group>=<id>:<variable>  Override a bundle group's key.
            |
            |Exits 0 on success, 1 when it finds errors or refuses an edit, and 2 for a wrong command line.
            |
        """.trimMargin()
    }
}

/** What an edit changed, as `--json` and `awake mcp` report it. */
internal fun SceneEdit.toJson(dryRun: Boolean): JsonObject = buildJsonObject {
    put("written", !dryRun && changes.isNotEmpty())
    put("rewritten", rewritten)
    putJsonArray("changes") { changes.forEach { add(it) } }
}

/** A validation's findings, as `--json` and `awake mcp` report them. */
internal fun CheckReport.toJson(): JsonObject = buildJsonObject {
    put("valid", errors.isEmpty())
    put("project", projectId)
    put("scenes", sceneCount)
    putJsonArray("findings") {
        findings.forEach { finding ->
            add(
                buildJsonObject {
                    put("severity", finding.severity.name.lowercase())
                    put("message", finding.message)
                    put("file", finding.file)
                    put("path", finding.path)
                    put("code", finding.code)
                },
            )
        }
    }
}

private fun Finding.line(): String =
    listOfNotNull(severity.name.lowercase().padEnd(SEVERITY_WIDTH), file, path?.let { "$it:" }, message).joinToString("  ")

private fun CheckReport.summary(): String {
    val name = projectId ?: "project"
    if (findings.isEmpty()) return "$name: valid, $sceneCount scene${if (sceneCount == 1) "" else "s"}"
    return "$name: ${errors.size} error${plural(errors.size)}, ${warnings.size} warning${plural(warnings.size)} in $sceneCount scenes"
}

private fun plural(count: Int) = if (count == 1) "" else "s"

private const val SEVERITY_WIDTH = 7

/** JSON output, indented for a reader. */
internal val PRETTY_JSON = Json { prettyPrint = true }
