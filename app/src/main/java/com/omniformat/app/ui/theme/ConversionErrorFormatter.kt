package com.omniformat.app.ui.theme

import com.omniformat.app.domain.model.AppLanguage
import com.omniformat.app.domain.model.ConversionError
import com.omniformat.app.domain.model.ConversionException
import kotlinx.coroutines.CancellationException
import java.io.FileNotFoundException
import java.nio.file.NoSuchFileException
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Formats [ConversionError] values and legacy engine exceptions into idiomatic localized messages
 * across all 5 [AppLanguage] locales without leaking raw Simplified Chinese strings into other locales.
 */
object ConversionErrorFormatter {

    private const val MAX_CAUSE_DEPTH = 16
    private const val MAX_DETAIL_LENGTH = 160

    private val HAN_REGEX = Regex("[\\u4e00-\\u9fff\\u3400-\\u4dbf]")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val SIZE_LIMIT_REGEX = Regex("""(\d+(?:\.\d+)?)\s*(GB|MB|KB|B)\b""", RegexOption.IGNORE_CASE)
    private val ARROW_PAIR_REGEX = Regex("""([A-Za-z0-9][A-Za-z0-9._+-]{0,14})\s*(?:→|->)\s*([A-Za-z0-9][A-Za-z0-9._+-]{0,14})""")
    private val EXPORT_TARGET_REGEX = Regex("""(?:导出为|输出为|输出|转为|转换为)\s*([A-Za-z0-9][A-Za-z0-9._+-]{0,14})""")
    private val UNSUPPORTED_LEADING_SOURCE_REGEX = Regex("""^([A-Z0-9][A-Z0-9._+-]{1,10})\s*(?:暂)?不支持""")
    private val UNSUPPORTED_FORMAT_REGEX = Regex("""不支持(?:输入|输出|导出|多文件打包输出为)?格式[:：]?\s*([A-Za-z0-9._+-]+)""")
    private val UNSUPPORTED_CLEAR_REGEX = Regex("""暂不支持清除\s*([A-Z0-9]+)""")
    private val UNSUPPORTED_ENCRYPT_REGEX = Regex("""不支持加密\s*([A-Z0-9]+)""")
    private val UNSUPPORTED_AFTER_KEYWORD_REGEX = Regex("""(?:暂不支持|不支持)\s*(?:加密\s*|清除\s*)?([A-Z0-9][A-Z0-9._+-]{1,10})\b""")
    private val PIPELINE_STEP_REGEX = Regex("""^第\s*(\d+)\s*步执行失败[:：]\s*(.+)$""", RegexOption.DOT_MATCHES_ALL)

