package com.omniformat.app.domain.model

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin batch & single-file output filename template resolver.
 *
 * Supported tokens:
 * - `{name}`  : original file base name (correctly stripping compound `.tar.gz`/`.tar.bz2`/`.tar.xz`)
 * - `{index}` : zero-padded 1-based sequence index (`01`, `02`, …; 3 digits when batch >= 100)
 * - `{date}`  : local date stamp `yyyyMMdd`
 * - `{ext}`   : target format extension (e.g. `pdf`, `mp3`, `woff`)
 */
object OutputNameTemplate {

    const val TOKEN_NAME = "{name}"
    const val TOKEN_INDEX = "{index}"
    const val TOKEN_DATE = "{date}"
    const val TOKEN_EXT = "{ext}"

    val ALL_TOKENS = listOf(TOKEN_NAME, TOKEN_INDEX, TOKEN_DATE, TOKEN_EXT)

    private val ILLEGAL_FILE_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val MULTI_SPACE_REGEX = Regex("""\s+""")
    private val TOKEN_REGEX = Regex("""\{(?:name|index|date|ext)\}""", RegexOption.IGNORE_CASE)

    fun stripKnownExtension(displayName: String): String {
        val trimmed = displayName.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".tar.bz2") -> trimmed.dropLast(8)
            lower.endsWith(".tar.gz") -> trimmed.dropLast(7)
            lower.endsWith(".tar.xz") -> trimmed.dropLast(7)
            else -> trimmed.substringBeforeLast('.', missingDelimiterValue = trimmed)
        }.ifBlank { "file" }
    }

    fun hasTemplateToken(input: String): Boolean =
        ALL_TOKENS.any { token -> input.contains(token, ignoreCase = true) }

    fun todayDateStamp(nowMillis: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(Date(nowMillis))

    /**
     * Resolves the output base name (without the final `.ext`) for item [indexOneBased] of [totalCount].
     */
    fun resolveBaseName(
        templateOrCustomName: String,
        originalDisplayName: String,
        targetFormat: FileFormat,
        indexOneBased: Int,
        totalCount: Int,
        isExtractArchive: Boolean = false,
        dateStamp: String = todayDateStamp()
    ): String {
        val origBase = stripKnownExtension(originalDisplayName)
        val raw = templateOrCustomName.trim()
        if (raw.isEmpty()) {
            return if (isExtractArchive) "${origBase}_extracted" else origBase
        }

        val expanded = if (hasTemplateToken(raw)) {
            val padWidth = if (totalCount >= 100) 3 else 2
            val indexText = indexOneBased.coerceAtLeast(1).toString().padStart(padWidth, '0')
            val extText = targetFormat.extension.lowercase(Locale.ROOT)
            TOKEN_REGEX.replace(raw) { match ->
                when (match.value.lowercase(Locale.ROOT)) {
                    TOKEN_NAME -> origBase
                    TOKEN_INDEX -> indexText
                    TOKEN_DATE -> dateStamp
                    TOKEN_EXT -> extText
                    else -> match.value
                }
            }
        } else {
            when {
                isExtractArchive && totalCount <= 1 -> raw
                isExtractArchive -> "${raw}_${origBase}"
                totalCount <= 1 -> raw
                else -> "${raw}_${origBase}"
            }
        }

        return sanitizeBaseName(expanded).ifBlank { origBase }
    }

    /**
     * Builds a user-facing preview string (including target extension) for the first item of a batch.
     */
    fun previewFirstOutput(
        templateOrCustomName: String,
        firstDisplayName: String,
        targetFormat: FileFormat,
        totalCount: Int,
        isExtractArchive: Boolean = false,
        dateStamp: String = todayDateStamp()
    ): String {
        val base = resolveBaseName(
            templateOrCustomName = templateOrCustomName,
            originalDisplayName = firstDisplayName,
            targetFormat = targetFormat,
            indexOneBased = 1,
            totalCount = totalCount,
            isExtractArchive = isExtractArchive,
            dateStamp = dateStamp
        )
        return if (isExtractArchive) "$base/" else "$base.${targetFormat.extension}"
    }

    /**
     * Appends [token] cleanly to [current] with an underscore separator when appropriate.
     */
    fun appendToken(current: String, token: String): String {
        val trimmed = current.trim()
        if (trimmed.isEmpty()) {
            return if (token == TOKEN_NAME) TOKEN_NAME else "${TOKEN_NAME}_$token"
        }
        val needsSep = !trimmed.endsWith('_') && !trimmed.endsWith('-') && !trimmed.endsWith(' ')
        return if (needsSep) "${trimmed}_$token" else "$trimmed$token"
    }

    fun sanitizeBaseName(raw: String): String {
        val cleaned = raw
            .replace(ILLEGAL_FILE_CHARS, "_")
            .replace(Regex("""_+"""), "_")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trimEnd('.')
        return if (cleaned.length > 120) cleaned.take(120).trimEnd('.', ' ') else cleaned
    }
}
