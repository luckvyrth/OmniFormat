package com.omniformat.app.domain.model

/**
 * Canonical file formats supported by OmniFormat MVP.
 *
 * Designed after Filee's FormatRegistry: each format carries its primary extension,
 * aliases, MIME types, and media category for reliable routing.
 */
enum class FileFormat(
    val id: String,
    val label: String,
    val extension: String,
    val aliases: Set<String> = emptySet(),
    val mimeTypes: Set<String>,
    val category: MediaCategory
) {
    // Audio
    MP3("mp3", "MP3", "mp3", mimeTypes = setOf("audio/mpeg", "audio/mp3"), category = MediaCategory.AUDIO),
    WAV("wav", "WAV", "wav", mimeTypes = setOf("audio/wav", "audio/x-wav", "audio/vnd.wave"), category = MediaCategory.AUDIO),
    FLAC("flac", "FLAC", "flac", mimeTypes = setOf("audio/flac", "audio/x-flac"), category = MediaCategory.AUDIO),
    AAC("aac", "AAC", "aac", mimeTypes = setOf("audio/aac", "audio/x-aac"), category = MediaCategory.AUDIO),
    OGG("ogg", "OGG", "ogg", aliases = setOf("oga"), mimeTypes = setOf("audio/ogg", "application/ogg"), category = MediaCategory.AUDIO),
    M4A("m4a", "M4A", "m4a", mimeTypes = setOf("audio/mp4", "audio/m4a", "audio/x-m4a"), category = MediaCategory.AUDIO),
    OPUS("opus", "OPUS", "opus", mimeTypes = setOf("audio/opus", "audio/x-opus"), category = MediaCategory.AUDIO),
    AMR("amr", "AMR", "amr", aliases = setOf("3ga"), mimeTypes = setOf("audio/amr", "audio/amr-wb", "audio/3gpp"), category = MediaCategory.AUDIO),
    AIFF("aiff", "AIFF", "aiff", aliases = setOf("aif", "aifc"), mimeTypes = setOf("audio/aiff", "audio/x-aiff"), category = MediaCategory.AUDIO),
    AC3("ac3", "AC3", "ac3", mimeTypes = setOf("audio/ac3", "audio/eac3"), category = MediaCategory.AUDIO),
    WMA("wma", "WMA", "wma", mimeTypes = setOf("audio/x-ms-wma", "audio/wma"), category = MediaCategory.AUDIO),
    APE("ape", "APE", "ape", mimeTypes = setOf("audio/ape", "audio/x-ape", "audio/x-monkeys-audio"), category = MediaCategory.AUDIO),
    WV("wv", "WV", "wv", mimeTypes = setOf("audio/wavpack", "audio/x-wavpack"), category = MediaCategory.AUDIO),
    TTA("tta", "TTA", "tta", mimeTypes = setOf("audio/tta", "audio/x-tta"), category = MediaCategory.AUDIO),

    // Video
    MP4("mp4", "MP4", "mp4", aliases = setOf("m4v"), mimeTypes = setOf("video/mp4"), category = MediaCategory.VIDEO),
    MKV("mkv", "MKV", "mkv", mimeTypes = setOf("video/x-matroska"), category = MediaCategory.VIDEO),
    AVI("avi", "AVI", "avi", mimeTypes = setOf("video/x-msvideo", "video/avi"), category = MediaCategory.VIDEO),
    MOV("mov", "MOV", "mov", mimeTypes = setOf("video/quicktime"), category = MediaCategory.VIDEO),
    WEBM("webm", "WebM", "webm", mimeTypes = setOf("video/webm"), category = MediaCategory.VIDEO),
    WMV("wmv", "WMV", "wmv", mimeTypes = setOf("video/x-ms-wmv", "video/wmv"), category = MediaCategory.VIDEO),
    FLV("flv", "FLV", "flv", mimeTypes = setOf("video/x-flv", "video/flv"), category = MediaCategory.VIDEO),
    TS("ts", "TS", "ts", aliases = setOf("m2ts", "mts"), mimeTypes = setOf("video/mp2t", "video/vnd.dlna.mpeg-tts"), category = MediaCategory.VIDEO),
    THREE_GP("3gp", "3GP", "3gp", aliases = setOf("3g2"), mimeTypes = setOf("video/3gpp", "video/3gpp2"), category = MediaCategory.VIDEO),
    OGV("ogv", "OGV", "ogv", aliases = setOf("ogm"), mimeTypes = setOf("video/ogg"), category = MediaCategory.VIDEO),
    VOB("vob", "VOB", "vob", aliases = setOf("mpg", "mpeg"), mimeTypes = setOf("video/mpeg", "video/dvd", "video/x-ms-vob"), category = MediaCategory.VIDEO),

    // Image
    GIF("gif", "GIF", "gif", mimeTypes = setOf("image/gif"), category = MediaCategory.IMAGE),
    JPG("jpg", "JPG", "jpg", aliases = setOf("jpeg", "jpe"), mimeTypes = setOf("image/jpeg"), category = MediaCategory.IMAGE),
    PNG("png", "PNG", "png", mimeTypes = setOf("image/png"), category = MediaCategory.IMAGE),
    WEBP("webp", "WebP", "webp", mimeTypes = setOf("image/webp"), category = MediaCategory.IMAGE),
    HEIC("heic", "HEIC", "heic", aliases = setOf("heif"), mimeTypes = setOf("image/heic", "image/heif"), category = MediaCategory.IMAGE),
    BMP("bmp", "BMP", "bmp", mimeTypes = setOf("image/bmp", "image/x-ms-bmp"), category = MediaCategory.IMAGE),
    SVG("svg", "SVG", "svg", mimeTypes = setOf("image/svg+xml"), category = MediaCategory.IMAGE),
    ICO("ico", "ICO", "ico", aliases = setOf("cur"), mimeTypes = setOf("image/x-icon", "image/vnd.microsoft.icon"), category = MediaCategory.IMAGE),
    TIFF("tiff", "TIFF", "tiff", aliases = setOf("tif"), mimeTypes = setOf("image/tiff", "image/x-tiff"), category = MediaCategory.IMAGE),
    PSD("psd", "PSD", "psd", aliases = setOf("psb"), mimeTypes = setOf("image/vnd.adobe.photoshop", "application/x-photoshop"), category = MediaCategory.IMAGE),
    AVIF("avif", "AVIF", "avif", mimeTypes = setOf("image/avif"), category = MediaCategory.IMAGE),
    APNG("apng", "APNG", "apng", mimeTypes = setOf("image/apng"), category = MediaCategory.IMAGE),
    TGA("tga", "TGA", "tga", aliases = setOf("icb", "vda", "vst"), mimeTypes = setOf("image/x-tga", "image/tga"), category = MediaCategory.IMAGE),
    PPM("ppm", "PPM", "ppm", aliases = setOf("pgm", "pbm", "pnm"), mimeTypes = setOf("image/x-portable-pixmap", "image/x-portable-anymap"), category = MediaCategory.IMAGE),
    LIVP("livp", "LIVP", "livp", mimeTypes = setOf("image/livp"), category = MediaCategory.IMAGE),

    // Document
    MARKDOWN("md", "Markdown", "md", aliases = setOf("markdown"), mimeTypes = setOf("text/markdown", "text/x-markdown"), category = MediaCategory.DOCUMENT),
    TXT("txt", "TXT", "txt", aliases = setOf("log"), mimeTypes = setOf("text/plain"), category = MediaCategory.DOCUMENT),
    HTML("html", "HTML", "html", aliases = setOf("htm"), mimeTypes = setOf("text/html"), category = MediaCategory.DOCUMENT),
    PDF("pdf", "PDF", "pdf", mimeTypes = setOf("application/pdf"), category = MediaCategory.DOCUMENT),
    DOC("doc", "DOC", "doc", aliases = setOf("dot"), mimeTypes = setOf("application/msword", "application/vnd.ms-word"), category = MediaCategory.DOCUMENT),
    DOCX("docx", "DOCX", "docx", aliases = setOf("docm", "dotx"), mimeTypes = setOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"), category = MediaCategory.DOCUMENT),
    XLS("xls", "XLS", "xls", aliases = setOf("xlt"), mimeTypes = setOf("application/vnd.ms-excel", "application/msexcel", "application/x-msexcel"), category = MediaCategory.DOCUMENT),
    XLSX("xlsx", "XLSX", "xlsx", aliases = setOf("xlsm"), mimeTypes = setOf("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"), category = MediaCategory.DOCUMENT),
    PPT("ppt", "PPT", "ppt", aliases = setOf("pps", "pot"), mimeTypes = setOf("application/vnd.ms-powerpoint", "application/mspowerpoint"), category = MediaCategory.DOCUMENT),
    PPTX("pptx", "PPTX", "pptx", aliases = setOf("ppsx", "potx"), mimeTypes = setOf("application/vnd.openxmlformats-officedocument.presentationml.presentation"), category = MediaCategory.DOCUMENT),
    OFD("ofd", "OFD", "ofd", mimeTypes = setOf("application/ofd"), category = MediaCategory.DOCUMENT),
    EPUB("epub", "EPUB", "epub", mimeTypes = setOf("application/epub+zip"), category = MediaCategory.DOCUMENT),
    FB2("fb2", "FB2", "fb2", mimeTypes = setOf("application/x-fictionbook+xml", "text/fb2+xml"), category = MediaCategory.DOCUMENT),
    CBZ("cbz", "CBZ", "cbz", mimeTypes = setOf("application/vnd.comicbook+zip", "application/x-cbz"), category = MediaCategory.DOCUMENT),
    RTF("rtf", "RTF", "rtf", mimeTypes = setOf("application/rtf", "text/rtf"), category = MediaCategory.DOCUMENT),
    ODT("odt", "ODT", "odt", mimeTypes = setOf("application/vnd.oasis.opendocument.text"), category = MediaCategory.DOCUMENT),
    ODS("ods", "ODS", "ods", mimeTypes = setOf("application/vnd.oasis.opendocument.spreadsheet"), category = MediaCategory.DOCUMENT),
    ODP("odp", "ODP", "odp", mimeTypes = setOf("application/vnd.oasis.opendocument.presentation"), category = MediaCategory.DOCUMENT),
    EML("eml", "EML", "eml", mimeTypes = setOf("message/rfc822"), category = MediaCategory.DOCUMENT),
    MHTML("mhtml", "MHTML", "mhtml", aliases = setOf("mht"), mimeTypes = setOf("multipart/related", "message/rfc822"), category = MediaCategory.DOCUMENT),

    // Subtitle & Lyrics
    SRT("srt", "SRT", "srt", mimeTypes = setOf("application/x-subrip", "text/srt"), category = MediaCategory.SUBTITLE),
    VTT("vtt", "VTT", "vtt", aliases = setOf("webvtt"), mimeTypes = setOf("text/vtt"), category = MediaCategory.SUBTITLE),
    ASS("ass", "ASS", "ass", mimeTypes = setOf("text/x-ass"), category = MediaCategory.SUBTITLE),
    SSA("ssa", "SSA", "ssa", mimeTypes = setOf("text/x-ssa"), category = MediaCategory.SUBTITLE),
    LRC("lrc", "LRC", "lrc", mimeTypes = setOf("application/x-lrc", "text/lrc"), category = MediaCategory.SUBTITLE),
    SBV("sbv", "SBV", "sbv", mimeTypes = setOf("text/x-sbv"), category = MediaCategory.SUBTITLE),
    TTML("ttml", "TTML", "ttml", aliases = setOf("dfxp"), mimeTypes = setOf("application/ttml+xml"), category = MediaCategory.SUBTITLE),

    // Structured Data, Configs & PIM
    JSON("json", "JSON", "json", mimeTypes = setOf("application/json", "text/json"), category = MediaCategory.DATA),
    JSONL("jsonl", "JSONL", "jsonl", aliases = setOf("ndjson"), mimeTypes = setOf("application/x-ndjson", "application/jsonl"), category = MediaCategory.DATA),
    YAML("yaml", "YAML", "yaml", aliases = setOf("yml"), mimeTypes = setOf("application/yaml", "text/yaml", "text/x-yaml"), category = MediaCategory.DATA),
    TOML("toml", "TOML", "toml", mimeTypes = setOf("application/toml", "text/x-toml"), category = MediaCategory.DATA),
    XML("xml", "XML", "xml", aliases = setOf("plist", "xsl", "xsd"), mimeTypes = setOf("application/xml", "text/xml"), category = MediaCategory.DATA),
    CSV("csv", "CSV", "csv", mimeTypes = setOf("text/csv", "text/comma-separated-values"), category = MediaCategory.DATA),
    TSV("tsv", "TSV", "tsv", aliases = setOf("tab"), mimeTypes = setOf("text/tab-separated-values"), category = MediaCategory.DATA),
    INI("ini", "INI", "ini", aliases = setOf("cfg", "conf"), mimeTypes = setOf("text/x-ini"), category = MediaCategory.DATA),
    PROPERTIES("properties", "Properties", "properties", mimeTypes = setOf("text/x-java-properties"), category = MediaCategory.DATA),
    VCF("vcf", "VCF", "vcf", aliases = setOf("vcard"), mimeTypes = setOf("text/vcard", "text/x-vcard"), category = MediaCategory.DATA),
    ICS("ics", "ICS", "ics", aliases = setOf("ical", "icalendar"), mimeTypes = setOf("text/calendar"), category = MediaCategory.DATA),

    // Archive
    ZIP("zip", "ZIP", "zip", mimeTypes = setOf("application/zip", "application/x-zip-compressed"), category = MediaCategory.ARCHIVE),
    SEVEN_Z("7z", "7Z", "7z", mimeTypes = setOf("application/x-7z-compressed"), category = MediaCategory.ARCHIVE),
    RAR("rar", "RAR", "rar", mimeTypes = setOf("application/vnd.rar", "application/x-rar-compressed"), category = MediaCategory.ARCHIVE),
    TAR("tar", "TAR", "tar", mimeTypes = setOf("application/x-tar"), category = MediaCategory.ARCHIVE),
    GZ("gz", "GZ", "gz", aliases = setOf("gzip"), mimeTypes = setOf("application/gzip", "application/x-gzip"), category = MediaCategory.ARCHIVE),
    TGZ("tgz", "TAR.GZ", "tar.gz", aliases = setOf("tgz", "tar.gz"), mimeTypes = setOf("application/gzip", "application/x-gtar", "application/x-compressed-tar"), category = MediaCategory.ARCHIVE),
    BZ2("bz2", "BZ2", "bz2", aliases = setOf("bzip2"), mimeTypes = setOf("application/x-bzip2"), category = MediaCategory.ARCHIVE),
    TBZ2("tbz2", "TAR.BZ2", "tar.bz2", aliases = setOf("tbz2", "tbz", "tar.bz2"), mimeTypes = setOf("application/x-bzip2", "application/x-bzip-compressed-tar"), category = MediaCategory.ARCHIVE),
    XZ("xz", "XZ", "xz", mimeTypes = setOf("application/x-xz"), category = MediaCategory.ARCHIVE),
    TXZ("txz", "TAR.XZ", "tar.xz", aliases = setOf("txz", "tar.xz"), mimeTypes = setOf("application/x-xz", "application/x-xz-compressed-tar"), category = MediaCategory.ARCHIVE),

    // Font
    TTF("ttf", "TTF", "ttf", mimeTypes = setOf("font/ttf", "application/x-font-ttf", "application/font-sfnt"), category = MediaCategory.FONT),
    OTF("otf", "OTF", "otf", mimeTypes = setOf("font/otf", "application/x-font-otf", "application/vnd.ms-opentype"), category = MediaCategory.FONT),
    WOFF("woff", "WOFF", "woff", mimeTypes = setOf("font/woff", "application/font-woff", "application/x-font-woff"), category = MediaCategory.FONT),
    WOFF2("woff2", "WOFF2", "woff2", mimeTypes = setOf("font/woff2", "application/font-woff2"), category = MediaCategory.FONT),
    TTC("ttc", "TTC", "ttc", aliases = setOf("otc"), mimeTypes = setOf("font/collection", "application/x-font-ttc"), category = MediaCategory.FONT);

    companion object {
        fun fromExtension(ext: String?): FileFormat? {
            if (ext.isNullOrBlank()) return null
            val clean = ext.trim().lowercase().removePrefix(".")
            return entries.firstOrNull { it.extension == clean || clean in it.aliases }
        }

        fun fromMimeType(mime: String?): FileFormat? {
            if (mime.isNullOrBlank()) return null
            val clean = mime.substringBefore(';').trim().lowercase()
            return entries.firstOrNull { clean in it.mimeTypes }
        }
    }
}
