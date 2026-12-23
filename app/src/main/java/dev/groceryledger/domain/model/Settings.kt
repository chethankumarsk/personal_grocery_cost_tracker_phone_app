package dev.groceryledger.domain.model

import java.time.DayOfWeek

enum class WeekStart(val dayOfWeek: DayOfWeek) {
    MONDAY(DayOfWeek.MONDAY),
    SUNDAY(DayOfWeek.SUNDAY),
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK,
}

enum class GeminiScanModel(val modelId: String, val displayName: String) {
    HELIUM("gemini-helium", "Gemini Helium"),
    FLASH_LITE("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite"),
    ;

    companion object {
        fun fromId(id: String?): GeminiScanModel {
            val trimmed = id?.trim()
            return entries.firstOrNull { it.modelId.equals(trimmed, ignoreCase = true) } ?: HELIUM
        }
    }
}

data class AppSettings(
    val weekStart: WeekStart = WeekStart.MONDAY,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val monthlyBudgetPaise: Long? = null,
    val scanModel: GeminiScanModel = GeminiScanModel.HELIUM,
)
