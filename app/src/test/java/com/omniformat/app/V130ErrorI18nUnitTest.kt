package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import com.omniformat.app.ui.theme.ConversionErrorFormatter
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException

class V130ErrorI18nUnitTest {

    private val hanRegex = Regex("[\\u4e00-\\u9fff]")

    private val allErrors: List<ConversionError> = listOf(
        ConversionError.SourceMissing,
        ConversionError.UnsupportedConversion("PDF", "DOCX"),
        ConversionError.UnsupportedConversion(null, "XLSX"),
        ConversionError.UnsupportedConversion("RAR5", null),
        ConversionError.UnsupportedConversion(null, null),
        ConversionError.PasswordRequired,
        ConversionError.WrongPassword,
        ConversionError.InvalidPageRange,
        ConversionError.EmptyDocument,
        ConversionError.NoAudioTrack,
        ConversionError.NoTextSubtitleTrack,
        ConversionError.FileSizeLimitExceeded("512 MB"),
        ConversionError.FileSizeLimitExceeded(null),
        ConversionError.ArchivePathTraversal,
        ConversionError.InsufficientStorage,
        ConversionError.Cancelled,
        ConversionError.CodecFailure("hevc_mediacodec error -12"),
        ConversionError.CodecFailure(null),
        ConversionError.InvalidParameters("crf=99"),
        ConversionError.InvalidParameters(null),
        ConversionError.InvalidPipelineConfig,
        ConversionError.MissingSubtitleFile,
        ConversionError.UnsafeContentBlocked,
        ConversionError.CorruptedFile,
        ConversionError.EmptyOcrResult,
        ConversionError.PipelineStepFailed(2, ConversionError.WrongPassword),
        ConversionError.PipelineStepFailed(1, ConversionError.UnsupportedConversion("PDF", "DOCX")),
        ConversionError.Unknown("IO timeout"),
        ConversionError.Unknown(null)
    )

    @Test
    fun format_allErrorsAndAllFiveLanguagesAreNonBlankAndLocalized() {
        for (error in allErrors) {
            val formattedByLang = AppLanguage.entries.associateWith { lang ->
                ConversionErrorFormatter.format(error, lang)
            }
            for ((lang, text) in formattedByLang) {
                assertTrue(
                    "Blank message for $error in $lang",
                    text.isNotBlank()
                )
                assertFalse(
                    "Replacement character detected for $error in $lang: $text",
                    text.contains('\uFFFD')
                )
            }

            // EN and KO must contain zero Han characters.
            assertFalse(
                "EN leaked Han characters for $error: ${formattedByLang[AppLanguage.EN]}",
                hanRegex.containsMatchIn(formattedByLang.getValue(AppLanguage.EN))
            )
            assertFalse(
                "KO leaked Han characters for $error: ${formattedByLang[AppLanguage.KO]}",
                hanRegex.containsMatchIn(formattedByLang.getValue(AppLanguage.KO))
            )

            // ZH_CN and EN must not collide.
            assertNotEquals(
                "ZH_CN and EN should differ for $error",
                formattedByLang[AppLanguage.ZH_CN],
                formattedByLang[AppLanguage.EN]
            )
            // JA and KO must not fall back to ZH_CN.
            assertNotEquals(
                "JA should differ from ZH_CN for $error",
                formattedByLang[AppLanguage.ZH_CN],
                formattedByLang[AppLanguage.JA]
            )
            assertNotEquals(
                "KO should differ from ZH_CN for $error",
                formattedByLang[AppLanguage.ZH_CN],
                formattedByLang[AppLanguage.KO]
            )
        }
    }

