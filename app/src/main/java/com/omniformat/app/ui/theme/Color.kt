package com.omniformat.app.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.omniformat.app.domain.model.MediaCategory

// Restrained prism_ui 4-level SurfaceLevel hierarchy (page -> card -> block -> inset)
val IosLightBackground = Color(0xFFF2F2F7)
val IosLightCard = Color(0xFFFFFFFF)
val IosLightSecondaryCard = Color(0xFFF2F2F7)
val IosLightInset = Color(0xFFE5E5EA)

val IosDarkBackground = Color(0xFF0F1014)
val IosDarkCard = Color(0xFF1B1C22)
val IosDarkSecondaryCard = Color(0xFF25272F)
val IosDarkInset = Color(0xFF30323C)
val IosDarkSheet = Color(0xFF17181E)
val IosDarkSheetCard = Color(0xFF22242C)
val IosLightSheet = Color(0xFFF8F8FA)
val IosLightSheetCard = Color(0xFFFFFFFF)

val IosBlue = Color(0xFF0066D6)
val IosBlueDark = Color(0xFF339BFF)
val IosIndigo = Color(0xFF5856D6)
val IosIndigoDark = Color(0xFF7E7CF2)
val IosEmerald = Color(0xFF227A5A)
val IosEmeraldDark = Color(0xFF4CD99A)
val IosOrange = Color(0xFF944F00)
val IosOrangeDark = Color(0xFFFFB74D)
val IosRed = Color(0xFFC1272E)
val IosRedDark = Color(0xFFFF6B71)

val TextPrimaryLight = Color(0xFF111216)
val TextSecondaryLight = Color(0xFF565861)
val TextPrimaryDark = Color(0xFFF3F4F8)
val TextSecondaryDark = Color(0xFFAAB0BE)

val HairlineLight = Color(0x1C3C3C43)
val HairlineDark = Color(0x18FFFFFF)
val GlassBorderLight = Color(0xDBFFFFFF)
val GlassBorderDark = Color(0x28FFFFFF)

/**
 * Harmonized low-saturation jewel-tone semantic accent for each media domain.
 * Provides instant scannability while remaining serene in both Light and Dark themes.
 */
@Immutable
data class DomainAccent(
    val container: Color,
    val content: Color,
    val border: Color
)

fun domainAccentFor(category: MediaCategory, isDark: Boolean): DomainAccent = if (isDark) {
    when (category) {
        MediaCategory.AUDIO -> DomainAccent(
            container = Color(0xFF261F42),
            content = Color(0xFFC4B5FD),
            border = Color(0x47A78BFA)
        )
        MediaCategory.VIDEO -> DomainAccent(
            container = Color(0xFF172845),
            content = Color(0xFF93C5FD),
            border = Color(0x4760A5FA)
        )
        MediaCategory.IMAGE -> DomainAccent(
            container = Color(0xFF133027),
            content = Color(0xFF6EE7B7),
            border = Color(0x4734D399)
        )
        MediaCategory.DOCUMENT -> DomainAccent(
            container = Color(0xFF381C24),
            content = Color(0xFFFDA4AF),
            border = Color(0x47FB7185)
        )
        MediaCategory.SUBTITLE -> DomainAccent(
            container = Color(0xFF142E38),
            content = Color(0xFF67E8F9),
            border = Color(0x4722D3EE)
        )
        MediaCategory.DATA -> DomainAccent(
            container = Color(0xFF1E2242),
            content = Color(0xFFA5B4FC),
            border = Color(0x47818CF8)
        )
        MediaCategory.ARCHIVE -> DomainAccent(
            container = Color(0xFF352815),
            content = Color(0xFFFCD34D),
            border = Color(0x47FBBF24)
        )
        MediaCategory.FONT -> DomainAccent(
            container = Color(0xFF2E233A),
            content = Color(0xFFF0ABFC),
            border = Color(0x47E879F9)
        )
    }
} else {
    when (category) {
        MediaCategory.AUDIO -> DomainAccent(
            container = Color(0xFFEEEAFC),
            content = Color(0xFF6550A1),
            border = Color(0x2E7C66C2)
        )
        MediaCategory.VIDEO -> DomainAccent(
            container = Color(0xFFE7F0FD),
            content = Color(0xFF2E5EA8),
            border = Color(0x2E3B72C9)
        )
        MediaCategory.IMAGE -> DomainAccent(
            container = Color(0xFFE3F4EC),
            content = Color(0xFF217A5D),
            border = Color(0x2E2A9673)
        )
        MediaCategory.DOCUMENT -> DomainAccent(
            container = Color(0xFFFBEAEF),
            content = Color(0xFFB34250),
            border = Color(0x2ED15666)
        )
        MediaCategory.SUBTITLE -> DomainAccent(
            container = Color(0xFFE3F3F7),
            content = Color(0xFF147287),
            border = Color(0x2E1A8EA8)
        )
        MediaCategory.DATA -> DomainAccent(
            container = Color(0xFFEAEDFC),
            content = Color(0xFF4750A6),
            border = Color(0x2E5D68C7)
        )
        MediaCategory.ARCHIVE -> DomainAccent(
            container = Color(0xFFFAF0DF),
            content = Color(0xFF8C5300),
            border = Color(0x33C7801E)
        )
        MediaCategory.FONT -> DomainAccent(
            container = Color(0xFFF6EAFA),
            content = Color(0xFF8C359B),
            border = Color(0x2EA645B5)
        )
    }
}
