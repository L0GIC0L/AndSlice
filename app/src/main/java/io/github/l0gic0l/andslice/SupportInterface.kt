package io.github.l0gic0l.andslice

/**
 * Easy-to-remove supports on a multi-material printer: the top layers of the supports (PrusaSlicer's
 * support interface) in a filament that does not bond to the model's, such as PETG under PLA. As with
 * soluble supports, the model then sits right on them, which leaves a smooth underside, and they still
 * peel off.
 */
object SupportInterface {
    const val EXTRUDER = "support_material_interface_extruder"
    const val LAYERS = "support_material_interface_layers"

    /** Every option [overrides] sets, to drop them all again when it is turned off. */
    val KEYS = listOf(
        EXTRUDER, LAYERS,
        "support_material_contact_distance", "support_material_interface_spacing", "support_material_synchronize_layers",
    )

    val LAYER_CHOICES = listOf(2, 3, 4, 5)
    const val DEFAULT_LAYERS = 3

    /**
     * Options for [layers] top layers in the 1-based [slot]: no gap between them and the model (0 is
     * PrusaSlicer's soluble interface, without bridging flow above it), solid interface layers, and support
     * layers in step with the model's, which PrusaSlicer asks for to print such an interface with a prime
     * tower.
     */
    fun overrides(slot: Int, layers: Int): Map<String, String> = mapOf(
        EXTRUDER to "$slot",
        LAYERS to "$layers",
        "support_material_contact_distance" to "0",
        "support_material_interface_spacing" to "0",
        "support_material_synchronize_layers" to "1",
    )

    /** The 1-based slot printing the top layers, or 0 when they print with the rest of the supports. */
    fun slot(interfaceExtruder: String?): Int = interfaceExtruder?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    /**
     * Whether the top layers in [slot] would bond to the model: the same material type as a slot the model
     * prints with. [types] is the material type of each slot (PrusaSlicer's filament_type), [modelSlots] the
     * 1-based slots of the model.
     */
    fun bonds(types: List<String>, slot: Int, modelSlots: Set<Int>): Boolean {
        if (slot in modelSlots) return true
        val type = types.getOrNull(slot - 1) ?: return false
        return modelSlots.any { types.getOrNull(it - 1).equals(type, ignoreCase = true) }
    }

    /** The slot to offer first: one not used by the model with a material type the model does not print with. */
    fun suggestedSlot(types: List<String>, modelSlots: Set<Int>): Int {
        val slots = 1..types.size
        val modelTypes = modelSlots.mapNotNull { types.getOrNull(it - 1)?.uppercase() }.toSet()
        return slots.firstOrNull { it !in modelSlots && types[it - 1].uppercase() !in modelTypes }
            ?: slots.firstOrNull { it !in modelSlots }
            ?: slots.first()
    }
}
