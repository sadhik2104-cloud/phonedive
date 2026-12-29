package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JarvisBuiltInToolRouterTest {
    @Test fun routesCameraAliasesWithoutCapturingDefaultCameraCommand() {
        assertEquals(JarvisBuiltInTool.CAMERA_VISION, JarvisBuiltInToolRouter.match("open Live Camera"))
        assertEquals(JarvisBuiltInTool.CAMERA_VISION, JarvisBuiltInToolRouter.match("Camera vision"))
        assertEquals(JarvisBuiltInTool.CAMERA_VISION, JarvisBuiltInToolRouter.match("""open "Live Camera""""))
        assertEquals(JarvisBuiltInTool.CAMERA_VISION, JarvisBuiltInToolRouter.match("Start Jarvis Live Camera"))
        assertNull(JarvisBuiltInToolRouter.match("camera"))
        assertNull(JarvisBuiltInToolRouter.match("open camera"))
    }

    @Test fun routesFileHubAliasesWithoutCapturingSystemFilesApp() {
        assertEquals(JarvisBuiltInTool.FILE_HUB, JarvisBuiltInToolRouter.match("File Hub"))
        assertEquals(JarvisBuiltInTool.FILE_HUB, JarvisBuiltInToolRouter.match("Jarvis files"))
        assertNull(JarvisBuiltInToolRouter.match("files"))
        assertNull(JarvisBuiltInToolRouter.match("open files"))
    }
}
