package ai.opencode.core.ui

import ai.opencode.core.R
import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * Inter (variable) for UI text and OpenMono for code, as the desktop. Both OFL-1.1; the APK
 * carries the licence texts (`assets/licenses/`).
 */
object OpenCodeFonts {
    /**
     * Inter with Antigravity's light weight ladder (reference `compiled_tailwind.css`:
     * light 250, normal 350, medium 450, semibold 550, bold 650). Inter's optical weight runs
     * slightly heavier, so the same axis ladder keeps large copy airy and body prose calm.
     */
    @OptIn(ExperimentalTextApi::class)
    val system: FontFamily = FontFamily(
        listOf(
            FontWeight.Light to 280,
            FontWeight.Normal to 350,
            FontWeight.Medium to 450,
            FontWeight.SemiBold to 550,
            FontWeight.Bold to 650,
            FontWeight.ExtraBold to 780,
        ).map { (weight, axis) ->
            Font(
                R.font.inter,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(axis)),
            )
        },
    )

    /**
     * Outfit (variable, OFL) for display titles and onboarding headings: a geometric, rounder
     * counterpart to Google Sans Display used by Antigravity, with Inter carrying UI/body text.
     */
    @OptIn(ExperimentalTextApi::class)
    val display: FontFamily = FontFamily(
        listOf(
            FontWeight.Light to 280,
            FontWeight.Normal to 350,
            FontWeight.Medium to 450,
            FontWeight.SemiBold to 550,
            FontWeight.Bold to 650,
            FontWeight.ExtraBold to 780,
        ).map { (weight, axis) ->
            Font(
                R.font.outfit,
                weight = weight,
                variationSettings = FontVariation.Settings(FontVariation.weight(axis)),
            )
        },
    )

    /**
     * OpenMono for code, tool output and paths (desktop `--font-family-mono`). It has two weights:
     * Regular also serves Medium and Bold also serves SemiBold, so no weight is synthesized.
     * Italic is the system's slant of these upright faces.
     */
    val monospace: FontFamily = FontFamily(
        Font(R.font.openmono_regular, FontWeight.Normal),
        Font(R.font.openmono_regular, FontWeight.Medium),
        Font(R.font.openmono_bold, FontWeight.SemiBold),
        Font(R.font.openmono_bold, FontWeight.Bold),
    )
}

/** The text styles under Dynamic Type names, sized to the desktop scale. */
object OpenCodeTextStyles {
    private fun style(
        size: Int,
        lineHeight: Int,
        weight: FontWeight = FontWeight.Normal,
        tracking: Double = 0.0,
        font: FontFamily = OpenCodeFonts.system,
    ) = TextStyle(
        fontFamily = font,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = if (tracking == 0.0) TextUnit.Unspecified else tracking.sp,
        textDirection = TextDirection.Content,
    )

    // The desktop scale (13/14/16/20 px at weights 440/530/670) stretched for a phone held
    // closer than a monitor: body text one step up (15 sp), titles medium-weight and tightly
    // tracked like the desktop's `text-16/20-medium`. Everything stays in sp, so font scaling works.

    /** Large welcome and page titles: Outfit display, airy and lightly weighted like Antigravity. */
    val largeTitle = style(30, 38, FontWeight.Normal, -0.3, OpenCodeFonts.display)
    /** Section titles: Outfit 26/32. */
    val title1 = style(26, 32, FontWeight.Normal, -0.25, OpenCodeFonts.display)
    /** Card and page titles: Outfit 22/28. */
    val title2 = style(22, 28, FontWeight.Medium, -0.15, OpenCodeFonts.display)
    /** Prominent row titles: Outfit 19/26. */
    val title3 = style(19, 26, FontWeight.Medium, -0.05, OpenCodeFonts.display)
    /** Compact headings and top bars: 17/24. */
    val headline = style(17, 24, FontWeight.Medium, -0.1)
    /** Readable conversation prose: generous line height. */
    val body = style(16, 25)
    /** Controls and list copy. */
    val callout = style(16, 23)
    /** Secondary rows and chips: 15/22. */
    val subheadline = style(15, 22)
    /** Captions and metadata: 13/18, shared with the code block's baseline line height. */
    val footnote = style(13, 18)
    val caption1 = style(12, 17)
    val caption2 = style(11, 15)
}

/** Material 3 type roles mapped onto the text styles. */
val OpenCodeTypography: Typography = with(OpenCodeTextStyles) {
    Typography(
        displayLarge = largeTitle,
        displayMedium = largeTitle,
        displaySmall = title1,
        headlineLarge = title1,
        headlineMedium = title2,
        headlineSmall = title3,
        titleLarge = title3,
        titleMedium = headline,
        titleSmall = subheadline.copy(fontWeight = FontWeight.Medium),
        bodyLarge = body,
        bodyMedium = subheadline,
        bodySmall = footnote,
        labelLarge = subheadline.copy(fontWeight = FontWeight.Medium),
        labelMedium = caption1.copy(fontWeight = FontWeight.Medium),
        labelSmall = caption2.copy(fontWeight = FontWeight.Medium),
    )
}
