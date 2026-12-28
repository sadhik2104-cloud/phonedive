package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DiagramSpecTest {
    @Test
    fun parsesSupportedObjectsAndSceneText() {
        val spec = DiagramSpecParser.parse(
            """{"title":"Gearbox concept","caption":"Exploded view","objects":[
                {"type":"box","x":0,"y":0,"z":0,"w":2,"h":1,"d":1,"label":"Housing","color":"#8B5CF6"},
                {"type":"cylinder","x":0,"y":1,"z":0,"w":1,"h":2,"d":1,"label":"Shaft","color":"#06B6D4"},
                {"type":"sphere","x":1,"y":0,"z":0,"w":0.5,"h":0.5,"d":0.5}
            ]}"""
        )
        assertNotNull(spec)
        assertEquals("Gearbox concept", spec!!.title)
        assertEquals("Exploded view", spec.caption)
        assertEquals(3, spec.objects.size)
        assertEquals("cylinder", spec.objects[1].type)
    }

    @Test
    fun clampsUnsafeDimensionsAndRejectsUnknownShapes() {
        val spec = DiagramSpecParser.parse(
            """{"title":"bounded","objects":[
                {"type":"box","x":99,"y":-99,"z":0,"w":99,"h":0,"d":2,"color":"red"},
                {"type":"script","label":"ignore"}
            ]}"""
        )
        assertNotNull(spec)
        val box = spec!!.objects.single()
        assertEquals(4f, box.x)
        assertEquals(-4f, box.y)
        assertEquals(4f, box.width)
        assertEquals(0.2f, box.height)
        assertEquals("#8B5CF6", box.color)
    }

    @Test
    fun rejectsMissingOrEmptySceneObjects() {
        assertNull(DiagramSpecParser.parse("{}"))
        assertNull(DiagramSpecParser.parse("""{"objects":[]}"""))
        assertNull(DiagramSpecParser.parse("not json"))
    }
}
