package com.geka.scgkeg

import android.graphics.Color

enum class UiIdentity(val key: String, val label: String) {
    LEGACY("legacy", "Legacy"),
    SIGNAL("signal", "Signal"),
    PRISM("prism", "Prism"),
    FIELD("field", "Field"),
    TERMINAL("terminal", "Terminal");

    companion object {
        fun from(key: String?): UiIdentity = entries.firstOrNull { it.key == key } ?: LEGACY
    }
}

enum class UiNavigation(val key: String, val label: String) {
    TABS("tabs", "Tabs"),
    RAIL("rail", "Rail"),
    LANES("lanes", "Lanes"),
    DOCK("dock", "Dock"),
    SELECTOR("selector", "Selector");

    companion object {
        fun from(key: String?): UiNavigation = entries.firstOrNull { it.key == key } ?: TABS
    }
}

/**
 * Host-side presentation choices only. These never touch engine settings,
 * module files, device state, or portal behavior.
 */
object UiCustomization {
    private data class Palette(val values: Map<String, String>)

    private fun colors(vararg values: Pair<String, String>) =
        Palette(values.toMap())

    private val palettes = mapOf(
        UiIdentity.SIGNAL to Pair(
            colors(
                "bg" to "#F0F4EB", "surface" to "#FFFFFF", "surface_variant" to "#E4EBDD",
                "on_surface" to "#263120", "on_surface_muted" to "#5B6755",
                "primary" to "#5B781B", "on_primary" to "#FFFFFF",
                "primary_container" to "#E3EFC4", "on_primary_container" to "#314310",
                "accent" to "#426E5E", "outline" to "#CAD5C0",
                "code_bg" to "#102018", "code_text" to "#D4F3DF", "brand_green" to "#4E8D34"),
            colors(
                "bg" to "#0A1110", "surface" to "#131E1B", "surface_variant" to "#1C2A26",
                "on_surface" to "#E6F0E8", "on_surface_muted" to "#A5B8AA",
                "primary" to "#B6E146", "on_primary" to "#243000",
                "primary_container" to "#273619", "on_primary_container" to "#DBF29A",
                "accent" to "#79D8B3", "outline" to "#30423B",
                "code_bg" to "#07110E", "code_text" to "#D4F3DF", "brand_green" to "#B6E146")
        ),
        UiIdentity.PRISM to Pair(
            colors(
                "bg" to "#D9EDF4", "surface" to "#F8FCFF", "surface_variant" to "#E5F3FA",
                "on_surface" to "#162A40", "on_surface_muted" to "#536C83",
                "primary" to "#2366A8", "on_primary" to "#FFFFFF",
                "primary_container" to "#C9E3FF", "on_primary_container" to "#12365B",
                "accent" to "#6F57B7", "outline" to "#B9CBDD",
                "code_bg" to "#10213A", "code_text" to "#D8ECFF", "brand_green" to "#397F8E"),
            colors(
                "bg" to "#13233D", "surface" to "#1B2E4D", "surface_variant" to "#23395B",
                "on_surface" to "#E7F0FF", "on_surface_muted" to "#B0C1D9",
                "primary" to "#9BCCFF", "on_primary" to "#061A32",
                "primary_container" to "#23436B", "on_primary_container" to "#DFEEFF",
                "accent" to "#C9B5FF", "outline" to "#405A7A",
                "code_bg" to "#0C1A31", "code_text" to "#D8ECFF", "brand_green" to "#9BCCFF")
        ),
        UiIdentity.FIELD to Pair(
            colors(
                "bg" to "#F4EFE4", "surface" to "#FFFCF5", "surface_variant" to "#ECE4D3",
                "on_surface" to "#332B20", "on_surface_muted" to "#6A6255",
                "primary" to "#8F5B25", "on_primary" to "#FFFFFF",
                "primary_container" to "#F0DFC3", "on_primary_container" to "#503416",
                "accent" to "#6E7254", "outline" to "#D5C6AB",
                "code_bg" to "#29271F", "code_text" to "#F5E8C9", "brand_green" to "#68784C"),
            colors(
                "bg" to "#211C16", "surface" to "#2D261E", "surface_variant" to "#3A3125",
                "on_surface" to "#F1E8D8", "on_surface_muted" to "#C0B39F",
                "primary" to "#D5A86D", "on_primary" to "#30200F",
                "primary_container" to "#4A3925", "on_primary_container" to "#F5D6A6",
                "accent" to "#C6B08A", "outline" to "#534839",
                "code_bg" to "#1A1813", "code_text" to "#F5E8C9", "brand_green" to "#D5A86D")
        ),
        UiIdentity.TERMINAL to Pair(
            colors(
                "bg" to "#EEF7EF", "surface" to "#FFFFFF", "surface_variant" to "#DCEFE0",
                "on_surface" to "#173020", "on_surface_muted" to "#4F6D59",
                "primary" to "#22693C", "on_primary" to "#FFFFFF",
                "primary_container" to "#D3F0DB", "on_primary_container" to "#124526",
                "accent" to "#255B39", "outline" to "#B9D7C0",
                "code_bg" to "#0D2415", "code_text" to "#C8F5D4", "brand_green" to "#22693C"),
            colors(
                "bg" to "#071D12", "surface" to "#0E281A", "surface_variant" to "#143624",
                "on_surface" to "#DFF5E4", "on_surface_muted" to "#A5C7AE",
                "primary" to "#65E08D", "on_primary" to "#00220F",
                "primary_container" to "#184A2C", "on_primary_container" to "#CAFFD7",
                "accent" to "#8BD6A3", "outline" to "#285B3B",
                "code_bg" to "#04140B", "code_text" to "#C8F5D4", "brand_green" to "#65E08D")
        )
    )

    fun color(identity: UiIdentity, dark: Boolean, resourceName: String): Int? {
        val palette = palettes[identity]?.let { if (dark) it.second else it.first } ?: return null
        return palette.values[resourceName]?.let { Color.parseColor(it) }
    }

    fun cornerRadius(identity: UiIdentity, baseDp: Int): Int = when (identity) {
        UiIdentity.LEGACY -> baseDp
        UiIdentity.SIGNAL -> (baseDp * 0.78f).toInt().coerceAtLeast(4)
        UiIdentity.PRISM -> (baseDp + 6).coerceAtMost(28)
        UiIdentity.FIELD -> (baseDp * 0.72f).toInt().coerceAtLeast(4)
        UiIdentity.TERMINAL -> (baseDp * 0.25f).toInt().coerceAtLeast(3)
    }

    fun cardElevationDp(identity: UiIdentity): Int = when (identity) {
        UiIdentity.PRISM -> 5
        UiIdentity.TERMINAL, UiIdentity.FIELD -> 0
        UiIdentity.LEGACY, UiIdentity.SIGNAL -> 1
    }
}
