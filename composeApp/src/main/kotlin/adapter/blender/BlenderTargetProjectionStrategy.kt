package adapter.blender

import adapter.BlenderApplicationAdapter
import adapter.ProjectedObjectResult
import context.TargetLocalizationSource
import context.TargetPositionResult
import context.TargetProjectionStrategy
import models.TutorStep

/** Blender scene-object selection, projection outcomes, and +Z movement guidance. */
class BlenderTargetProjectionStrategy(
    private val blenderAdapter: BlenderApplicationAdapter
) : TargetProjectionStrategy {
    /**
     * Identifies whether the active step targets an actual 3D scene object (e.g. Cube, Sphere).
     */
    override fun identifyTargetObject(step: TutorStep): String? {
        val expTarget = step.expectedState?.targetName?.trim().orEmpty()
        if (expTarget.isNotEmpty() && !isUiControlName(expTarget)) {
            return expTarget
        }
        val reqObj = step.expectedState?.requiredConditions
            ?.mapNotNull { it.objectName?.trim() }
            ?.firstOrNull { it.isNotBlank() && !isUiControlName(it) }
        if (reqObj != null) {
            return reqObj
        }
        val ctrlName = step.targetControlName?.trim().orEmpty()
        if (ctrlName.isNotEmpty() && isLikelySceneObjectName(ctrlName)) {
            return ctrlName
        }
        val normTitle = step.title.lowercase()
        return when {
            normTitle.contains("cube") -> "Cube"
            normTitle.contains("sphere") -> "Sphere"
            normTitle.contains("camera") -> "Camera"
            normTitle.contains("light") -> "Light"
            else -> null
        }
    }

    private fun isUiControlName(name: String): Boolean {
        val n = name.lowercase().trim()
        return n in setOf(
            "mode", "object mode", "edit mode", "render", "render image",
            "material properties", "material", "transform", "location",
            "item", "add", "delete", "3d viewport", "outliner", "view"
        )
    }

    private fun isLikelySceneObjectName(name: String): Boolean {
        val n = name.lowercase().trim()
        if (isUiControlName(name)) return false
        val scenePrimitives = setOf(
            "cube", "sphere", "uv sphere", "ico sphere", "cylinder", "cone",
            "plane", "torus", "grid", "monkey", "suzanne", "camera", "light",
            "selected", "active", "active_object"
        )
        return n in scenePrimitives || n.contains(".") || Character.isUpperCase(name.firstOrNull() ?: 'a')
    }

    fun isUpwardMovementStep(step: TutorStep): Boolean {
        val titleNorm = step.title.lowercase()
        val instrNorm = step.instruction.lowercase()
        val prop = step.expectedState?.targetProperty?.lowercase()
        val propVal = step.expectedState?.expectedPropertyValue
        val hasZUpCond = step.expectedState?.requiredConditions?.any {
            it.propertyName?.equals("location.z", ignoreCase = true) == true &&
                it.expectedValue?.contains(">") == true
        } == true

        return (titleNorm.contains("move") && titleNorm.contains("up")) ||
            (prop == "location.z" && propVal?.contains(">") == true) ||
            hasZUpCond ||
            (instrNorm.contains("z-axis") && instrNorm.contains("up"))
    }

    override suspend fun project(step: TutorStep): TargetPositionResult? {
        val objectTarget = identifyTargetObject(step)
        if (objectTarget != null) {
            when (val proj = blenderAdapter.projectObject(objectTarget)) {
                is ProjectedObjectResult.Success -> {
                    val isMoveUp = isUpwardMovementStep(step)
                    val region = if (isMoveUp) {
                        proj.bounds.copy(
                            directionalIndicator = models.DirectionalIndicator(
                                axis = models.DirectionalAxis.UP_POSITIVE_Z,
                                label = "+Z Up",
                                hint = "Press G, then Z to constrain to the vertical Z-axis and move upward"
                            )
                        )
                    } else {
                        proj.bounds
                    }
                    val confidence = when (proj.visibility) {
                        "VISIBLE" -> 0.99
                        "PARTIALLY_CLIPPED" -> 0.85
                        "POTENTIALLY_OCCLUDED" -> 0.50
                        else -> 0.90
                    }
                    val occlusionNote = if (proj.occludedBy != null) " (occluded by ${proj.occludedBy})" else ""
                    return TargetPositionResult(
                        region = region,
                        source = TargetLocalizationSource.TARGET_PROJECTION,
                        confidence = confidence,
                        isSemanticallyVerified = true,
                        candidateName = proj.targetName,
                        diagnostic = "Projected 3D object '${proj.targetName}' (${proj.identity}) [${proj.visibility}$occlusionNote] from active 3D viewport."
                    )
                }
                is ProjectedObjectResult.AmbiguousViewport -> {
                    return TargetPositionResult(
                        region = null,
                        source = TargetLocalizationSource.TARGET_PROJECTION,
                        confidence = 0.0,
                        isSemanticallyVerified = false,
                        candidateName = objectTarget,
                        diagnostic = "Multiple 3D viewports detected (${proj.viewportCount}); viewport is ambiguous."
                    )
                }
                is ProjectedObjectResult.NotProjected -> {
                    return TargetPositionResult(
                        region = null,
                        source = TargetLocalizationSource.TARGET_PROJECTION,
                        confidence = 0.0,
                        isSemanticallyVerified = false,
                        candidateName = objectTarget,
                        diagnostic = "Object '$objectTarget' exists in Blender but is ${proj.reason}: ${proj.diagnostic}"
                    )
                }
                is ProjectedObjectResult.NotFound -> {
                    if (step.expectedState?.targetName != null && step.expectedState.targetName.equals(objectTarget, ignoreCase = true)) {
                        return TargetPositionResult(
                            region = null,
                            source = TargetLocalizationSource.TARGET_PROJECTION,
                            confidence = 0.0,
                            isSemanticallyVerified = false,
                            candidateName = objectTarget,
                            diagnostic = "Target object '$objectTarget' not found in active Blender scene."
                        )
                    }
                }
                is ProjectedObjectResult.Error -> {
                    // Blender adapter error or disconnected; fall through
                }
            }
        }

        return null
    }
}
