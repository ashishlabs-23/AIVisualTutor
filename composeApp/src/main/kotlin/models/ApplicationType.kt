package models

/**
 * The set of applications the AI Visual Tutor knows how to tutor.
 * GENERIC is visual-only; unknown processes never inherit Blender tutorials.
 */
enum class ApplicationType(val displayName: String) {
    BLENDER("Blender"),
    PDF("PDF"),
    EXCEL("Excel"),
    GENERIC("Desktop")
}
