package ai.safepath.app.ui.theme

import androidx.compose.ui.graphics.Color

// --- Base palette -----------------------------------------------------------
val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650A4)
val PurpleGrey40 = Color(0xFF625B71)
val Pink40 = Color(0xFF7D5260)

// --- Risk color tokens (maps to the shared riskLevel enum: low | medium | high) ---
// High-contrast, colorblind-aware picks; ALWAYS pair with a shape/label in the UI —
// never rely on color alone (accessibility + driver-safety rule).
val RiskGreen = Color(0xFF2E7D32) // low
val RiskAmber = Color(0xFFF9A825) // medium
val RiskRed = Color(0xFFC62828)   // high