    @Test
    fun localizeException_unwrapsConversionExceptionInNestedCauseChain() {
        val root = ConversionException(ConversionError.WrongPassword)
        val wrapped = RuntimeException("密码错误", IllegalStateException("wrapper", root))

        assertEquals(
            ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.EN),
            ConversionErrorFormatter.localizeException(wrapped, AppLanguage.EN)
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.JA),
            ConversionErrorFormatter.localizeException(wrapped, AppLanguage.JA)
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.KO),
            ConversionErrorFormatter.localizeException(wrapped, AppLanguage.KO)
        )
    }

    @Test
    fun localizeException_handlesCyclicCauseChainWithoutInfiniteLoop() {
        val a = RuntimeException("循环异常")
        val b = IllegalStateException("outer", a)
        a.initCause(b)

        val en = ConversionErrorFormatter.localizeException(a, AppLanguage.EN)
        assertTrue(en.isNotBlank())
        assertFalse("Expected no Han chars in EN: $en", hanRegex.containsMatchIn(en))
    }

    @Test
    fun localizeException_commonChineseEngineMessagesProduceZeroLeakageInEnKoJa() {
        val samples = listOf(
            "缓存源文件已失效，请重新导入",
            "密码不正确，请核对 PDF 密码后重试",
            "ZIP 解压密码错误，请核对后重试",
            "该 7Z 文件已加密，请输入解压密码后重试",
            "暂不支持对已加密 PDF 直接涂抹脱敏，请先使用「PDF 加密与解密」解锁",
            "压缩包包含非法路径穿越条目（Zip-Slip），已安全拦截",
            "归档解压体积超过安全上限（512 MB），已中止",
            "EPUB 章节总解压体积超过安全上限（64 MB），已中止",
            "PDF 文件不包含有效页面",
            "当前视频不包含音轨，无法提取音频",
            "当前视频不含文本字幕轨",
            "该视频内嵌的是图片字幕（pgs），暂不支持直接导出为纯文本字幕",
            "页码范围未匹配到任何有效页面（共 12 页）",
            "转换已取消",
            "暂不支持 PDF → DOCX",
            "离线 OCR 暂不支持导出为 XLSX",
            "7Z 暂不支持加密打包，请改用加密 ZIP（AES-256）或清空密码",
            "暂不支持加密 RAR 解压，请改用 7Z 或加密 ZIP",
            "存储空间不足，无法完成导出",
            "未找到待增强的文档或图片",
            "DOC 文件为空或不存在",
            "检测到不安全的 XML 实体声明（<!ENTITY），已安全拦截",
            "FFmpeg 无损清除媒体元数据失败，请检查文件封装格式是否完整",
            "自动化流水线配置无效或步骤格式不兼容",
            "请同时选择一个视频文件和一个字幕文件（SRT/VTT/ASS）",
            "未在图片或文档中识别到可读文字（请确认画面清晰并选择对应识别语言）",
            "第 2 步执行失败：密码不正确，请核对 PDF 密码后重试",
            "JSON 对象未闭合",
            "WOFF2 表数量异常: 999",
            "数据引擎不支持输出格式: YAML",
            "未能解码到任何动画帧",
            "签名图片尺寸无效",
            "LIVP 文件中未包含视频轨"
        )

        // Only genuine Simplified-Chinese-only characters (excludes valid Japanese Shinjitai such as 画/体/与/径/截/将/硬/接/炸).
        val simplifiedOnlyInJa = Regex("[转码压缩页档频轨误储间败无为过仅该请进选设动们对这那发现产软网络连关闭开关锁钥拦积弹盘资]")

        for (raw in samples) {
            val ex = IllegalStateException(raw)

            val en = ConversionErrorFormatter.localizeException(ex, AppLanguage.EN)
            assertTrue("EN blank for '$raw'", en.isNotBlank())
            assertFalse("EN leaked Han for '$raw': $en", hanRegex.containsMatchIn(en))

            val ko = ConversionErrorFormatter.localizeException(ex, AppLanguage.KO)
            assertTrue("KO blank for '$raw'", ko.isNotBlank())
            assertFalse("KO leaked Han for '$raw': $ko", hanRegex.containsMatchIn(ko))

            val ja = ConversionErrorFormatter.localizeException(ex, AppLanguage.JA)
            assertTrue("JA blank for '$raw'", ja.isNotBlank())
            assertNotEquals("JA echoed raw Chinese '$raw'", raw, ja)
            assertFalse("JA leaked Simplified Chinese for '$raw': $ja", simplifiedOnlyInJa.containsMatchIn(ja))

            val zhTw = ConversionErrorFormatter.localizeException(ex, AppLanguage.ZH_TW)
            assertTrue("ZH_TW blank for '$raw'", zhTw.isNotBlank())
            assertNotEquals("ZH_TW echoed raw Simplified Chinese '$raw'", raw, zhTw)
        }
    }

    @Test
    fun localizeException_preservesAsciiTechnicalDetailsWhileHidingRawChineseDetails() {
        val enAscii = ConversionErrorFormatter.localizeException(
            RuntimeException("Socket timeout after 10s"),
            AppLanguage.EN
        )
        assertTrue(enAscii.contains("Socket timeout after 10s"))
        assertTrue(enAscii.startsWith("Conversion failed:"))

        val jaAscii = ConversionErrorFormatter.localizeException(
            RuntimeException("MediaCodec init error -12"),
            AppLanguage.JA
        )
        assertTrue(jaAscii.contains("MediaCodec init error -12"))

        val enRawChinese = ConversionErrorFormatter.localizeException(
            RuntimeException("底层未知异常：内部状态异常"),
            AppLanguage.EN
        )
        assertFalse(hanRegex.containsMatchIn(enRawChinese))
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.Unknown(null), AppLanguage.EN),
            enRawChinese
        )
    }

    @Test
    fun localizeException_mapsSpecialExceptionTypesAndExtractsFormatsAndLimits() {
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.Cancelled, AppLanguage.EN),
            ConversionErrorFormatter.localizeException(CancellationException("stop"), AppLanguage.EN)
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.SourceMissing, AppLanguage.KO),
            ConversionErrorFormatter.localizeException(FileNotFoundException(), AppLanguage.KO)
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.FileSizeLimitExceeded("512 MB"), AppLanguage.EN),
            ConversionErrorFormatter.localizeException(
                IllegalStateException("归档解压体积超过安全上限（512 MB），已中止"),
                AppLanguage.EN
            )
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.UnsupportedConversion("PDF", "DOCX"), AppLanguage.EN),
            ConversionErrorFormatter.localizeException(
                UnsupportedOperationException("暂不支持 PDF → DOCX"),
                AppLanguage.EN
            )
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.UnsupportedConversion(null, "XLSX"), AppLanguage.EN),
            ConversionErrorFormatter.localizeException(
                UnsupportedOperationException("离线 OCR 暂不支持导出为 XLSX"),
                AppLanguage.EN
            )
        )
        assertEquals(
            ConversionErrorFormatter.format(ConversionError.UnsupportedConversion("7Z", null), AppLanguage.EN),
            ConversionErrorFormatter.localizeException(
                IllegalArgumentException("7Z 暂不支持加密打包，请改用加密 ZIP（AES-256）或清空密码"),
                AppLanguage.EN
            )
        )
    }

    @Test
    fun format_pipelineStepFailedMatchesAllFiveLocalesWithoutHanLeakageInEnKo() {
        val error = ConversionError.PipelineStepFailed(3, ConversionError.WrongPassword)

        assertEquals(
            "第 3 步失败：${ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.ZH_CN)}",
            ConversionErrorFormatter.format(error, AppLanguage.ZH_CN)
        )
        assertEquals(
            "第 3 步失敗：${ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.ZH_TW)}",
            ConversionErrorFormatter.format(error, AppLanguage.ZH_TW)
        )
        val en = ConversionErrorFormatter.format(error, AppLanguage.EN)
        assertEquals(
            "Step 3 failed: ${ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.EN)}",
            en
        )
        assertFalse("EN leaked Han: $en", hanRegex.containsMatchIn(en))

        val ko = ConversionErrorFormatter.format(error, AppLanguage.KO)
        assertEquals(
            "3단계 실패: ${ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.KO)}",
            ko
        )
        assertFalse("KO leaked Han: $ko", hanRegex.containsMatchIn(ko))

        assertEquals(
            "ステップ 3 で失敗しました：${ConversionErrorFormatter.format(ConversionError.WrongPassword, AppLanguage.JA)}",
            ConversionErrorFormatter.format(error, AppLanguage.JA)
        )
    }

    @Test
    fun localizeException_realEngineAuditMessagesMapToSpecificTypedErrors() {
        val simplifiedOnlyInJa = Regex("[转码压缩页档频轨误储间败无为过仅该请进选设动们对这那发现产软网络连关闭开关锁钥拦积弹盘资]")
        val expectedMappings = listOf(
            "JSON 对象未闭合" to ConversionError.CorruptedFile,
            "WOFF2 表数量异常: 999" to ConversionError.CorruptedFile,
            "数据引擎不支持输出格式: YAML" to ConversionError.UnsupportedConversion(null, "YAML"),
            "未能解码到任何动画帧" to ConversionError.CodecFailure("未能解码到任何动画帧"),
            "签名图片尺寸无效" to ConversionError.CorruptedFile,
            "LIVP 文件中未包含视频轨" to ConversionError.EmptyDocument,
            "暂不支持清除 EXIF" to ConversionError.UnsupportedConversion("EXIF", null),
            "暂不支持加密 RAR" to ConversionError.UnsupportedConversion("RAR", null),
            "不支持输入格式: HEIF" to ConversionError.UnsupportedConversion("HEIF", null),
            "第 2 步执行失败：密码不正确，请核对 PDF 密码后重试" to
                ConversionError.PipelineStepFailed(2, ConversionError.WrongPassword)
        )

        for ((raw, expectedError) in expectedMappings) {
            val ex = IllegalStateException(raw)
            for (lang in AppLanguage.entries) {
                val actual = ConversionErrorFormatter.localizeException(ex, lang)
                val expected = ConversionErrorFormatter.format(expectedError, lang)
                assertEquals("Unexpected mapping for '$raw' in $lang", expected, actual)
                assertNotEquals(
                    "Must not fall back to Unknown for '$raw' in $lang",
                    ConversionErrorFormatter.format(ConversionError.Unknown(raw), lang),
                    actual
                )
                if (lang == AppLanguage.EN || lang == AppLanguage.KO) {
                    assertFalse("Han leaked for '$raw' in $lang: $actual", hanRegex.containsMatchIn(actual))
                }
                if (lang == AppLanguage.JA) {
                    assertFalse(
                        "Simplified Chinese leaked for '$raw' in JA: $actual",
                        simplifiedOnlyInJa.containsMatchIn(actual)
                    )
                }
                if (lang == AppLanguage.ZH_TW) {
                    assertNotEquals("ZH_TW echoed raw Simplified Chinese '$raw'", raw, actual)
                }
            }
        }

        // Guard against nested pipeline prefix causing infinite recursion or losing wrapper.
        val nested = ConversionErrorFormatter.localizeException(
            IllegalStateException("第 2 步执行失败：第 1 步执行失败：密码不正确"),
            AppLanguage.EN
        )
        assertEquals(
            ConversionErrorFormatter.format(
                ConversionError.PipelineStepFailed(2, ConversionError.WrongPassword),
                AppLanguage.EN
            ),
            nested
        )
        assertFalse(hanRegex.containsMatchIn(nested))

        // Unknown inner message still preserves pipeline step number without leaking Chinese in EN.
        val unknownInner = ConversionErrorFormatter.localizeException(
            IllegalStateException("第 4 步执行失败：底层未知状态"),
            AppLanguage.EN
        )
        assertEquals(
            ConversionErrorFormatter.format(
                ConversionError.PipelineStepFailed(4, ConversionError.Unknown(null)),
                AppLanguage.EN
            ),
            unknownInner
        )
        assertFalse(hanRegex.containsMatchIn(unknownInner))
    }
}
