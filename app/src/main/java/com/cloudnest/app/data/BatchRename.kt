package com.cloudnest.app.data

import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

internal sealed interface RenameRule {
    data class Replace(val search: String = "", val replacement: String = "", val regex: Boolean = false,
        val matchCase: Boolean = false, val all: Boolean = true, val includeExtension: Boolean = false) : RenameRule

    data class Affix(val before: Boolean, val text: String = "", val separator: String = "") : RenameRule

    data class Numbering(val start: String = "1", val digits: String = "2", val before: Boolean = true,
        val format: String = "{num}", val separator: String = "-") : RenameRule

    data class Cleanup(val characters: String = "", val replaceIllegal: Boolean = true) : RenameRule

    data class Episode(val prefix: String = "", val season: String = "1", val offset: String = "0",
        val digits: String = "3", val template: String = "{prefix}S{season}E{episode}{ext}",
        val before: String = "", val after: String = "") : RenameRule
}

internal enum class RenameIssue {
    SearchRequired, InvalidPattern, InvalidReplacement, TextRequired, InvalidStart, InvalidDigits,
    InvalidNumberFormat, InvalidSeason, InvalidOffset, EpisodeTemplateRequired, EpisodeMissing,
    EpisodeOutOfRange, InvalidName, NestedSelection, DuplicateTarget, OccupiedTarget,
}

internal data class RenameRuleError(val index: Int, val issue: RenameIssue)

internal data class RenamePreviewEntry(val file: DriveFile, val name: String = file.name, val issue: RenameIssue? = null) {
    val changed get() = name != file.name
    val blocked get() = issue != null && issue != RenameIssue.EpisodeMissing
}

internal data class BatchRenamePreview(val entries: List<RenamePreviewEntry> = emptyList(),
    val ruleError: RenameRuleError? = null, val selectionError: RenameIssue? = null) {
    val changes = entries.filter { it.changed && it.issue == null }.map { it.file to it.name }
    val canRename = changes.isNotEmpty() && entries.none(RenamePreviewEntry::blocked)
}

internal fun previewBatchRename(files: List<DriveFile>, rules: List<RenameRule>,
    knownFiles: List<DriveFile> = emptyList()): BatchRenamePreview {
    if (files.isEmpty() || rules.isEmpty()) return BatchRenamePreview()
    if (driveSelectionRoots(files).size != files.size) {
        return BatchRenamePreview(selectionError = RenameIssue.NestedSelection)
    }
    val transforms = rules.mapIndexed { index, rule ->
        try {
            rule.compile()
        } catch (e: RenameProblem) {
            return BatchRenamePreview(ruleError = RenameRuleError(index, e.issue))
        }
    }
    val entries = files.mapIndexed { index, file ->
        try {
            val newName = transforms.fold(RenameName.parse(file.name, file.directory)) { name, transform ->
                transform(name, index)
            }
            val fullName = newName.full.trim()
            when {
                newName.full == file.name || fullName == file.name -> RenamePreviewEntry(file)
                newName.stem.isBlank() || fullName == "." || fullName == ".." || fullName.any(::illegalRenameChar) ->
                    RenamePreviewEntry(file, fullName, RenameIssue.InvalidName)
                else -> RenamePreviewEntry(file, fullName)
            }
        } catch (e: RenameProblem) {
            RenamePreviewEntry(file, issue = e.issue)
        }
    }
    val occupied = (files.asSequence() + knownFiles.asSequence()).map(DriveFile::path).toHashSet()
    val targetCounts = entries.filter { it.changed && it.issue == null }.groupingBy { it.targetPath() }.eachCount()
    return BatchRenamePreview(entries.map { entry ->
        if (!entry.changed || entry.issue != null) entry else {
            val target = entry.targetPath()
            when {
                targetCounts.getValue(target) > 1 -> entry.copy(issue = RenameIssue.DuplicateTarget)
                target in occupied -> entry.copy(issue = RenameIssue.OccupiedTarget)
                else -> entry
            }
        }
    })
}

private fun RenamePreviewEntry.targetPath(): String = childPath(parentPath(file.path), name)

private data class RenameName(val stem: String, val extension: String, val directory: Boolean) {
    val full get() = stem + extension

    companion object {
        fun parse(name: String, directory: Boolean): RenameName {
            val dot = name.lastIndexOf('.')
            return if (!directory && dot > 0 && dot < name.lastIndex) {
                RenameName(name.substring(0, dot), name.substring(dot), false)
            } else RenameName(name, "", directory)
        }
    }
}

private class RenameProblem(val issue: RenameIssue) : RuntimeException()

private fun fail(issue: RenameIssue): Nothing = throw RenameProblem(issue)

private typealias RenameTransform = (RenameName, Int) -> RenameName

