/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.authoring

import com.awakekt.awake.compose.di.rememberResolve
import com.awakekt.awake.compose.foundation.text.Text
import com.awakekt.awake.core.di.Container
import com.awakekt.awake.core.di.container
import com.awakekt.awake.core.di.module
import com.awakekt.awake.core.state.ContextualEffectDrainer
import com.awakekt.awake.core.state.FrameEventRouter
import com.awakekt.awake.core.state.childStoreScope
import com.awakekt.awake.core.state.projectedStore
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.bootstrap.dsl.app
import com.awakekt.awake.scene.runtime.drainWorldEvents
import com.awakekt.awake.scene.runtime.emitEvent
import com.awakekt.awake.scene.runtime.session.SceneBridge
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SceneDiAndEventsTest {
    private data class AppConfig(val title: String)

    private class SceneRepo(val label: String) : AutoCloseable {
        var closed: Boolean = false
            private set

        override fun close() {
            closed = true
        }
    }

    private sealed interface HudEvent {
        data class OpenPanel(val panelId: String) : HudEvent
    }

    @Test
    fun sceneProvidesScopedDiContainerToUiInheritsAppContainerAndDisposesSingletons() = runTest {
        val appContainer = container {
            singleton { AppConfig("Harbor") }
        }
        val extraModule = module {
            singleton("tag") { "extra" }
        }
        var resolvedTitle = ""
        var resolvedLabel = ""
        var resolvedTag = ""
        var repo: SceneRepo? = null

        val game = app {
            service(Container::class, appContainer)
            scene("di-scene") {
                di(extraModule)
                di { singleton { SceneRepo("scoped-repo") } }
                ui {
                    resolvedTitle = rememberResolve<AppConfig>().title
                    val r = rememberResolve<SceneRepo>()
                    repo = r
                    resolvedLabel = r.label
                    resolvedTag = rememberResolve<String>(qualifier = "tag")
                    Text("$resolvedTitle:$resolvedLabel:$resolvedTag")
                }
            }
        }

        game.ready(RecordingRenderer())
        game.update(1f / 60f, 320f, 240f)

        assertEquals("Harbor", resolvedTitle)
        assertEquals("scoped-repo", resolvedLabel)
        assertEquals("extra", resolvedTag)
        val activeRepo = checkNotNull(repo)
        assertFalse(activeRepo.closed)
        assertFalse(appContainer.isClosed)

        game.dispose()
        assertTrue(activeRepo.closed)
        assertTrue(appContainer.isClosed)
    }

    @Test
    fun worldEventBusRoutesEcsEventsIntoSceneBridgeWithoutPollingFlags() = runTest {
        val received = mutableListOf<String>()
        var emitNow = false

        val game = app {
            scene("events-scene") {
                frameSystem("emit-events") {
                    object : System {
                        override fun update(world: World, delta: Float) {
                            if (emitNow) {
                                world.emitEvent(HudEvent.OpenPanel("merchant"))
                                emitNow = false
                            }
                        }
                    }
                }
                bridge {
                    val store = projectedStore<String, Unit>(scope = session.coroutineScope.childStoreScope())
                    val router = FrameEventRouter<World, Any>()
                    router.on<HudEvent.OpenPanel> { _, event -> received += event.panelId }
                    val drainer = ContextualEffectDrainer<World>()
                    drainer.drainWorldEvents(world = { it }, router = router)
                    drainer.bindProjected(
                        store = store,
                        closeWithDrainer = true,
                        isVisible = { received.isNotEmpty() },
                        project = { received.lastOrNull() },
                    )
                    object : SceneBridge {
                        override fun beforeAdvance(world: World, delta: Float) = drainer.drainEffects(world)
                        override fun afterAdvance(world: World, delta: Float) = drainer.sync(world)
                        override fun close() = drainer.close()
                    }
                }
            }
        }

        game.ready(RecordingRenderer())
        game.update(1f / 60f, 320f, 240f)
        assertTrue(received.isEmpty())

        emitNow = true
        game.update(1f / 60f, 320f, 240f)
        assertEquals(listOf("merchant"), received)

        game.dispose()
    }
}
