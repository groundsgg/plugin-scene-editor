package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Point
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.scene.CameraDraft
import gg.grounds.cinematic.scene.CameraNode
import gg.grounds.cinematic.scene.Cue
import gg.grounds.cinematic.scene.Transition
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.mockito.Mockito

class ExternalPreviewTest {
    @Test
    fun freeCameraNeverInstallsShaderPassesEvenWithEffectsSoloed() {
        val player = Mockito.mock(Player::class.java)
        val a = Vec3(0.0, 65.0, 0.0)
        val b = Vec3(4.0, 65.0, 0.0)
        val plan =
            CameraDraft(
                    listOf(
                        CameraNode(Point(a, b), cue = Cue(transition = Transition.FADE_IN)),
                        CameraNode(Point(b, a, 1.0), cue = Cue(transition = Transition.FADE_OUT)),
                    )
                )
                .compile()
        for (mix in listOf(Mix(), Mix(solo = Track.EFFECTS))) {
            CuePlayer(player, plan, true, "noir", mix, external = true).use {
                it.advance(0.0)
                it.freeze(0.2)
                it.seek(plan.duration)
                it.seek(0.1)
                it.advance(plan.duration, true)
            }
        }
        assertFalse(
            Mockito.mockingDetails(player).invocations.any { it.method.name == "postEffects" }
        )
    }
}