private fun RenameRule.compile(): RenameTransform = when (this) {
    is RenameRule.Replace -> compileReplacement()
    is RenameRule.Affix -> {
        if (text.isEmpty()) { fail(RenameIssue.TextRequired) }
        { name, _ -> name.copy(stem = affix(name.stem, text, separator, before)) }
    }
    is RenameRule.Numbering -> {
        val first = start.toIntOrNull()?.takeIf { it >= 0 } ?: fail(RenameIssue.InvalidStart)
        val width = renameNumberWidth(digits)
        if ("{num}" !in format) { fail(RenameIssue.InvalidNumberFormat) }
        { name, index ->
            val number = (first.toLong() + index).toString().padStart(width, '0')
            name.copy(stem = affix(name.stem, format.replace("{num}", number), separator, before))
        }
    }
    is RenameRule.Cleanup -> {
        val removed = characters.codePoints().toArray().toSet()
        val transform: RenameTransform = { name, _ ->
            val stem = buildString {
                name.stem.codePoints().forEach { symbol ->
                    if (symbol !in removed) {
                        if (replaceIllegal && Character.isBmpCodePoint(symbol) && illegalRenameChar(symbol.toChar())) append('_')
                        else appendCodePoint(symbol)
                    }
                }
            }
            name.copy(stem = whitespace.replace(stem, " ").trim())
        }
        transform
    }
    is RenameRule.Episode -> compileEpisode()
}

private fun RenameRule.Replace.compileReplacement(): RenameTransform {
    if (search.isEmpty()) fail(RenameIssue.SearchRequired)
    val flags = if (matchCase) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    val pattern = try {
        Pattern.compile(if (regex) search else Pattern.quote(search), flags)
    } catch (_: PatternSyntaxException) {
        fail(RenameIssue.InvalidPattern)
    }
    val replacement = if (regex) replacement else Matcher.quoteReplacement(replacement)
    return { name, _ ->
        val fullName = regex && includeExtension
        val original = if (fullName) name.full else name.stem
        val matcher = pattern.matcher(original)
        val updated = try {
            if (all) matcher.replaceAll(replacement) else matcher.replaceFirst(replacement)
        } catch (_: IllegalArgumentException) {
            fail(RenameIssue.InvalidReplacement)
        } catch (_: IndexOutOfBoundsException) {
            fail(RenameIssue.InvalidReplacement)
        }
        when {
            updated == original -> name
            fullName -> RenameName.parse(updated, name.directory)
            else -> name.copy(stem = updated)
        }
    }
}

private val whitespace = Regex("[\\s\\p{Z}]+")

private fun illegalRenameChar(char: Char): Boolean = char in "\\/:*?\"<>|" || char.isISOControl()

private fun affix(stem: String, text: String, separator: String, before: Boolean): String =
    if (before) text + separator + stem else stem + separator + text

private fun renameNumberWidth(text: String): Int = text.toIntOrNull()?.takeIf { it in 1..10 } ?: fail(RenameIssue.InvalidDigits)

private val episodeTokens = Regex("\\{(prefix|season|episode|ext)\\}")
private val episodePatterns = listOf(
    Regex("(?i)(?<![a-z])S(?:eason)?[ ._-]?\\d{1,3}[ ._-]*E(?:pisode)?[ ._-]?(\\d{1,3})(?!\\d)"),
    Regex("(?i)(?<![a-z])E(?:p(?:isode)?)?[ ._-]?(\\d{1,3})(?!\\d)"),
    Regex("第\\s*(\\d{1,3})\\s*[集话話期]"),
    Regex("[\\[【(（]\\s*(\\d{1,3})\\s*[\\]】)）]"),
    Regex("(?i)(?<![a-z0-9])(\\d{1,3})(?![a-z0-9季])"),
)

private fun RenameRule.Episode.compileEpisode(): RenameTransform {
    val seasonText = season.toIntOrNull()?.takeIf { it in 1..99 }?.toString()?.padStart(2, '0')
        ?: fail(RenameIssue.InvalidSeason)
    val shift = offset.toIntOrNull() ?: fail(RenameIssue.InvalidOffset)
    val width = renameNumberWidth(digits)
    if (template.isBlank()) fail(RenameIssue.EpisodeTemplateRequired)
    return { name, _ ->
        val episode = extractEpisode(name.stem, before, after) ?: fail(RenameIssue.EpisodeMissing)
        val shifted = episode.toLong() + shift
        if (shifted <= 0) fail(RenameIssue.EpisodeOutOfRange)
        val rendered = episodeTokens.replace(template) { token ->
            when (token.value) {
                "{prefix}" -> prefix
                "{season}" -> seasonText
                "{episode}" -> shifted.toString().padStart(width, '0')
                else -> name.extension
            }
        }
        when {
            "{ext}" !in template -> name.copy(stem = rendered)
            rendered.endsWith(name.extension) -> name.copy(stem = rendered.removeSuffix(name.extension))
            else -> RenameName.parse(rendered, name.directory)
        }
    }
}

private fun extractEpisode(name: String, before: String, after: String): Int? {
    val start = if (before.isEmpty()) 0 else {
        val anchor = name.indexOf(before)
        if (anchor < 0) return null
        anchor + before.length
    }
    val end = if (after.isEmpty()) name.length else name.indexOf(after, start)
    if (end <= start) return null
    val segment = name.substring(start, end)
    return episodePatterns.firstNotNullOfOrNull { pattern ->
        pattern.findAll(segment).map { it.groupValues[1].toInt() }.firstOrNull { it > 0 }
    }
}
