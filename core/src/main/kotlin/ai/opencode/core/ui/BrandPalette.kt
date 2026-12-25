package ai.opencode.core.ui

/**
 * The Antigravity-inspired default palette: near-black canvas, soft graphite cards, bright white
 * type and blue selection/links. Light mode mirrors the same calm, airy hierarchy on off-white.
 */
internal object BrandPalette {
    private fun hex(value: String, alpha: Double = 1.0): ThemeRGBA {
        val v = value.removePrefix("#").toLong(16)
        return ThemeRGBA(((v shr 16) and 0xFF) / 255.0, ((v shr 8) and 0xFF) / 255.0, (v and 0xFF) / 255.0, alpha)
    }

    val opencode = ThemeDefinition(
        id = AppTheme.OpenCode,
        title = "OpenCode",
        light = ThemeVariant(
            canvas = hex("#F7F8FA"),
            canvasWeak = hex("#F0F2F5"),
            codeBand = hex("#EDF0F4"),
            userBubble = hex("#E9ECF1"),
            surfaceStrong = hex("#DCE1E8"),
            text = hex("#111418"),
            bodyText = hex("#20252D"),
            textStrong = hex("#080A0C"),
            textWeak = hex("#5B6472"),
            textTertiary = hex("#7C8695"),
            border = hex("#DDE2E9"),
            borderStrong = hex("#BCC5D0"),
            accent = hex("#171B21"),
            link = hex("#2563EB"),
            syntaxKeyword = hex("#C02E86"),
            syntaxString = hex("#147A45"),
            syntaxNumber = hex("#0B7285"),
            syntaxComment = hex("#667085"),
            syntaxType = hex("#5B3CC4"),
            diffAddedFill = hex("#DDF6E7"),
            diffRemovedFill = hex("#FBE3E5"),
            glassDiffAddedFill = hex("#16854A", 0.13),
            glassDiffRemovedFill = hex("#C02C3D", 0.12),
            diffAddedText = hex("#14733F"),
            diffRemovedText = hex("#B42332"),
            swatchCanvas = hex("#F7F8FA"),
            swatchRing = hex("#B3BDCA"),
            swatchAccent = hex("#171B21"),
        ),
        dark = ThemeVariant(
            // Sampled from the installed Antigravity app: #111115 home/session canvas, #131317
            // grouped cards, #222227 raised controls, zinc secondary type and #2F71E3 action blue.
            canvas = hex("#111115"),
            canvasWeak = hex("#0D0E12"),
            codeBand = hex("#15161B"),
            userBubble = hex("#1D1E24"),
            surfaceStrong = hex("#24252B"),
            text = hex("#F4F4F5"),
            bodyText = hex("#E4E4E7"),
            textStrong = hex("#FFFFFF"),
            textWeak = hex("#A1A1AA"),
            textTertiary = hex("#8A8B93"),
            border = hex("#252529"),
            borderStrong = hex("#34343B"),
            accent = hex("#F4F4F5"),
            link = hex("#7AA9FF"),
            syntaxKeyword = hex("#F28BD1"),
            syntaxString = hex("#7DE2A5"),
            syntaxNumber = hex("#78D7F2"),
            syntaxComment = hex("#8C95A3"),
            syntaxType = hex("#B1A5FF"),
            diffAddedFill = hex("#102A1C"),
            diffRemovedFill = hex("#33161A"),
            glassDiffAddedFill = hex("#59D98A", 0.16),
            glassDiffRemovedFill = hex("#F06A7A", 0.15),
            diffAddedText = hex("#6FE39A"),
            diffRemovedText = hex("#FF8390"),
            swatchCanvas = hex("#111115"),
            swatchRing = hex("#41414A"),
            swatchAccent = hex("#F4F4F5"),
        ),
    )
}
