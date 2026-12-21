/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.testing

import com.awakekt.awake.compose.runtime.Composer

/**
 * Shrinking-only regression baseline for [ViewportSizeMatrix].
 *
 * Each entry follows `<screen> <viewport> <findingKey>`, where `<viewport>` may be `*` to match
 * every viewport and `<findingKey>` may end with `*` to match by prefix. Blank lines and lines
 * starting with `#` are ignored when parsed via [parse].
 *
 * @property entries Normalized baseline entries.
 */
data class LayoutAuditBaseline(val entries: List<String>) {
    /** Returns the entries targeting [screenName]. */
    fun entriesFor(screenName: String): List<String> = entries.filter { it.startsWith("$screenName ") }

    /** Returns `true` when [entry] covers a finding for [screenName], [viewport], and [findingKey]. */
    fun matches(entry: String, screenName: String, viewport: ViewportProfile, findingKey: String): Boolean {
        val parts = entry.split(' ', limit = ENTRY_PARTS)
        val valid = parts.size == ENTRY_PARTS && parts[0] == screenName
        val sizeMatches = valid && (parts[1] == WILDCARD || parts[1] == viewport.name)
        val keyPattern = if (valid) parts[2] else ""
        val keyMatches = if (keyPattern.endsWith(WILDCARD)) {
            findingKey.startsWith(keyPattern.dropLast(1))
        } else {
            findingKey == keyPattern
        }
        return sizeMatches && keyMatches
    }

    /** Factory helpers for [LayoutAuditBaseline]. */
    companion object {
        /** An empty baseline that expects zero layout violations across all viewports. */
        val Empty: LayoutAuditBaseline = LayoutAuditBaseline(emptyList())

        /** Parses newline-delimited baseline text, skipping blank lines and `#` comments. */
        fun parse(text: String): LayoutAuditBaseline = LayoutAuditBaseline(
            text.lines()
                .map(String::trim)
                .filter { it.isNotEmpty() && !it.startsWith("#") },
        )

        private const val ENTRY_PARTS = 3
        private const val WILDCARD = "*"
    }
}

/**
 * Result of comparing a screen's multi-viewport audit findings against a [LayoutAuditBaseline].
 *
 * @property screenName Logical screen identifier.
 * @property findings Every finding reported across the audited viewports.
 * @property unexpected Findings not covered by the baseline (new regressions).
 * @property resolved Baseline entries that no longer match any finding (stale entries to delete).
 */
data class LayoutAuditJudgment(
    val screenName: String,
    val findings: List<Pair<ViewportProfile, LayoutAuditFinding>>,
    val unexpected: List<Pair<ViewportProfile, LayoutAuditFinding>>,
    val resolved: List<String>,
) {
    /** True when there are neither new regressions nor stale baseline entries. */
    val isClean: Boolean get() = unexpected.isEmpty() && resolved.isEmpty()

    /** Formats a deterministic plain-text report suitable for CI artifacts. */
    fun formatReport(viewports: List<ViewportProfile>): String = if (findings.isEmpty()) {
        "$screenName: clean at ${viewports.joinToString()}\n"
    } else {
        findings.joinToString("\n", postfix = "\n") { (viewport, finding) ->
            "$screenName $viewport ${finding.key} | ${finding.detail}"
        }
    }

    /** Throws an [AssertionError] if [unexpected] or [resolved] is non-empty. */
    fun assertClean(baselineLabel: String = "layout baseline") {
        if (unexpected.isNotEmpty()) {
            val details = unexpected.joinToString("\n") { (viewport, finding) ->
                "  $viewport ${finding.key}: ${finding.detail}"
            }
            throw AssertionError("$screenName broke the viewport layout audit:\n$details")
        }
        if (resolved.isNotEmpty()) {
            val details = resolved.joinToString("\n") { "  $it" }
            throw AssertionError("$screenName no longer triggers these entries; remove them from $baselineLabel:\n$details")
        }
    }
}

/**
 * Multi-viewport responsive layout test matrix combining common phone, tablet, and desktop
 * [ViewportProfile] presets with [ViewportLayoutAudit] and shrinking-only [LayoutAuditBaseline]
 * verification.
 */
object ViewportSizeMatrix {
    /** Five common landscape phone viewport profiles (640x360 through 915x412). */
    val Phones: List<ViewportProfile> = listOf(
        ViewportProfile(640, 360, touch = true),
        ViewportProfile(740, 340, touch = true),
        ViewportProfile(780, 360, touch = true),
        ViewportProfile(844, 390, touch = true),
        ViewportProfile(915, 412, touch = true),
    )

    /** Eight landscape and portrait tablet profiles (4:3, Air, 16:10, and 12.9" Pro). */
    val Tablets: List<ViewportProfile> = listOf(
        ViewportProfile(1024, 768, touch = true),
        ViewportProfile(768, 1024, touch = true),
        ViewportProfile(1180, 820, touch = true),
        ViewportProfile(820, 1180, touch = true),
        ViewportProfile(1280, 800, touch = true),
        ViewportProfile(800, 1280, touch = true),
        ViewportProfile(1366, 1024, touch = true),
        ViewportProfile(1024, 1366, touch = true),
    )

    /** Three common desktop window sizes (720p, 1080p, and 1440p). */
    val Desktops: List<ViewportProfile> = listOf(
        ViewportProfile(1280, 720, touch = false),
        ViewportProfile(1920, 1080, touch = false),
        ViewportProfile(2560, 1440, touch = false),
    )

    /** Full 16-viewport responsive matrix: [Phones] + [Tablets] + [Desktops]. */
    val All: List<ViewportProfile> = Phones + Tablets + Desktops

    /**
     * Composes [content] across every profile in [viewports], locates the semantic node tagged
     * [rootTag], runs [ViewportLayoutAudit.audit] with [rules], and returns every finding paired
     * with its viewport.
     */
    fun auditAll(
        rootTag: String,
        viewports: List<ViewportProfile> = All,
        rules: LayoutAuditRules = LayoutAuditRules(),
        content: context(Composer) (ViewportProfile) -> Unit,
    ): List<Pair<ViewportProfile, LayoutAuditFinding>> {
        val collected = ArrayList<Pair<ViewportProfile, LayoutAuditFinding>>()
        for (i in viewports.indices) {
            val viewport = viewports[i]
            val session = composeTestSession(viewport.width, viewport.height, viewport.density) {
                content(viewport)
            }
            val frame = session.frame()
            val rootNode = frame.onNodeWithTag(rootTag).fetchSemanticsNode()
            val findings = ViewportLayoutAudit.audit(frame, viewport, rootNode, rules)
            for (j in findings.indices) {
                collected += viewport to findings[j]
            }
        }
        return collected
    }

    /**
     * Compares [findings] for [screenName] against [baseline], separating new regressions from
     * baseline entries that are now fixed so baselines only shrink over time.
     */
    fun judge(
        screenName: String,
        findings: List<Pair<ViewportProfile, LayoutAuditFinding>>,
        baseline: LayoutAuditBaseline = LayoutAuditBaseline.Empty,
    ): LayoutAuditJudgment {
        val known = baseline.entriesFor(screenName)
        val unexpected = findings.filter { (viewport, finding) ->
            known.none { entry -> baseline.matches(entry, screenName, viewport, finding.key) }
        }
        val resolved = known.filter { entry ->
            findings.none { (viewport, finding) -> baseline.matches(entry, screenName, viewport, finding.key) }
        }
        return LayoutAuditJudgment(screenName, findings, unexpected, resolved)
    }
}
