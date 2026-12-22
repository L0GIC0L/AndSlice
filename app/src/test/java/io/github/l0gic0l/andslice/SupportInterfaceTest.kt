package io.github.l0gic0l.andslice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportInterfaceTest {
    @Test
    fun overridesForASolubleStyleInterface() {
        val o = SupportInterface.overrides(slot = 2, layers = 3)
        assertEquals("2", o["support_material_interface_extruder"])
        assertEquals("3", o["support_material_interface_layers"])
        // No gap above the interface, solid interface layers, support layers in step for the prime tower.
        assertEquals("0", o["support_material_contact_distance"])
        assertEquals("0", o["support_material_interface_spacing"])
        assertEquals("1", o["support_material_synchronize_layers"])
        assertEquals(SupportInterface.KEYS.toSet(), o.keys)
    }

    @Test
    fun slotOfTheTopLayers() {
        assertEquals(0, SupportInterface.slot(null))
        assertEquals(0, SupportInterface.slot("0"))
        assertEquals(3, SupportInterface.slot("3"))
    }

    @Test
    fun sameMaterialBonds() {
        val types = listOf("PLA", "PETG", "PLA", "PLA")
        // PETG under a PLA model peels off; PLA under PLA welds.
        assertFalse(SupportInterface.bonds(types, slot = 2, modelSlots = setOf(1)))
        assertTrue(SupportInterface.bonds(types, slot = 3, modelSlots = setOf(1)))
        // The model's own slot is the same filament.
        assertTrue(SupportInterface.bonds(types, slot = 1, modelSlots = setOf(1)))
        // PLA under a PETG model works too.
        assertFalse(SupportInterface.bonds(types, slot = 1, modelSlots = setOf(2)))
    }

    @Test
    fun suggestsAnotherMaterial() {
        assertEquals(2, SupportInterface.suggestedSlot(listOf("PLA", "PETG", "PLA", "PLA"), setOf(1)))
        assertEquals(1, SupportInterface.suggestedSlot(listOf("PLA", "PETG", "PLA", "PLA"), setOf(2)))
        // Only PLA loaded: a slot the model does not use, still with the bonding warning.
        assertEquals(2, SupportInterface.suggestedSlot(listOf("PLA", "PLA", "PLA", "PLA"), setOf(1)))
    }
}
