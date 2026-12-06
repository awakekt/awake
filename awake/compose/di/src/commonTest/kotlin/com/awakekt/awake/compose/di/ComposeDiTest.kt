/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.compose.di

import com.awakekt.awake.compose.runtime.Applier
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.RememberHolder
import com.awakekt.awake.compose.runtime.Slot
import com.awakekt.awake.compose.runtime.reconcile
import com.awakekt.awake.core.di.container
import com.awakekt.awake.core.di.get
import com.awakekt.awake.core.di.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ComposeDiTest {

    private class TestNode : RememberHolder {
        private val _rememberSlots = mutableListOf<Any?>()
        override val rememberSlots: List<Any?> get() = _rememberSlots
    }

    private class TestApplier : Applier {
        override fun childCount(slot: Slot) = 0
        override fun typeAt(slot: Slot, index: Int): Any? = null
        override fun keyAt(slot: Slot, index: Int): Any? = null
        override fun nodeAt(slot: Slot, index: Int): Any = Unit
        override fun createAt(slot: Slot, index: Int, type: Any, key: Any?): Any = Unit
        override fun moveTo(slot: Slot, from: Int, to: Int) = Unit
        override fun truncateFrom(slot: Slot, index: Int) = Unit
        override fun down(slot: Slot, index: Int) = Unit
        override fun up() = Unit
    }

    interface GreetingService {
        fun greet(): String
    }

    class EnglishGreetingService : GreetingService {
        override fun greet(): String = "Hello"
    }

    private fun compose(root: TestNode = TestNode(), content: context(Composer) () -> Unit) {
        reconcile(TestApplier(), root, content)
    }

    @Test
    fun resolveGetsDependencyFromAmbientContainer() {
        val testContainer = container(
            module {
                singleton<GreetingService> { EnglishGreetingService() }
            },
        )

        var result = ""
        compose {
            ProvideContainer(testContainer) {
                val service = resolve<GreetingService>()
                result = service.greet()
            }
        }

        assertEquals("Hello", result)
    }

    @Test
    fun rememberResolveCachesInstanceAcrossEvaluations() {
        val testContainer = container(
            module {
                factory { EnglishGreetingService() }
            },
        )

        val root = TestNode()
        var firstInstance: EnglishGreetingService? = null
        var secondInstance: EnglishGreetingService? = null

        compose(root) {
            ProvideContainer(testContainer) {
                firstInstance = rememberResolve<EnglishGreetingService>()
            }
        }
        compose(root) {
            ProvideContainer(testContainer) {
                secondInstance = rememberResolve<EnglishGreetingService>()
            }
        }

        kotlin.test.assertSame(firstInstance, secondInstance)
    }

    @Test
    fun rememberResolveReResolvesWhenAmbientContainerChanges() {
        val firstContainer = container {
            singleton<GreetingService> { EnglishGreetingService() }
        }
        val secondContainer = container {
            singleton<GreetingService> { EnglishGreetingService() }
        }

        val root = TestNode()
        var firstInstance: GreetingService? = null
        var secondInstance: GreetingService? = null

        compose(root) {
            ProvideContainer(firstContainer) {
                firstInstance = rememberResolve<GreetingService>()
            }
        }
        compose(root) {
            ProvideContainer(secondContainer) {
                secondInstance = rememberResolve<GreetingService>()
            }
        }

        kotlin.test.assertNotSame(firstInstance, secondInstance)
        kotlin.test.assertSame(secondContainer.get(com.awakekt.awake.core.di.Key(GreetingService::class)), secondInstance)
    }

    @Test
    fun provideChildContainerInheritsOverridesAndAutoClosesOnKeyChangeOrExit() {
        var closedCount = 0
        class ScopedRepo(val tag: String) : AutoCloseable {
            override fun close() {
                closedCount++
            }
        }

        val parent = container {
            singleton<GreetingService> { EnglishGreetingService() }
        }
        val root = TestNode()
        var show = true
        var scopeKey = "scene-a"
        var seenGreeting = ""
        var seenTag = ""

        val content: context(Composer)
        () -> Unit = {
            ProvideContainer(parent) {
                if (show) {
                    com.awakekt.awake.compose.runtime.key("scoped") {
                        ProvideChildContainer(
                            key = scopeKey,
                            configure = { singleton { ScopedRepo(scopeKey) } },
                        ) {
                            seenGreeting = resolve<GreetingService>().greet()
                            seenTag = resolve<ScopedRepo>().tag
                        }
                    }
                }
            }
        }

        compose(root, content)
        compose(root, content)
        assertEquals("Hello", seenGreeting)
        assertEquals("scene-a", seenTag)
        assertEquals(0, closedCount)

        scopeKey = "scene-b"
        compose(root, content)
        assertEquals("scene-b", seenTag)
        assertEquals(1, closedCount)

        show = false
        compose(root, content)
        assertEquals(2, closedCount)
    }

    @Test
    fun rememberScopedCreatesFromAmbientContainerAndClosesOnForget() {
        var closed = 0
        class ScopedController(val greeting: String) : AutoCloseable {
            override fun close() {
                closed++
            }
        }

        val testContainer = container {
            singleton<GreetingService> { EnglishGreetingService() }
        }
        val root = TestNode()
        var show = true
        var first: ScopedController? = null
        var second: ScopedController? = null

        compose(root) {
            ProvideContainer(testContainer) {
                if (show) {
                    com.awakekt.awake.compose.runtime.key("ctrl") {
                        first = rememberScoped { ScopedController(get<GreetingService>().greet()) }
                    }
                }
            }
        }
        compose(root) {
            ProvideContainer(testContainer) {
                if (show) {
                    com.awakekt.awake.compose.runtime.key("ctrl") {
                        second = rememberScoped { ScopedController(get<GreetingService>().greet()) }
                    }
                }
            }
        }
        kotlin.test.assertSame(first, second)
        assertEquals("Hello", first?.greeting)
        assertEquals(0, closed)

        show = false
        compose(root) {
            ProvideContainer(testContainer) {
                if (show) {
                    com.awakekt.awake.compose.runtime.key("ctrl") {
                        rememberScoped { ScopedController(get<GreetingService>().greet()) }
                    }
                }
            }
        }
        assertEquals(1, closed)
    }

    @Test
    fun currentContainerThrowsWhenNotProvided() {
        assertFailsWith<IllegalStateException> {
            compose {
                currentContainer()
            }
        }
    }
}