    fun format(error: ConversionError, language: AppLanguage): String = when (error) {
        ConversionError.SourceMissing -> when (language) {
            AppLanguage.ZH_CN -> "源文件不存在、已失效或无法读取，请重新导入"
            AppLanguage.ZH_TW -> "來源檔案不存在、已失效或無法讀取，請重新匯入"
            AppLanguage.EN -> "Source file is missing, expired, or unreadable. Please re-import it."
            AppLanguage.KO -> "원본 파일이 없거나 만료되었거나 읽을 수 없습니다. 다시 가져와 주세요."
            AppLanguage.JA -> "元のファイルが見つからないか、期限切れまたは読み込めません。再度インポートしてください。"
        }

        is ConversionError.UnsupportedConversion -> {
            val src = sanitizeFormatToken(error.sourceLabel, language)
            val tgt = sanitizeFormatToken(error.targetLabel, language)
            when {
                src != null && tgt != null -> when (language) {
                    AppLanguage.ZH_CN -> "暂不支持将 $src 转换为 $tgt"
                    AppLanguage.ZH_TW -> "暫不支援將 $src 轉換為 $tgt"
                    AppLanguage.EN -> "Conversion from $src to $tgt is not supported."
                    AppLanguage.KO -> "$src 에서 $tgt (으)로 변환하는 것은 지원되지 않습니다."
                    AppLanguage.JA -> "$src から $tgt への変換には対応していません。"
                }
                tgt != null -> when (language) {
                    AppLanguage.ZH_CN -> "暂不支持导出为 $tgt 格式"
                    AppLanguage.ZH_TW -> "暫不支援匯出為 $tgt 格式"
                    AppLanguage.EN -> "Exporting to $tgt is not supported."
                    AppLanguage.KO -> "$tgt 형식으로 내보내는 것은 지원되지 않습니다."
                    AppLanguage.JA -> "$tgt 形式への書き出しには対応していません。"
                }
                src != null -> when (language) {
                    AppLanguage.ZH_CN -> "暂不支持处理 $src 格式"
                    AppLanguage.ZH_TW -> "暫不支援處理 $src 格式"
                    AppLanguage.EN -> "The $src format is not supported for this operation."
                    AppLanguage.KO -> "이 작업에서는 $src 형식을 지원하지 않습니다."
                    AppLanguage.JA -> "この操作は $src 形式に対応していません。"
                }
                else -> when (language) {
                    AppLanguage.ZH_CN -> "暂不支持该目标格式或转换路径"
                    AppLanguage.ZH_TW -> "暫不支援此目標格式或轉換路徑"
                    AppLanguage.EN -> "This target format or conversion path is not supported."
                    AppLanguage.KO -> "이 대상 형식 또는 변환 경로는 지원되지 않습니다."
                    AppLanguage.JA -> "この出力形式または変換ルートには対応していません。"
                }
            }
        }

        ConversionError.PasswordRequired -> when (language) {
            AppLanguage.ZH_CN -> "文件已加密，请先输入解密密码后重试"
            AppLanguage.ZH_TW -> "檔案已加密，請先輸入解密密碼後重試"
            AppLanguage.EN -> "This file is encrypted. Please enter the password and try again."
            AppLanguage.KO -> "파일이 암호화되어 있습니다. 비밀번호를 입력한 후 다시 시도해 주세요."
            AppLanguage.JA -> "ファイルは暗号化されています。パスワードを入力して再試行してください。"
        }

        ConversionError.WrongPassword -> when (language) {
            AppLanguage.ZH_CN -> "密码不正确，请核对后重试"
            AppLanguage.ZH_TW -> "密碼不正確，請核對後重試"
            AppLanguage.EN -> "Incorrect password. Please verify it and try again."
            AppLanguage.KO -> "비밀번호가 올바르지 않습니다. 확인 후 다시 시도해 주세요."
            AppLanguage.JA -> "パスワードが正しくありません。確認して再試行してください。"
        }

        ConversionError.InvalidPageRange -> when (language) {
            AppLanguage.ZH_CN -> "PDF 页码范围无效或未匹配到任何页面"
            AppLanguage.ZH_TW -> "PDF 頁碼範圍無效或未符合任何頁面"
            AppLanguage.EN -> "Invalid PDF page range or no matching pages found."
            AppLanguage.KO -> "PDF 페이지 범위가 올바르지 않거나 일치하는 페이지가 없습니다."
            AppLanguage.JA -> "PDF のページ範囲が無効か、該当するページがありません。"
        }

        ConversionError.EmptyDocument -> when (language) {
            AppLanguage.ZH_CN -> "文件为空或不包含任何有效页面与内容"
            AppLanguage.ZH_TW -> "檔案為空或不包含任何有效頁面與內容"
            AppLanguage.EN -> "The file is empty or contains no valid pages or content."
            AppLanguage.KO -> "파일이 비어 있거나 유효한 페이지 및 내용이 없습니다."
            AppLanguage.JA -> "ファイルが空であるか、有効なページまたは内容が含まれていません。"
        }

        ConversionError.NoAudioTrack -> when (language) {
            AppLanguage.ZH_CN -> "当前视频不包含音频轨，无法执行此操作"
            AppLanguage.ZH_TW -> "目前影片不包含音訊軌，無法執行此操作"
            AppLanguage.EN -> "This video does not contain an audio track."
            AppLanguage.KO -> "이 동영상에는 오디오 트랙이 포함되어 있지 않습니다."
            AppLanguage.JA -> "この動画には音声トラックが含まれていません。"
        }

        ConversionError.NoTextSubtitleTrack -> when (language) {
            AppLanguage.ZH_CN -> "当前视频不包含可导出的文本字幕轨"
            AppLanguage.ZH_TW -> "目前影片不包含可匯出的文字字幕軌"
            AppLanguage.EN -> "This video does not contain an exportable text subtitle track."
            AppLanguage.KO -> "이 동영상에는 내보낼 수 있는 텍스트 자막 트랙이 없습니다."
            AppLanguage.JA -> "この動画には書き出し可能なテキスト字幕トラックが含まれていません。"
        }

        is ConversionError.FileSizeLimitExceeded -> {
            val limit = sanitizeDetail(error.limitDetail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (limit != null) {
                    "文件体积或内容超出安全上限（$limit），已中止处理"
                } else {
                    "文件体积或内容超出安全上限，已中止处理"
                }
                AppLanguage.ZH_TW -> if (limit != null) {
                    "檔案大小或內容超過安全上限（$limit），已中止處理"
                } else {
                    "檔案大小或內容超過安全上限，已中止處理"
                }
                AppLanguage.EN -> if (limit != null) {
                    "File size or content exceeded the safety limit ($limit) and was stopped."
                } else {
                    "File size or content exceeded the safety limit and was stopped."
                }
                AppLanguage.KO -> if (limit != null) {
                    "파일 크기 또는 내용이 안전 한도($limit)를 초과하여 작업이 중단되었습니다."
                } else {
                    "파일 크기 또는 내용이 안전 한도를 초과하여 작업이 중단되었습니다."
                }
                AppLanguage.JA -> if (limit != null) {
                    "ファイル容量または内容が安全上限（$limit）を超えたため中止しました。"
                } else {
                    "ファイル容量または内容が安全上限を超えたため中止しました。"
                }
            }
        }

        ConversionError.ArchivePathTraversal -> when (language) {
            AppLanguage.ZH_CN -> "检测到归档包含非法路径穿越条目，已安全拦截"
            AppLanguage.ZH_TW -> "偵測到壓縮檔包含不合法的路徑穿越項目，已安全攔截"
            AppLanguage.EN -> "Blocked an unsafe path traversal entry inside the archive."
            AppLanguage.KO -> "압축 파일 내 비정상 경로 탐색 항목이 감지되어 안전하게 차단되었습니다."
            AppLanguage.JA -> "アーカイブ内の不正なパストラバーサル項目を検出し、安全にブロックしました。"
        }

        ConversionError.InsufficientStorage -> when (language) {
            AppLanguage.ZH_CN -> "设备可用存储空间不足，请清理空间后重试"
            AppLanguage.ZH_TW -> "裝置可用儲存空間不足，請清理空間後重試"
            AppLanguage.EN -> "Not enough available storage space. Free up space and try again."
            AppLanguage.KO -> "기기의 저장 공간이 부족합니다. 공간을 확보한 후 다시 시도해 주세요."
            AppLanguage.JA -> "ストレージの空き容量が不足しています。容量を確保して再試行してください。"
        }

        ConversionError.Cancelled -> when (language) {
            AppLanguage.ZH_CN -> "任务已取消"
            AppLanguage.ZH_TW -> "任務已取消"
            AppLanguage.EN -> "Task was cancelled."
            AppLanguage.KO -> "작업이 취소되었습니다."
            AppLanguage.JA -> "タスクはキャンセルされました。"
        }

        is ConversionError.CodecFailure -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) {
                    "音视频或图像编解码失败：$detail"
                } else {
                    "音视频或图像编解码失败，请检查文件格式与设备兼容性"
                }
                AppLanguage.ZH_TW -> if (detail != null) {
                    "影音或影像編解碼失敗：$detail"
                } else {
                    "影音或影像編解碼失敗，請檢查檔案格式與裝置相容性"
                }
                AppLanguage.EN -> if (detail != null) {
                    "Media or image codec failed: $detail"
                } else {
                    "Media or image codec failed. Check the file format and device compatibility."
                }
                AppLanguage.KO -> if (detail != null) {
                    "미디어 또는 이미지 코덱 처리에 실패했습니다: $detail"
                } else {
                    "미디어 또는 이미지 코덱 처리에 실패했습니다. 파일 형식과 기기 호환성을 확인해 주세요."
                }
                AppLanguage.JA -> if (detail != null) {
                    "メディアまたは画像のコーデック処理に失敗しました: $detail"
                } else {
                    "メディアまたは画像のコーデック処理に失敗しました。形式と端末の互換性を確認してください。"
                }
            }
        }

        is ConversionError.InvalidParameters -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) {
                    "转换参数或输入条件无效：$detail"
                } else {
                    "转换参数或输入条件无效，请检查设置后重试"
                }
                AppLanguage.ZH_TW -> if (detail != null) {
                    "轉換參數或輸入條件無效：$detail"
                } else {
                    "轉換參數或輸入條件無效，請檢查設定後重試"
                }
                AppLanguage.EN -> if (detail != null) {
                    "Invalid conversion parameters: $detail"
                } else {
                    "Invalid conversion parameters or missing required input."
                }
                AppLanguage.KO -> if (detail != null) {
                    "변환 매개변수가 올바르지 않습니다: $detail"
                } else {
                    "변환 매개변수가 올바르지 않거나 필수 입력이 누락되었습니다."
                }
                AppLanguage.JA -> if (detail != null) {
                    "変換パラメータが無効です: $detail"
                } else {
                    "変換パラメータが無効か、必要な入力が不足しています。"
                }
            }
        }

        ConversionError.InvalidPipelineConfig -> when (language) {
            AppLanguage.ZH_CN -> "自动化流水线配置无效或步骤格式不兼容"
            AppLanguage.ZH_TW -> "自動化流程設定無效或步驟格式不相容"
            AppLanguage.EN -> "Invalid pipeline configuration or incompatible step formats."
            AppLanguage.KO -> "자동화 파이프라인 설정이 올바르지 않거나 단계 형식이 호환되지 않습니다."
            AppLanguage.JA -> "自動化パイプラインの設定が無効か、ステップの形式に互換性がありません。"
        }

        ConversionError.MissingSubtitleFile -> when (language) {
            AppLanguage.ZH_CN -> "请同时选择一个视频文件和一个字幕文件（SRT/VTT/ASS）"
            AppLanguage.ZH_TW -> "請同時選取一個影片檔案與一個字幕檔案（SRT/VTT/ASS）"
            AppLanguage.EN -> "Please select both a video file and a subtitle file (SRT/VTT/ASS)."
            AppLanguage.KO -> "동영상 파일과 자막 파일(SRT/VTT/ASS)을 모두 선택해 주세요."
            AppLanguage.JA -> "動画ファイルと字幕ファイル（SRT/VTT/ASS）の両方を選択してください。"
        }

        ConversionError.UnsafeContentBlocked -> when (language) {
            AppLanguage.ZH_CN -> "检测到不安全的 XML 实体声明或异常内容，已安全拦截"
            AppLanguage.ZH_TW -> "偵測到不安全的 XML 實體宣告或異常內容，已安全攔截"
            AppLanguage.EN -> "Blocked unsafe XML entity declarations or malicious document content."
            AppLanguage.KO -> "안전하지 않은 XML 엔티티 선언 또는 비정상 콘텐츠가 감지되어 차단되었습니다."
            AppLanguage.JA -> "安全でない XML エンティティ宣言または不正な内容を検出し、ブロックしました。"
        }

        ConversionError.CorruptedFile -> when (language) {
            AppLanguage.ZH_CN -> "文件已损坏、结构不完整或格式无法识别"
            AppLanguage.ZH_TW -> "檔案已損壞、結構不完整或格式無法識別"
            AppLanguage.EN -> "The file appears corrupted, truncated, or unrecognized."
            AppLanguage.KO -> "파일이 손상되었거나 불완전하거나 인식할 수 없는 형식입니다."
            AppLanguage.JA -> "ファイルが破損しているか、不完全または認識できない形式です。"
        }

        ConversionError.EmptyOcrResult -> when (language) {
            AppLanguage.ZH_CN -> "未识别到可读文字，请确认画面清晰并选择对应识别语言"
            AppLanguage.ZH_TW -> "未辨識到可讀文字，請確認畫面清晰並選擇對應辨識語言"
            AppLanguage.EN -> "No readable text detected. Check image clarity and selected OCR script."
            AppLanguage.KO -> "읽을 수 있는 텍스트를 인식하지 못했습니다. 선명도와 OCR 언어를 확인해 주세요."
            AppLanguage.JA -> "読み取れる文字を認識できませんでした。画質と認識言語を確認してください。"
        }

        is ConversionError.PipelineStepFailed -> when (language) {
            AppLanguage.ZH_CN -> "第 ${error.stepNumber} 步失败：${format(error.causeError, language)}"
            AppLanguage.ZH_TW -> "第 ${error.stepNumber} 步失敗：${format(error.causeError, language)}"
            AppLanguage.EN -> "Step ${error.stepNumber} failed: ${format(error.causeError, language)}"
            AppLanguage.KO -> "${error.stepNumber}단계 실패: ${format(error.causeError, language)}"
            AppLanguage.JA -> "ステップ ${error.stepNumber} で失敗しました：${format(error.causeError, language)}"
        }

        is ConversionError.BackupInvalid -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "备份文件无效或已损坏（$detail）" else "备份文件无效、已损坏或非由 OmniFormat 生成"
                AppLanguage.ZH_TW -> if (detail != null) "備份檔案無效或已損壞（$detail）" else "備份檔案無效、已損壞或非由 OmniFormat 產生"
                AppLanguage.EN -> if (detail != null) "Invalid or corrupted backup file ($detail)." else "Invalid, corrupted, or unrecognized OmniFormat backup file."
                AppLanguage.KO -> if (detail != null) "백업 파일이 유효하지 않거나 손상되었습니다 ($detail)." else "백업 파일이 유효하지 않거나 손상되었거나 OmniFormat에서 생성되지 않았습니다."
                AppLanguage.JA -> if (detail != null) "バックアップファイルが無効または破損しています（$detail）" else "バックアップファイルが無効か破損しているか、OmniFormat で作成されていません。"
            }
        }

        ConversionError.BackupWriteFailed -> when (language) {
            AppLanguage.ZH_CN -> "备份写入、快照或恢复提交失败，请检查可用空间后重试"
            AppLanguage.ZH_TW -> "備份寫入、快照或還原提交失敗，請檢查可用空間後重試"
            AppLanguage.EN -> "Failed to write backup, rollback snapshot, or commit restore. Check available storage and try again."
            AppLanguage.KO -> "백업 저장, 스냅샷 생성 또는 복원 커밋에 실패했습니다. 저장 공간을 확인한 후 다시 시도해 주세요."
            AppLanguage.JA -> "バックアップの書き込み、スナップショット作成、または復元の適用に失敗しました。空き容量を確認して再試行してください。"
        }

        is ConversionError.UnsupportedBackupSchema -> when (language) {
            AppLanguage.ZH_CN -> "备份版本（v${error.version}）高于当前应用支持范围，请先更新 OmniFormat"
            AppLanguage.ZH_TW -> "備份版本（v${error.version}）高於目前應用程式支援範圍，請先更新 OmniFormat"
            AppLanguage.EN -> "Backup version (v${error.version}) is newer than supported. Please update OmniFormat first."
            AppLanguage.KO -> "백업 버전(v${error.version})이 현재 앱에서 지원하는 범위보다 높습니다. 먼저 OmniFormat을 업데이트해 주세요."
            AppLanguage.JA -> "バックアップのバージョン（v${error.version}）は現在のアプリでは未対応です。先に OmniFormat を更新してください。"
        }

        is ConversionError.DuplicateArchiveEntry -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "检测到重复的归档条目路径（$detail），已安全拦截" else "检测到重复的归档条目路径，已安全拦截"
                AppLanguage.ZH_TW -> if (detail != null) "偵測到重複的封存項目路徑（$detail），已安全攔截" else "偵測到重複的封存項目路徑，已安全攔截"
                AppLanguage.EN -> if (detail != null) "Blocked duplicate archive entry path ($detail)." else "Blocked duplicate entry path inside the archive."
                AppLanguage.KO -> if (detail != null) "중복된 압축 항목 경로($detail)가 감지되어 안전하게 차단되었습니다." else "압축 파일 내 중복된 항목 경로가 감지되어 안전하게 차단되었습니다."
                AppLanguage.JA -> if (detail != null) "重複するアーカイブ項目パス（$detail）を検出し、安全にブロックしました。" else "アーカイブ内の重複する項目パスを検出し、安全にブロックしました。"
            }
        }

        is ConversionError.SignatureInvalid -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "签名图片无效、格式错误或已损坏（$detail）" else "签名图片无效或无法读取，请重新生成签名"
                AppLanguage.ZH_TW -> if (detail != null) "簽名圖片無效、格式錯誤或已損壞（$detail）" else "簽名圖片無效或無法讀取，請重新產生簽名"
                AppLanguage.EN -> if (detail != null) "Invalid or corrupted signature image ($detail)." else "Invalid or unreadable signature image. Please recreate the signature."
                AppLanguage.KO -> if (detail != null) "서명 이미지가 유효하지 않거나 손상되었습니다 ($detail)." else "서명 이미지가 유효하지 않거나 읽을 수 없습니다. 서명을 다시 생성해 주세요."
                AppLanguage.JA -> if (detail != null) "署名画像が無効または破損しています（$detail）" else "署名画像が無効か読み込めません。署名を再作成してください。"
            }
        }

        ConversionError.SameSourceAndTarget -> when (language) {
            AppLanguage.ZH_CN -> "输出文件路径不能与源文件相同"
            AppLanguage.ZH_TW -> "輸出檔案路徑不能與來源檔案相同"
            AppLanguage.EN -> "Output file path cannot be the same as the source file."
            AppLanguage.KO -> "출력 파일 경로는 원본 파일과 같을 수 없습니다."
            AppLanguage.JA -> "出力ファイルのパスは元ファイルと同じにできません。"
        }

        ConversionError.NotEnoughInputs -> when (language) {
            AppLanguage.ZH_CN -> "输入文件或素材数量不足，无法执行此操作"
            AppLanguage.ZH_TW -> "輸入檔案或素材數量不足，無法執行此操作"
            AppLanguage.EN -> "Not enough input files or items to perform this operation."
            AppLanguage.KO -> "이 작업을 수행하기 위한 입력 파일 또는 항목이 부족합니다."
            AppLanguage.JA -> "この操作を実行するための入力ファイルまたは項目が不足しています。"
        }

        is ConversionError.MissingRequiredContent -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "文件缺少必需内部内容：$detail" else "文件缺少必需内部结构或数据"
                AppLanguage.ZH_TW -> if (detail != null) "檔案缺少必要內部內容：$detail" else "檔案缺少必要內部結構或資料"
                AppLanguage.EN -> if (detail != null) "File is missing required internal content: $detail" else "File is missing required internal structure or data."
                AppLanguage.KO -> if (detail != null) "파일에 필수 내부 콘텐츠가 누락되었습니다: $detail" else "파일에 필수 내부 구조 또는 데이터가 누락되었습니다."
                AppLanguage.JA -> if (detail != null) "ファイルに必要な内部データが不足しています: $detail" else "ファイルに必要な内部構造またはデータが不足しています。"
            }
        }

        is ConversionError.OutputGenerationFailed -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "未能生成有效输出文件：$detail" else "未能生成有效输出文件，请检查输入文件与空间后重试"
                AppLanguage.ZH_TW -> if (detail != null) "未能產生有效輸出檔案：$detail" else "未能產生有效輸出檔案，請檢查輸入檔案與空間後重試"
                AppLanguage.EN -> if (detail != null) "Failed to generate output file: $detail" else "Failed to generate a valid output file. Check the input and try again."
                AppLanguage.KO -> if (detail != null) "유효한 출력 파일을 생성하지 못했습니다: $detail" else "유효한 출력 파일을 생성하지 못했습니다. 입력 파일과 저장 공간을 확인해 주세요."
                AppLanguage.JA -> if (detail != null) "有効な出力ファイルを生成できませんでした: $detail" else "有効な出力ファイルを生成できませんでした。入力ファイルと空き容量を確認してください。"
            }
        }

        is ConversionError.InvalidFontFile -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "字体文件结构无效或已损坏（$detail）" else "字体文件结构无效、不完整或已损坏"
                AppLanguage.ZH_TW -> if (detail != null) "字體檔案結構無效或已損壞（$detail）" else "字體檔案結構無效、不完整或已損壞"
                AppLanguage.EN -> if (detail != null) "Invalid or corrupted font file ($detail)." else "Invalid, truncated, or corrupted font file."
                AppLanguage.KO -> if (detail != null) "글꼴 파일 구조가 유효하지 않거나 손상되었습니다 ($detail)." else "글꼴 파일 구조가 유효하지 않거나 손상되었습니다."
                AppLanguage.JA -> if (detail != null) "フォントファイルの構造が無効または破損しています（$detail）" else "フォントファイルの構造が無効か破損しています。"
            }
        }

        is ConversionError.InvalidSubtitleData -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "未解析到有效字幕时间轴或歌词（$detail）" else "未解析到有效字幕时间轴对白或歌词"
                AppLanguage.ZH_TW -> if (detail != null) "未解析到有效字幕時間軸或歌詞（$detail）" else "未解析到有效字幕時間軸對白或歌詞"
                AppLanguage.EN -> if (detail != null) "No valid subtitle cues or lyrics found ($detail)." else "No valid subtitle cues or lyrics were found."
                AppLanguage.KO -> if (detail != null) "유효한 자막 타임라인 또는 가사를 찾을 수 없습니다 ($detail)." else "유효한 자막 타임라인 또는 가사를 찾을 수 없습니다."
                AppLanguage.JA -> if (detail != null) "有効な字幕タイムラインまたは歌詞が見つかりませんでした（$detail）" else "有効な字幕タイムラインまたは歌詞が見つかりませんでした。"
            }
        }

        is ConversionError.InvalidTimeRange -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "时间范围无效（$detail），请重新调整起止时间" else "裁剪时间范围无效，请确认结束时间大于开始时间"
                AppLanguage.ZH_TW -> if (detail != null) "時間範圍無效（$detail），請重新調整起訖時間" else "剪裁時間範圍無效，請確認結束時間大於開始時間"
                AppLanguage.EN -> if (detail != null) "Invalid time range ($detail). Please adjust start and end times." else "Invalid trim time range. End time must be after start time."
                AppLanguage.KO -> if (detail != null) "시간 범위가 올바르지 않습니다 ($detail). 시작/종료 시간을 조정해 주세요." else "자르기 시간 범위가 올바르지 않습니다. 종료 시간은 시작 시간보다 뒤여야 합니다."
                AppLanguage.JA -> if (detail != null) "時間範囲が無効です（$detail）。開始・終了時間を調整してください。" else "トリミング時間範囲が無効です。終了時間は開始時間より後にしてください。"
            }
        }

        is ConversionError.InvalidDataSyntax -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "数据结构语法错误或超出安全嵌套层数（$detail）" else "数据结构语法错误，请检查文件内容"
                AppLanguage.ZH_TW -> if (detail != null) "資料結構語法錯誤或超過安全巢狀層數（$detail）" else "資料結構語法錯誤，請檢查檔案內容"
                AppLanguage.EN -> if (detail != null) "Malformed data syntax or nesting limit exceeded ($detail)." else "Malformed structured data syntax. Please check the file content."
                AppLanguage.KO -> if (detail != null) "데이터 구문이 잘못되었거나 중첩 한도를 초과했습니다 ($detail)." else "데이터 구문이 올바르지 않습니다. 파일 내용을 확인해 주세요."
                AppLanguage.JA -> if (detail != null) "データ構文が不正か、入れ子上限を超えています（$detail）" else "データ構文が不正です。ファイル内容を確認してください。"
            }
        }

        is ConversionError.FeatureUnavailableInFoss -> {
            val feature = sanitizeDetail(error.featureName, language)
            when (language) {
                AppLanguage.ZH_CN -> if (feature != null) {
                    "「$feature」仅在完整版中提供，FOSS 纯净版不含相关专有依赖"
                } else {
                    "此功能仅在完整版中提供，FOSS 纯净版不含相关专有依赖"
                }
                AppLanguage.ZH_TW -> if (feature != null) {
                    "「$feature」僅於完整版提供，FOSS 純淨版不含相關專有元件"
                } else {
                    "此功能僅於完整版提供，FOSS 純淨版不含相關專有元件"
                }
                AppLanguage.EN -> if (feature != null) {
                    "$feature is available only in the Full edition. The FOSS build omits proprietary dependencies."
                } else {
                    "This feature is available only in the Full edition. The FOSS build omits proprietary dependencies."
                }
                AppLanguage.KO -> if (feature != null) {
                    "$feature 기능은 전체판에서만 제공됩니다. FOSS 버전에는 독점 구성 요소가 포함되지 않습니다."
                } else {
                    "이 기능은 전체판에서만 제공됩니다. FOSS 버전에는 독점 구성 요소가 포함되지 않습니다."
                }
                AppLanguage.JA -> if (feature != null) {
                    "$feature はフル版限定の機能です。FOSS 版にはプロプライエタリ依存が含まれていません。"
                } else {
                    "この機能はフル版限定です。FOSS 版にはプロプライエタリ依存が含まれていません。"
                }
            }
        }

        is ConversionError.Unknown -> {
            val detail = sanitizeDetail(error.detail, language)
            when (language) {
                AppLanguage.ZH_CN -> if (detail != null) "转换失败：$detail" else "转换失败，请检查文件后重试"
                AppLanguage.ZH_TW -> if (detail != null) "轉換失敗：$detail" else "轉換失敗，請檢查檔案後重試"
                AppLanguage.EN -> if (detail != null) "Conversion failed: $detail" else "Conversion failed. Please check the file and try again."
                AppLanguage.KO -> if (detail != null) "변환에 실패했습니다: $detail" else "변환에 실패했습니다. 파일을 확인한 후 다시 시도해 주세요."
                AppLanguage.JA -> if (detail != null) "変換に失敗しました: $detail" else "変換に失敗しました。ファイルを確認して再試行してください。"
            }
        }
    }

    fun localizeException(throwable: Throwable, language: AppLanguage): String {
        val chain = collectCauseChain(throwable)

        for (t in chain) {
            if (t is ConversionException) {
                return format(t.error, language)
            }
        }

        for (t in chain) {
            if (t is CancellationException) {
                return format(ConversionError.Cancelled, language)
            }
        }

        val mappedFromMessage = chain
            .asSequence()
            .mapNotNull { it.message?.takeIf { msg -> msg.isNotBlank() } }
            .firstNotNullOfOrNull { msg -> mapMessageToError(msg, language) }
        if (mappedFromMessage != null) {
            return format(mappedFromMessage, language)
        }

        for (t in chain) {
            when (t) {
                is FileNotFoundException, is NoSuchFileException ->
                    return format(ConversionError.SourceMissing, language)
                is OutOfMemoryError ->
                    return format(ConversionError.FileSizeLimitExceeded(), language)
                is UnsupportedOperationException ->
                    return format(ConversionError.UnsupportedConversion(), language)
            }
        }

        val firstNonBlank = chain
            .firstNotNullOfOrNull { it.message?.takeIf { msg -> msg.isNotBlank() } }
        return format(ConversionError.Unknown(firstNonBlank), language)
    }

    private fun collectCauseChain(root: Throwable): List<Throwable> {
        val result = ArrayList<Throwable>(4)
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var current: Throwable? = root
        while (current != null && result.size < MAX_CAUSE_DEPTH && visited.add(current)) {
            result.add(current)
            current = current.cause
        }
        return result
    }

    private fun mapMessageToError(
        rawMessage: String,
        language: AppLanguage,
        allowPipelineWrap: Boolean = true
    ): ConversionError? {
        val msg = rawMessage.trim()
        if (msg.isEmpty()) return null
        // Preserve step number for wrapped pipeline errors like "第 2 步执行失败：<inner>".
        if (allowPipelineWrap) {
            PIPELINE_STEP_REGEX.matchEntire(msg)?.let { match ->
                val stepNum = match.groupValues[1].toIntOrNull()
                val inner = match.groupValues[2].trim()
                if (stepNum != null && inner.isNotEmpty()) {
                    val innerError = mapMessageToError(inner, language, allowPipelineWrap = false)
                        ?: ConversionError.Unknown(inner)
                    return ConversionError.PipelineStepFailed(stepNum, innerError)
                }
            }
        }
        val effectiveMsg = msg
        val lower = effectiveMsg.lowercase(Locale.ROOT)

        // 1. Unsupported encrypted operations (e.g. "7Z 暂不支持加密打包", "暂不支持加密 RAR 解压").
        if (lower.contains("暂不支持加密") || lower.contains("不支持加密")) {
            val (src, tgt) = extractUnsupportedFormats(effectiveMsg)
            return ConversionError.UnsupportedConversion(src, tgt)
        }

        // 2. Operations blocked specifically because input is encrypted (user must unlock first).
        if (lower.contains("暂不支持对已加密")) {
            return ConversionError.PasswordRequired
        }

        // 3. Incorrect password (must precede generic "password" / "encrypted" checks).
        if (containsAny(lower, "密码不正确", "密码错误", "wrong password", "incorrect password", "bad password")) {
            return ConversionError.WrongPassword
        }

        // 4. Password required / encrypted container.
        if (containsAny(
                lower,
                "已加密", "已有密码保护", "需要密码", "请输入解压密码", "请输入备份密码",
                "请先输入解压密码", "受密码保护", "encrypted", "password required", "password-protected"
            )
        ) {
            return ConversionError.PasswordRequired
        }

        // 5. Archive path traversal (Zip-Slip).
        if (containsAny(
                lower,
                "路径穿越", "zip-slip", "zipslip", "非法备份路径", "非法路径", "回滚路径非法", "path traversal"
            )
        ) {
            return ConversionError.ArchivePathTraversal
        }

        // 6. Unsafe XML entity / DTD expansion blocked.
        if (containsAny(lower, "<!entity", "xml 实体", "不安全的 xml")) {
            return ConversionError.UnsafeContentBlocked
        }

        // 7. Storage space exhausted.
        if (containsAny(
                lower,
                "存储空间不足", "磁盘空间不足", "可用空间不足", "空间不足",
                "no space left", "enospc", "not enough space", "insufficient storage", "disk full"
            )
        ) {
            return ConversionError.InsufficientStorage
        }

        // 8. Cancellation message.
        if (containsAny(lower, "已取消", "cancelled", "canceled")) {
            return ConversionError.Cancelled
        }

        // 9. Missing text subtitle track (including bitmap-only subtitles).
        if (containsAny(
                lower,
                "不含文本字幕", "未包含内嵌字幕", "图片字幕", "没有内嵌字幕", "不含字幕轨",
                "no text subtitle", "no subtitle track", "bitmap subtitle"
            )
        ) {
            return ConversionError.NoTextSubtitleTrack
        }

        // 10. Missing audio track.
        if (containsAny(
                lower,
                "不包含音轨", "不含音轨", "不含音频轨", "无音轨", "没有音轨", "没有音频",
                "no audio track", "no audio stream"
            )
        ) {
            return ConversionError.NoAudioTrack
        }

        // 11. Invalid PDF page range.
        if (containsAny(lower, "页码范围", "未匹配到任何有效页面", "invalid page range", "page range")) {
            return ConversionError.InvalidPageRange
        }

        // 12. Empty OCR result.
        if (containsAny(lower, "未在图片或文档中识别到可读文字", "no readable text")) {
            return ConversionError.EmptyOcrResult
        }

        // 13. Specialized coordinator prerequisites.
        if (containsAny(lower, "自动化流水线配置无效", "pipeline configuration")) {
            return ConversionError.InvalidPipelineConfig
        }
        if (lower.contains("视频文件和一个字幕文件")) {
            return ConversionError.MissingSubtitleFile
        }

        // 14. Size / count / zip-bomb safety limits.
        if (containsAny(
                lower,
                "超过安全上限", "超出安全上限", "超出单数组安全范围", "超过单次", "防炸弹",
                "体积超限", "体积过大", "文件过大", "数量超出安全", "安全限制",
                "嵌套层数超过", "超过 5 字节", "最多支持",
                "file too large", "exceeds limit", "zip bomb", "too many entries"
            )
        ) {
            val limit = SIZE_LIMIT_REGEX.find(effectiveMsg)?.let { match ->
                "${match.groupValues[1]} ${match.groupValues[2].uppercase(Locale.ROOT)}"
            }
            return ConversionError.FileSizeLimitExceeded(limit)
        }

        // 15. Empty document or missing usable pages/items.
        if (containsAny(
                lower,
                "不包含有效页面", "不含任何页面", "不包含任何页面", "不含有效页面",
                "没有可渲染页面", "未找到有效页面", "未检测到可排版的有效页面",
                "未找到任何图片页面", "未解析到可读章节", "不包含任何工作表", "不包含有效工作表",
                "不包含任何幻灯片", "未检测到可提取的正文内容", "未检测到可读",
                "未解析到有效时间轴", "未找到有效的实况视频", "未检测到 android 动态照片",
                "不含可提取的文件条目", "容器为空", "文件为空", "内容为空",
                "未包含视频轨", "未包含封面图片", "不含任何有效数据表",
                "empty file", "no valid pages", "contains no pages", "empty document"
            )
        ) {
            return ConversionError.EmptyDocument
        }

        // 16. Missing or unreadable source file.
        if (containsAny(
                lower,
                "缓存源文件已失效", "源文件已失效", "文件不存在", "原输出文件已不存在",
                "不存在或已损坏", "不存在或内容为空", "不存在或为空", "未找到",
                "file not found", "no such file", "does not exist", "permission denied"
            )
        ) {
            return ConversionError.SourceMissing
        }

        // 17. Unsupported conversion or format.
        if (containsAny(lower, "暂不支持", "不支持", "仅支持", "unsupported", "not supported")) {
            val (src, tgt) = extractUnsupportedFormats(effectiveMsg)
            return ConversionError.UnsupportedConversion(src, tgt)
        }

        // 18. FFmpeg / codec / rendering failure.
        if (containsAny(
                lower,
                "ffmpeg", "转码失败", "编码失败", "编码输出失败", "解码失败", "无法解码",
                "解码动画帧", "提取动画帧", "提取到有效关键帧", "无法渲染",
                "未能解码", "未能从该视频提取", "导出脱敏", "图像编码", "动画帧", "硬件/系统编码",
                "mediacodec", "codec", "hevc", "avc", "libx264"
            )
        ) {
            return ConversionError.CodecFailure(sanitizeDetail(effectiveMsg, language))
        }

        // 19. Corrupted / malformed container or stream.
        if (containsAny(
                lower,
                "损坏", "不完整", "无效的", "非法", "不是标准 zip", "不是有效的",
                "非合法", "溢出", "越界", "截断", "格式无效", "无法读取", "无法识别",
                "非由 omniformat 生成", "备份缺少",
                "未闭合", "意外结束", "多余字符", "缺少", "未结束", "长度异常", "数量异常",
                "轮廓数异常", "面数异常", "尺寸无效", "被截断", "不匹配", "数据表", "不可为负数",
                "corrupt", "truncated", "malformed",
                "invalid header", "unexpected eof"
            )
        ) {
            return ConversionError.CorruptedFile
        }

        // 20. Invalid user parameters / missing required inputs.
        if (containsAny(
                lower,
                "请先", "请输入", "请至少", "请同时选择", "至少需要",
                "必须大于", "不能小于", "配置无效", "不能为空"
            )
        ) {
            return ConversionError.InvalidParameters()
        }

        return null
    }

    private fun extractUnsupportedFormats(message: String): Pair<String?, String?> {
        ARROW_PAIR_REGEX.find(message)?.let { match ->
            return match.groupValues[1] to match.groupValues[2]
        }
        val formatMatch = UNSUPPORTED_FORMAT_REGEX.find(message)
        val formatIsInput = formatMatch?.value?.contains("输入") == true
        val formatToken = formatMatch?.groupValues?.getOrNull(1)

        val target = EXPORT_TARGET_REGEX.find(message)?.groupValues?.getOrNull(1)
            ?: formatToken?.takeUnless { formatIsInput }
        val source = UNSUPPORTED_LEADING_SOURCE_REGEX.find(message)?.groupValues?.getOrNull(1)
            ?: formatToken?.takeIf { formatIsInput }
            ?: UNSUPPORTED_CLEAR_REGEX.find(message)?.groupValues?.getOrNull(1)?.takeIf { it != target }
            ?: UNSUPPORTED_ENCRYPT_REGEX.find(message)?.groupValues?.getOrNull(1)?.takeIf { it != target }
            ?: UNSUPPORTED_AFTER_KEYWORD_REGEX.find(message)?.groupValues?.getOrNull(1)
                ?.takeIf { it != target }
        return source to target
    }

    private fun sanitizeFormatToken(token: String?, language: AppLanguage): String? {
        val cleaned = token?.trim()?.replace(WHITESPACE_REGEX, " ")?.takeIf { it.isNotEmpty() } ?: return null
        if (language != AppLanguage.ZH_CN && HAN_REGEX.containsMatchIn(cleaned)) {
            return null
        }
        return cleaned.take(24)
    }

    private fun sanitizeDetail(raw: String?, language: AppLanguage): String? {
        val cleaned = raw?.trim()?.replace(WHITESPACE_REGEX, " ")?.takeIf { it.isNotEmpty() } ?: return null
        if (language != AppLanguage.ZH_CN && HAN_REGEX.containsMatchIn(cleaned)) {
            return null
        }
        return if (cleaned.length <= MAX_DETAIL_LENGTH) {
            cleaned
        } else {
            cleaned.take(MAX_DETAIL_LENGTH).trimEnd() + "..."
        }
    }

    private fun containsAny(haystack: String, vararg needles: String): Boolean {
        for (needle in needles) {
            if (haystack.contains(needle)) return true
        }
        return false
    }
}
