package com.bunker.parser.ui.theme

import androidx.compose.ui.graphics.Color

// Obsidian & Carbon Dark surfaces
val BunkerBg = Color(0xFF090909)
val BunkerSurface = Color(0xFF121212)
val BunkerSurfaceVariant = Color(0xFF1A1A1A)
val BunkerSurfaceElevated = Color(0xFF171717)
val BunkerCardBorder = Color(0xFF282828)
val BunkerCardBorderSoft = Color(0xFF202020)

// Crimson & Blood Red Tactical Palette
val RedPrimary = Color(0xFFE50914)
val RedDark = Color(0xFF991B1B)
val RedDeep = Color(0xFF5F0F12)
val RedAccent = Color(0xFFFF2A3A)

// Semantic status colors
val BunkerSuccess = Color(0xFF22C55E)
val BunkerWarning = Color(0xFFF59E0B)
val BunkerInfo = Color(0xFF60A5FA)
val BunkerDanger = Color(0xFFEF4444)

// Crisp White & Monochrome Spectrum
val TextPrimary = Color(0xFFFFFFFF)
val TextSecondary = Color(0xFFD4D4D4)
val TextMuted = Color(0xFF8B8B94) // >=4.5:1 on bg and surface (WCAG AA)

// Remapped aliases to maintain Black - White - Red aesthetic:
val NeonPurple = RedPrimary
val NeonPurpleDark = RedDark
val NeonCyan = Color(0xFFFFFFFF)
val NeonGreen = BunkerSuccess
val NeonAmber = BunkerWarning
val NeonRed = RedPrimary
