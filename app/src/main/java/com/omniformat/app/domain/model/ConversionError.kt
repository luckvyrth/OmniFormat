package com.omniformat.app.domain.model

/**
 * Strongly typed semantic error model for conversion failures across all engines and workers.
 * Rendered into all 5 supported app languages by `ConversionErrorFormatter`.
 */
sealed interface ConversionError {
    /** Source file does not exist, has expired from cache, or cannot be read. */
    data object SourceMissing : ConversionError

    /** Target conversion or route is not supported for the given formats. */
    data class UnsupportedConversion(
        val sourceLabel: String? = null,
        val targetLabel: String? = null
    ) : ConversionError

    /** Encrypted input requires a password before it can be processed. */
    data object PasswordRequired : ConversionError

    /** Supplied decryption password is incorrect. */
    data object WrongPassword : ConversionError

    /** Requested PDF page range syntax or indices are invalid or out of bounds. */
    data object InvalidPageRange : ConversionError

    /** Input document, archive, or media container is empty or contains no usable pages/items. */
    data object EmptyDocument : ConversionError

    /** Video contains no audio track to extract or process. */
    data object NoAudioTrack : ConversionError

    /** Video contains no embedded text subtitle track (or only bitmap subtitles). */
    data object NoTextSubtitleTrack : ConversionError

    /** Input or expanded payload exceeded safety limits (file size, entry count, or zip-bomb guard). */
    data class FileSizeLimitExceeded(val limitDetail: String? = null) : ConversionError

    /** Archive entry attempted path traversal (Zip-Slip) and was blocked. */
    data object ArchivePathTraversal : ConversionError

    /** Insufficient available storage space on the device. */
    data object InsufficientStorage : ConversionError

    /** Conversion job was cancelled by the user or system. */
    data object Cancelled : ConversionError

    /** FFmpeg or system media/image codec failed to decode or encode. */
    data class CodecFailure(val detail: String? = null) : ConversionError

    /** Generic invalid parameter or prerequisite violation. */
    data class InvalidParameters(val detail: String? = null) : ConversionError

    /** Pipeline JSON configuration is malformed or steps are incompatible. */
    data object InvalidPipelineConfig : ConversionError

    /** Subtitle merge task is missing a companion subtitle file. */
    data object MissingSubtitleFile : ConversionError

    /** Unsafe XML entity declaration or active markup payload was blocked. */
    data object UnsafeContentBlocked : ConversionError

    /** Input container or header is corrupted, truncated, or malformed. */
    data object CorruptedFile : ConversionError

    /** Offline OCR completed without detecting any readable text. */
    data object EmptyOcrResult : ConversionError

    /** A step inside a multi-step automation pipeline failed. */
    data class PipelineStepFailed(
        val stepNumber: Int,
        val causeError: ConversionError
    ) : ConversionError

    /** Offline backup archive is invalid, malformed, or not created by OmniFormat. */
    data class BackupInvalid(val detail: String? = null) : ConversionError

    /** Offline backup export, rollback snapshot, or restore commit failed. */
    data object BackupWriteFailed : ConversionError

    /** Backup schema version is newer than the current app version supports. */
    data class UnsupportedBackupSchema(val version: Int) : ConversionError

    /** Archive or backup contains duplicate entry paths. */
    data class DuplicateArchiveEntry(val detail: String? = null) : ConversionError

    /** Signature image is missing, corrupted, not PNG, or has invalid dimensions. */
    data class SignatureInvalid(val detail: String? = null) : ConversionError

    /** Output file path resolves to the same location as the source file. */
    data object SameSourceAndTarget : ConversionError

    /** Operation requires more input files or frames than provided. */
    data object NotEnoughInputs : ConversionError

    /** Container is missing a required internal entry, XML document, or table. */
    data class MissingRequiredContent(val detail: String? = null) : ConversionError

    /** Output file could not be generated or encoded properly. */
    data class OutputGenerationFailed(val detail: String? = null) : ConversionError

    /** Font container (SFNT/TTC/WOFF/WOFF2) header or table data is invalid. */
    data class InvalidFontFile(val detail: String? = null) : ConversionError

    /** Subtitle or lyrics file contains no valid timeline cues or syntax is invalid. */
    data class InvalidSubtitleData(val detail: String? = null) : ConversionError

    /** Time trim range is invalid or clip duration is below the minimum threshold. */
    data class InvalidTimeRange(val detail: String? = null) : ConversionError

    /** Structured data (JSON/YAML/etc.) syntax is malformed or exceeds nesting depth. */
    data class InvalidDataSyntax(val detail: String? = null) : ConversionError

    /** Optional proprietary/non-FOSS feature is intentionally excluded in the FOSS build flavor. */
    data class FeatureUnavailableInFoss(val featureName: String) : ConversionError

    /** Fallback error carrying an optional readable detail string. */
    data class Unknown(val detail: String?) : ConversionError
}

/**
 * Exception carrier wrapping a typed [ConversionError] for structured localization.
 * Extends [IllegalArgumentException] so validation and security-guard callers/tests catching
 * `IllegalArgumentException` remain source- and runtime-compatible.
 */
class ConversionException(
    val error: ConversionError,
    cause: Throwable? = null
) : IllegalArgumentException(error.toString(), cause)
