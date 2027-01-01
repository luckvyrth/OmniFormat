package com.omniformat.app

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.DuotonePreset
import com.omniformat.app.ui.theme.OmniStrings
import com.omniformat.app.ui.theme.buildEnStrings
import com.omniformat.app.ui.theme.buildJaStrings
import com.omniformat.app.ui.theme.buildKoStrings
import com.omniformat.app.ui.theme.buildZhCnStrings
import com.omniformat.app.ui.theme.buildZhTwStrings
import com.omniformat.app.ui.theme.stringsForLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class V121StringsSplitIntegrityTest {

    @Test
    fun allLanguages_returnNonNullAndDistinctInstances() {
        val languages = AppLanguage.entries
        assertEquals(5, languages.size)
        val instances = languages.map { lang ->
            val strings = stringsForLanguage(lang)
            assertNotNull("stringsForLanguage($lang) must not be null", strings)
            strings
        }
        for (i in instances.indices) {
            for (j in i + 1 until instances.size) {
                assertNotSame(
                    "Different languages (${languages[i]} vs ${languages[j]}) must not share an instance",
                    instances[i],
                    instances[j]
                )
            }
        }
        assertEquals(
            "Each language must have a distinct tabHome label",
            5,
            instances.map { it.tabHome }.toSet().size
        )
        assertEquals(
            "Each language must have a distinct heroPrompt label",
            5,
            instances.map { it.heroPrompt }.toSet().size
        )
    }

    @Test
    fun stringsForLanguage_returnsSameSingletonReferenceSequentiallyAndConcurrently() {
        for (lang in AppLanguage.entries) {
            val first = stringsForLanguage(lang)
            val second = stringsForLanguage(lang)
            assertSame("Expected cached singleton reference for $lang", first, second)
        }

        val threadCount = 8
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threadCount)
        val failure = AtomicReference<Throwable?>(null)
        val pool = Executors.newFixedThreadPool(threadCount)
        try {
            repeat(threadCount) {
                pool.execute {
                    try {
                        startGate.await(5, TimeUnit.SECONDS)
                        repeat(50) {
                            for (lang in AppLanguage.entries) {
                                val a = stringsForLanguage(lang)
                                val b = stringsForLanguage(lang)
                                assertSame("Concurrent mismatch for $lang", a, b)
                            }
                        }
                    } catch (t: Throwable) {
                        failure.compareAndSet(null, t)
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertTrue("Concurrent lookup timed out", doneGate.await(15, TimeUnit.SECONDS))
            val err = failure.get()
            if (err != null) throw AssertionError("Concurrent strings lookup failed", err)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun internalBuilders_matchCachedLanguagePayloads() {
        val pairs: List<Pair<AppLanguage, OmniStrings>> = listOf(
            AppLanguage.ZH_CN to buildZhCnStrings(),
            AppLanguage.ZH_TW to buildZhTwStrings(),
            AppLanguage.EN to buildEnStrings(),
            AppLanguage.KO to buildKoStrings(),
            AppLanguage.JA to buildJaStrings()
        )
        for ((lang, fresh) in pairs) {
            val cached = stringsForLanguage(lang)
            assertNotSame("Fresh builder call should allocate a new instance for $lang", cached, fresh)
            assertEquals(cached.tabHome, fresh.tabHome)
            assertEquals(cached.tabTools, fresh.tabTools)
            assertEquals(cached.tabSettings, fresh.tabSettings)
            assertEquals(cached.heroPrompt, fresh.heroPrompt)
            assertEquals(cached.importingHint, fresh.importingHint)
            assertEquals(cached.settingsLanguageTitle, fresh.settingsLanguageTitle)
            assertEquals(
                cached.batchFilesArchiveSourceName("sample.pdf", 3),
                fresh.batchFilesArchiveSourceName("sample.pdf", 3)
            )
            assertEquals(cached.uiCraft.duotoneLabels, fresh.uiCraft.duotoneLabels)
        }
    }

    @Test
    fun allFiveLanguages_preserveKeyMultibyteSamplesWithoutEncodingCorruption() {
        val zhCn = stringsForLanguage(AppLanguage.ZH_CN)
        assertEquals("首页", zhCn.tabHome)
        assertEquals("选择或从其他应用分享文件", zhCn.heroPrompt)
        assertEquals("正在流式读取并识别文件格式…", zhCn.importingHint)
        assertEquals("界面语言", zhCn.settingsLanguageTitle)
        assertEquals("a.pdf 等 3 个文件", zhCn.batchFilesArchiveSourceName("a.pdf", 3))

        val zhTw = stringsForLanguage(AppLanguage.ZH_TW)
        assertEquals("首頁", zhTw.tabHome)
        assertEquals("選擇或從其他應用程式分享檔案", zhTw.heroPrompt)
        assertEquals("正在讀取並辨識檔案格式…", zhTw.importingHint)
        assertEquals("介面語言", zhTw.settingsLanguageTitle)
        assertEquals("a.pdf 等 3 個檔案", zhTw.batchFilesArchiveSourceName("a.pdf", 3))

        val en = stringsForLanguage(AppLanguage.EN)
        assertEquals("Home", en.tabHome)
        assertEquals("Pick files or share from other apps", en.heroPrompt)
        assertEquals("Reading and detecting file formats…", en.importingHint)
        assertEquals("Language", en.settingsLanguageTitle)
        assertEquals("a.pdf & 3 files", en.batchFilesArchiveSourceName("a.pdf", 3))

        val ko = stringsForLanguage(AppLanguage.KO)
        assertEquals("홈", ko.tabHome)
        assertEquals("파일 선택 또는 다른 앱에서 공유", ko.heroPrompt)
        assertEquals("파일 형식을 읽고 분석하는 중…", ko.importingHint)
        assertEquals("언어", ko.settingsLanguageTitle)
        assertEquals("a.pdf 외 3개 파일", ko.batchFilesArchiveSourceName("a.pdf", 3))

        val ja = stringsForLanguage(AppLanguage.JA)
        assertEquals("ホーム", ja.tabHome)
        assertEquals("ファイルを選択または他アプリから共有", ja.heroPrompt)
        assertEquals("ファイルを読み込んで形式を判定中…", ja.importingHint)
        assertEquals("表示言語", ja.settingsLanguageTitle)
        assertEquals("a.pdf ほか 3 件", ja.batchFilesArchiveSourceName("a.pdf", 3))

        for (lang in AppLanguage.entries) {
            val root = stringsForLanguage(lang)
            val containers = listOf(
                "OmniStrings" to root,
                "MediaToolExtraStrings" to root.mediaExtras,
                "OcrToolStrings" to root.ocr,
                "WorkflowExtraStrings" to root.workflowExtras,
                "UiCraftStrings" to root.uiCraft,
                "Track1ToolkitStrings" to root.track1,
                "Track2FlowStrings" to root.track2,
                "RouteBDocSuiteStrings" to root.routeB,
                "RouteCPrivacyStrings" to root.routeC,
                "V110FeatureStrings" to root.v110,
                "V120FeatureStrings" to root.v120
            )
            for ((groupName, obj) in containers) {
                for (field in obj.javaClass.declaredFields) {
                    if (field.type == String::class.java) {
                        field.isAccessible = true
                        val value = field.get(obj) as? String
                        assertFalse("Blank string in $lang / $groupName.${field.name}", value.isNullOrBlank())
                        assertFalse(
                            "Replacement char U+FFFD found in $lang / $groupName.${field.name}",
                            value!!.contains('\uFFFD')
                        )
                    }
                }
            }
            assertEquals(
                "DuotonePreset labels incomplete for $lang",
                DuotonePreset.entries.toSet(),
                root.uiCraft.duotoneLabels.keys
            )
            root.uiCraft.duotoneLabels.forEach { (preset, label) ->
                assertFalse("Blank duotone label for $lang / $preset", label.isBlank())
                assertFalse("Corrupted duotone label for $lang / $preset", label.contains('\uFFFD'))
            }
        }
    }
}
