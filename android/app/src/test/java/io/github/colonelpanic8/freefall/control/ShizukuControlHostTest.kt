@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.colonelpanic8.freefall.control

import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.DeadObjectException
import android.os.IBinder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class ShizukuControlHostTest {
    @Test
    fun `running binder works even when default Shizuku package is absent`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge =
                FakeShizukuBridge(
                    installed = false,
                    binderAlive = true,
                    granted = true,
                )
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(FakeDeviceControl()) }

            assertEquals(ShizukuControlHost.ALLOWED, host.accessStatus())
            assertEquals(null, host.unavailableReason())
            assertEquals(ShizukuControlHost.ALLOWED, host.requestAccess())
        }

    @Test
    fun `stopped binder distinguishes installed Shizuku from missing Shizuku`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val installedBridge = FakeShizukuBridge(installed = true, binderAlive = false, granted = false)
            val installedHost = ShizukuControlHost(bridge = installedBridge, mainDispatcher = dispatcher)
            assertEquals(ShizukuControlHost.SERVER_STOPPED, installedHost.accessStatus())
            assertEquals(ShizukuControlHost.SERVER_STOPPED, installedHost.requestAccess())

            val missingBridge = FakeShizukuBridge(installed = false, binderAlive = false, granted = false)
            val missingHost = ShizukuControlHost(bridge = missingBridge, mainDispatcher = dispatcher)
            assertEquals(ShizukuControlHost.NOT_INSTALLED, missingHost.accessStatus())
            assertEquals(ShizukuControlHost.NOT_INSTALLED, missingHost.requestAccess())
        }

    @Test
    fun `second Allow Shizuku tap replaces stale pending permission request`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = false)
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(FakeDeviceControl()) }

            val firstAttempt = async(dispatcher) { host.requestAccess() }
            runCurrent()
            assertEquals(1, bridge.permissionRequests)

            // User dismissed the first Shizuku dialog without a callback, then tapped Allow Shizuku again.
            val secondAttempt = async(dispatcher) { host.requestAccess() }
            runCurrent()
            assertEquals(2, bridge.permissionRequests)
            assertTrue(firstAttempt.isCancelled)
            assertTrue(runCatching { firstAttempt.await() }.exceptionOrNull() is CancellationException)

            bridge.granted = true
            bridge.deliverPermissionResult(ShizukuControlHost.PERMISSION_REQUEST_CODE, granted = true)
            assertEquals(ShizukuControlHost.ALLOWED, secondAttempt.await())
        }

    @Test
    fun `binder death fails pending permission instead of hanging`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = false)
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )

            val attempt = async(dispatcher) { host.requestAccess() }
            runCurrent()
            assertEquals(1, bridge.permissionRequests)

            bridge.binderAlive = false
            bridge.deliverBinderDead()
            assertEquals(ShizukuControlHost.SERVER_STOPPED, attempt.await())
        }

    @Test
    fun `host resume resolves pending permission granted in Shizuku app`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = false)
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(FakeDeviceControl()) }

            val attempt = async(dispatcher) { host.requestAccess() }
            runCurrent()
            assertEquals(1, bridge.permissionRequests)

            bridge.granted = true
            host.onHostResumed()
            assertEquals(ShizukuControlHost.ALLOWED, attempt.await())
        }

    @Test
    fun `stalled helper binding times out and allows retry`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    bindTimeoutMillis = 500L,
                    foregroundSurfaceOverride = { true },
                )

            val firstAttempt = async(dispatcher) { host.requestAccess() }
            advanceTimeBy(600L)
            assertEquals(ShizukuControlHost.HELPER_TIMEOUT, firstAttempt.await())
            assertEquals(1, bridge.unbindCalls)

            bridge.onBind = { host.onHelperConnected(FakeDeviceControl()) }
            assertEquals(ShizukuControlHost.ALLOWED, host.requestAccess())
        }

    @Test
    fun `cancelled bind detaches without making the next attempt wait for the old timeout`() =
        runTest {
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = StandardTestDispatcher(testScheduler),
                    foregroundSurfaceOverride = { true },
                )
            val first = async { host.requestAccess() }
            runCurrent()
            first.cancel()
            runCurrent()
            assertEquals(1, bridge.unbindCalls)
            bridge.onBind = { host.onHelperConnected(FakeDeviceControl()) }
            assertEquals(ShizukuControlHost.ALLOWED, host.requestAccess())
            assertEquals(0L, testScheduler.currentTime)
        }

    @Test
    fun `virtual display lifecycle delegates open, command, and close to Shizuku helper`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val fake = FakeDeviceControl()
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(fake) }

            val display = host.VirtualControl(42L)
            val opening = async { display.open() }
            runCurrent()
            assertEquals(7, display.displayId)
            assertEquals(Triple(720, 1600, 320), fake.openedVirtualDisplay)
            assertEquals(listOf("global"), fake.virtualCommands)
            assertEquals(ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME).params.toString(), fake.lastParams)
            display.onAppsReady(0)
            display.onAppsReady(6)
            runCurrent()
            assertTrue(opening.isActive)
            display.onAppsReady(7)
            opening.await()

            display.command(ScreenPrimitives.tap(ScreenPoint(120, 240)))
            assertEquals(listOf("global", "tap"), fake.virtualCommands)

            bridge.deliverBinderDead()
            val late = runCatching { display.command(ScreenPrimitives.tap(ScreenPoint(4, 5))) }
            assertTrue(late.isFailure)
            assertEquals(listOf("global", "tap"), fake.virtualCommands)
            display.close()
            assertEquals(listOf(42L, 42L, 42L, 42L), fake.leases)
            assertEquals(1, fake.closeVirtualDisplayCalls)
        }

    @Test
    fun `voice launch and search never send a label to the Shizuku helper`() =
        runTest {
            val helper = FakeDeviceControl()
            val bridge = FakeShizukuBridge(granted = true)
            val display = openVirtualDisplay(helper, bridge)
            val actions = mutableListOf<String>()
            val grid =
                GridPage(
                    display = { 7 },
                    ready = { true },
                    open = {
                        actions += "open $it"
                        AppOpenResult.OPENED
                    },
                    search = { text, _ ->
                        actions += "search $text"
                        true
                    },
                    fallback = { actions += "fallback" },
                )
            VirtualAppGrid.attach(grid)
            try {
                assertTrue(display.command(ScreenPrimitives.inputCommand("计算器", false)))
                assertTrue(display.command(openVirtualApp("计算器")))
                assertFalse(display.command(openVirtualApp("计算器")) { false })
                assertEquals(listOf("search 计算器", "open 计算器"), actions)
                assertEquals(listOf("global"), helper.virtualCommands)
                VirtualAppGrid.detach(grid)
                val noGrid = runCatching { display.command(openVirtualApp("计算器")) }.exceptionOrNull()
                assertTrue(noGrid is PortalCommandFailure && !noGrid.dispatched)
                assertEquals(listOf("global"), helper.virtualCommands)
                assertTrue(display.command(ScreenPrimitives.inputCommand("测试", false)))
                assertEquals(listOf("global", "keyboard/input"), helper.virtualCommands)
            } finally {
                VirtualAppGrid.detach(grid)
                display.close()
            }
        }

    private val declinedVirtualTap = """{"ok":false,"dispatched":false,"recoverable":true,"detail":"touch was not accepted"}"""

    private suspend fun TestScope.openVirtualDisplay(
        helper: FakeDeviceControl,
        bridge: FakeShizukuBridge = FakeShizukuBridge(granted = true),
    ): ShizukuControlHost.VirtualControl {
        val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler), clockMillis = { testScheduler.currentTime })
        bridge.onBind = { host.onHelperConnected(helper) }
        val display = host.VirtualControl(53L)
        val opening = async { display.open() }
        runCurrent()
        display.onAppsReady(7)
        opening.await()
        return display
    }

    @Test
    fun `virtual tap retries one explicit refusal after checking the same live lease without rebinding`() =
        runTest {
            val bridge = FakeShizukuBridge(granted = true)
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper, bridge)
            val tap = ScreenPrimitives.tap(ScreenPoint(90, 220))
            val requests = mutableListOf<String?>()
            var checked = false
            helper.commandHandler = { _, params, _ ->
                requests += params
                if (checked) """{"ok":true}""" else declinedVirtualTap
            }
            display.recheckTap = {
                assertEquals(1, requests.size)
                assertEquals(7, display.displayId)
                checked = true
                true
            }
            assertTrue(display.command(tap))
            assertTrue(display.lastCommandRetried)
            assertEquals(listOf(tap.params.toString(), tap.params.toString()), requests)
            assertEquals(listOf("global", "tap", "tap"), helper.virtualCommands)
            assertEquals(listOf(53L, 53L, 53L, 53L), helper.leases)
            assertEquals(1, bridge.bindCalls)
            assertEquals(0, bridge.unbindCalls)
            assertTrue(display.command(tap))
            assertFalse(display.lastCommandRetried)
            display.close()
        }

    @Test
    fun `virtual tap refused twice never issues a third command`() =
        runTest {
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper)
            helper.commandHandler = { _, _, _ -> declinedVirtualTap }
            var checks = 0
            display.recheckTap = {
                checks++
                true
            }
            val result = runCatching { display.command(ScreenPrimitives.tap(ScreenPoint(10, 35))) }
            assertTrue(result.exceptionOrNull() is PortalCommandFailure)
            assertEquals(1, checks)
            assertTrue(display.lastCommandRetried)
            assertEquals(listOf("global", "tap", "tap"), helper.virtualCommands)
            display.close()
        }

    @Test
    fun `virtual tap requires an active session before dispatch and a positive recheck before retry`() =
        runTest {
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper)
            val tap = ScreenPrimitives.tap(ScreenPoint(12, 24))
            helper.commandHandler = { _, _, _ -> declinedVirtualTap }
            assertFalse(display.command(tap) { false })
            assertEquals(listOf("global"), helper.virtualCommands)
            assertFalse(display.command(tap))
            assertFalse(display.lastCommandRetried)
            display.recheckTap = { false }
            assertFalse(display.command(tap))
            assertFalse(display.lastCommandRetried)
            assertEquals(listOf("global", "tap", "tap"), helper.virtualCommands)
            display.close()
        }

    @Test
    fun `virtual display changes during recheck cancel the second touch`() =
        runTest {
            for (change in listOf("session", "lease", "helper", "permission", "expired")) {
                val bridge = FakeShizukuBridge(granted = true)
                val helper = FakeDeviceControl()
                val display = openVirtualDisplay(helper, bridge)
                helper.commandHandler = { _, _, _ -> declinedVirtualTap }
                var active = true
                var checks = 0
                display.recheckTap = {
                    delay(40)
                    checks++
                    when (change) {
                        "session" -> active = false
                        "lease" -> display.close()
                        "helper" -> bridge.deliverBinderDead()
                        "permission" -> bridge.granted = false
                        "expired" -> delay(20_000)
                    }
                    true
                }
                val result = runCatching { display.command(ScreenPrimitives.tap(ScreenPoint(20, 30))) { active } }
                assertTrue(change, result.getOrNull() == false || result.exceptionOrNull() is ShizukuUnavailableException)
                assertEquals(change, 1, checks)
                assertEquals(change, listOf("global", "tap"), helper.virtualCommands)
                assertFalse(change, display.lastCommandRetried)
                assertEquals(change, 1, bridge.bindCalls)
                assertEquals(change, 0, bridge.permissionRequests)
                display.close()
            }
        }

    @Test
    fun `cancelling an in-progress virtual target check never resends the tap`() =
        runTest {
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper)
            helper.commandHandler = { _, _, _ -> declinedVirtualTap }
            var checking = false
            display.recheckTap = {
                checking = true
                delay(1_000)
                true
            }
            val pending = async { display.command(ScreenPrimitives.tap(ScreenPoint(25, 60))) }
            runCurrent()
            assertTrue(checking)
            pending.cancel()
            pending.join()
            assertTrue(pending.isCancelled)
            assertEquals(listOf("global", "tap"), helper.virtualCommands)
            assertFalse(display.lastCommandRetried)
            display.close()
        }

    @Test
    fun `virtual tap ignores malformed ambiguous partial and unrelated refusal replies for retry purposes`() =
        runTest {
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper)
            display.recheckTap = { error("unexpected virtual retry check") }
            val replies =
                listOf(
                    "{",
                    """{"ok":false,"detail":"touch was not accepted"}""",
                    declinedVirtualTap.replace("\"ok\":false", "\"ok\":\"false\""),
                    declinedVirtualTap.replace("\"dispatched\":false", "\"dispatched\":\"false\""),
                    declinedVirtualTap.replace("true", "\"true\""),
                    declinedVirtualTap.replace("\"dispatched\":false", "\"dispatched\":true"),
                    declinedVirtualTap.replace("\"recoverable\":true", "\"recoverable\":false"),
                    declinedVirtualTap.replace("touch was not accepted", "the gesture was only partly delivered"),
                    declinedVirtualTap.replace("touch was not accepted", "input outcome unknown"),
                )
            for (reply in replies) {
                helper.commandHandler = { _, _, _ -> reply }
                val result = runCatching { display.command(ScreenPrimitives.tap(ScreenPoint(34, 52))) }
                assertTrue(reply, result.exceptionOrNull() is PortalCommandFailure)
                assertFalse(display.lastCommandRetried)
            }
            assertEquals(replies.size, helper.virtualCommands.count { it == "tap" })
            display.close()
        }

    @Test
    fun `virtual recovery never retries text keys navigation or swipes even on an explicit touch refusal`() =
        runTest {
            val helper = FakeDeviceControl()
            val display = openVirtualDisplay(helper)
            display.recheckTap = { error("unexpected virtual retry check") }
            helper.commandHandler = { _, _, _ -> declinedVirtualTap }
            val commands =
                listOf(
                    ScreenPrimitives.inputCommand("测试", clear = false),
                    ScreenPrimitives.key(ScreenPrimitives.KEYCODE_ENTER),
                    ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME),
                    ScreenPrimitives.swipe(ScreenPoint(20, 10), ScreenPoint(25, 60), 100),
                )
            for (command in commands) {
                val result = runCatching { display.command(command) }
                assertTrue(command.method, result.exceptionOrNull() is PortalCommandFailure)
                assertFalse(display.lastCommandRetried)
            }
            assertEquals(listOf("global") + commands.map { it.method }, helper.virtualCommands)
            display.close()
        }

    @Test
    fun `a wallpaper-only display never becomes ready and the caller can release it`() =
        runTest {
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val fake = FakeDeviceControl()
            val host = ShizukuControlHost(bridge, mainDispatcher = StandardTestDispatcher(testScheduler))
            bridge.onBind = { host.onHelperConnected(fake) }
            val display = host.VirtualControl(43L)
            val result = runCatching { display.open() }
            assertTrue(result.exceptionOrNull() is ShizukuUnavailableException)
            assertTrue(result.exceptionOrNull()?.message?.contains("Apps screen") == true)
            display.close()
            assertEquals(1, fake.closeVirtualDisplayCalls)
            assertEquals(null, display.displayId)
        }

    @Test
    fun `sticky binder received during init does not synchronously re-enter lazy caller`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge =
                FakeShizukuBridge(
                    installed = true,
                    binderAlive = true,
                    granted = true,
                    stickyBinderReceived = true,
                )
            var refreshes = 0

            lateinit var lazyHolder: Lazy<Pair<ShizukuControlHost, Unit>>
            val lazyHost: ShizukuControlHost by lazy {
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    onAccessChanged = {
                        lazyHolder.value.second
                        refreshes++
                    },
                )
            }
            lazyHolder =
                lazy {
                    lazyHost to Unit
                }

            assertEquals(ShizukuControlHost.ALLOWED, lazyHolder.value.first.accessStatus())
            assertEquals(0, refreshes)

            bridge.deliverBinderReceived()
            assertEquals(1, refreshes)
        }

    @Test
    fun `setOnAccessChanged receives subsequent binder and permission updates`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge =
                FakeShizukuBridge(
                    installed = true,
                    binderAlive = true,
                    granted = false,
                    stickyBinderReceived = true,
                )
            val host = ShizukuControlHost(bridge = bridge, mainDispatcher = dispatcher)
            var updates = 0
            host.setOnAccessChanged { updates++ }

            assertEquals(0, updates)
            bridge.deliverBinderReceived()
            bridge.deliverPermissionResult(ShizukuControlHost.PERMISSION_REQUEST_CODE, granted = true)
            bridge.deliverBinderDead()
            assertEquals(3, updates)
        }

    @Test
    fun `main display rechecks session and service after binding before sending any input`() =
        runTest {
            val commands =
                listOf(
                    ScreenPrimitives.tap(ScreenPoint(555, 1937)),
                    ScreenPrimitives.swipe(ScreenPoint(30, 40), ScreenPoint(50, 90), 100),
                    ScreenPrimitives.inputCommand("测试", clear = false),
                )
            for (reason in listOf("session", "permission", "helper", "server")) {
                for (command in commands) {
                    val bridge = FakeShizukuBridge(granted = true)
                    val helper = FakeDeviceControl()
                    val other = FakeDeviceControl()
                    val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler))
                    var active = true
                    bridge.onBind = {
                        host.onHelperConnected(helper)
                        when (reason) {
                            "session" -> active = false
                            "permission" -> bridge.granted = false
                            "helper" -> host.onHelperConnected(other)
                            "server" -> bridge.binderAlive = false
                        }
                    }
                    val screen = host.asTransport()
                    (screen as TapRetryCheck).recheckTap = { error("A revoked target must not trigger recovery") }
                    assertFalse(screen.command(command) { active })
                    assertEquals(if (active) "Control unavailable" else "Screen paused or changed", screen.beforeDispatchFailure)
                    assertFalse((screen as RetryAwareTransport).lastCommandRetried)
                    assertEquals(0, helper.commandCalls + other.commandCalls)
                    assertEquals(0, bridge.permissionRequests)
                }
            }
        }

    @Test
    fun `slow main display bind checks the live target before a single initial dispatch`() =
        runTest {
            for (reason in listOf("ok", "changed", "session", "revoked", "stalled")) {
                val bridge = FakeShizukuBridge(granted = true)
                val helper = FakeDeviceControl()
                var now = 1_000L
                var active = true
                val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler), clockMillis = { now })
                bridge.onBind = {
                    now += 1_154L
                    host.onHelperConnected(helper)
                }
                val screen = host.asTransport()
                var checks = 0
                (screen as TapRetryCheck).recheckTap = {
                    checks++
                    assertEquals(0, helper.commandCalls)
                    // Capture must be able to use the same helper outside its IPC worker.
                    assertTrue(host.withFrameRecovery { it === helper })
                    when (reason) {
                        "session" -> active = false
                        "revoked" -> bridge.granted = false
                        "stalled" -> bridge.onAlive = { now += 501L }
                    }
                    reason != "changed"
                }
                val tap = ScreenPrimitives.tap(ScreenPoint(555, 1937))
                assertEquals(reason == "ok", screen.command(tap) { active })
                assertEquals(1, checks)
                assertEquals(if (reason == "ok") 1 else 0, helper.commandCalls)
                assertEquals(reason == "ok", screen.beforeDispatchFailure == null)
                assertFalse((screen as RetryAwareTransport).lastCommandRetried)
                assertEquals(0, bridge.unbindRemoveCalls)

                // A new valid request must not inherit the previous refusal.
                bridge.granted = true
                bridge.onAlive = null
                assertTrue(screen.command(tap))
                assertEquals(null, screen.beforeDispatchFailure)
                assertEquals(1, checks)
            }
        }

    @Test
    fun `an unrelated refusal cannot trigger a main display tap retry`() =
        runTest {
            val bridge = FakeShizukuBridge(granted = true)
            val helper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        """{"ok":false,"detail":"no focused window","dispatched":false,"recoverable":true}"""
                    },
                )
            val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler))
            bridge.onBind = { host.onHelperConnected(helper) }
            val screen = host.asTransport()
            (screen as TapRetryCheck).recheckTap = { error("An unrelated refusal cannot trigger recovery") }
            assertFalse(screen.command(ScreenPrimitives.tap(ScreenPoint(555, 1937))))
            assertEquals(1, helper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)
        }

    @Test
    fun `pre-dispatch recoverable command failure restarts helper and succeeds on retry`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val firstHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        """{"ok":false,"detail":"touch was not accepted","dispatched":false,"recoverable":true}"""
                    },
                )
            val secondHelper = FakeDeviceControl()
            val helpers = ArrayDeque(listOf(firstHelper, secondHelper))
            var now = 1_000L
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    clockMillis = { now },
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }

            val screen = host.asTransport()
            val state = screen as RetryAwareTransport
            var checks = 0
            (screen as TapRetryCheck).recheckTap = {
                delay(50L)
                checks++
                assertEquals(1, bridge.unbindRemoveCalls)
                assertFalse(state.lastCommandRetried)
                true
            }

            assertTrue(screen.command(ScreenPrimitives.tap(ScreenPoint(100, 200))))
            assertTrue(state.lastCommandRetried)
            assertEquals(1, firstHelper.commandCalls)
            assertEquals(1, secondHelper.commandCalls)
            assertEquals(1, bridge.unbindRemoveCalls)
            assertEquals(1, checks)

            assertTrue(screen.command(ScreenPrimitives.tap(ScreenPoint(300, 200))))
            assertFalse(state.lastCommandRetried)
            assertEquals(1, checks)
        }

    @Test
    fun `persistent recoverable failure marks repaired and respects auto-restart cooldown`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val failing = { _: String?, _: String?, _: Long ->
                """{"ok":false,"detail":"touch was not accepted","dispatched":false,"recoverable":true}"""
            }
            val helpers = ArrayDeque(listOf(FakeDeviceControl(failing), FakeDeviceControl(failing), FakeDeviceControl()))
            var now = 1_000L
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    autoRestartCooldownMillis = 30_000L,
                    clockMillis = { now },
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }

            val screen = host.asTransport()
            (screen as TapRetryCheck).recheckTap = { true }
            val firstFailure =
                runCatching { screen.command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as PortalCommandFailure
            assertTrue((screen as RetryAwareTransport).lastCommandRetried)
            assertEquals(1, helpers.size)
            assertTrue(firstFailure.repaired)
            assertFalse(firstFailure.dispatched)
            assertTrue(firstFailure.recoverable)
            assertEquals("touch was not accepted", firstFailure.detail)
            assertEquals(1, bridge.unbindRemoveCalls)

            // Immediate follow-up within cooldown does not thrash-restart the helper.
            now += 5_000L
            val secondFailure =
                runCatching { screen.command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as PortalCommandFailure
            assertFalse(secondFailure.repaired)
            assertEquals(1, bridge.unbindRemoveCalls)

            // Once cooldown expires, auto-restart repairs cleanly.
            now += 30_000L
            screen.command(ScreenPrimitives.tap(ScreenPoint(10, 20)))
            assertEquals(2, bridge.unbindRemoveCalls)
        }

    @Test
    fun `dispatched or non-recoverable failures do not restart helper or duplicate input`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val partialHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        """{"ok":false,"detail":"the gesture was only partly delivered","dispatched":true,"recoverable":true}"""
                    },
                )
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(partialHelper) }

            val partial =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as PortalCommandFailure
            assertTrue(partial.dispatched)
            assertFalse(partial.repaired)
            assertEquals(1, partialHelper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)

            partialHelper.commandHandler = { _, _, _ ->
                """{"ok":false,"detail":"no text field is focused","dispatched":false,"recoverable":false}"""
            }
            val semantic =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as PortalCommandFailure
            assertFalse(semantic.dispatched)
            assertFalse(semantic.recoverable)
            assertFalse(semantic.repaired)
            assertEquals(2, partialHelper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)
        }

    @Test
    fun `mid-command remote exception distinguishes helper crash from stopped Shizuku without retrying`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val crashingHelper = FakeDeviceControl(commandHandler = { _, _, _ -> throw DeadObjectException() })
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(crashingHelper) }

            val helperCrash =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as ShizukuUnavailableException
            assertEquals(ShizukuControlHost.HELPER_STOPPED_DURING_INPUT, helperCrash.message)
            assertTrue(helperCrash.inputUncertain)
            assertEquals(1, crashingHelper.commandCalls)

            val serverDeathHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        bridge.binderAlive = false
                        throw DeadObjectException()
                    },
                )
            bridge.onBind = { host.onHelperConnected(serverDeathHelper) }
            val serverDeath =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as ShizukuUnavailableException
            assertEquals(ShizukuControlHost.SERVER_STOPPED, serverDeath.message)
            assertTrue(serverDeath.inputUncertain)
            assertEquals(1, serverDeathHelper.commandCalls)
        }

    @Test
    fun `videoFrame recovers from helper crash when Shizuku server is still running`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val deadHelper = FakeDeviceControl(videoFrameHandler = { _, _ -> throw DeadObjectException() })
            val liveHelper =
                FakeDeviceControl(
                    videoFrameHandler = { size, _ ->
                        size?.set(0, 1080)
                        size?.set(1, 2400)
                        null
                    },
                )
            val helpers = ArrayDeque(listOf(deadHelper, liveHelper))
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }

            // liveHelper returns dimensions cleanly through withFrameRecovery.
            val frame =
                host.withFrameRecovery { helper ->
                    val size = IntArray(2)
                    helper.videoFrame(size, 4_000L)
                    size[0] to size[1]
                }
            assertEquals(1080 to 2400, frame)
            assertEquals(1, deadHelper.videoFrameCalls)
            assertEquals(1, liveHelper.videoFrameCalls)
        }

    @Test
    fun `concurrent frame call recovers cleanly when command restarts the helper`() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
                val frameEntered = CountDownLatch(1)
                val killFrame = CountDownLatch(1)
                val firstHelper =
                    FakeDeviceControl(
                        commandHandler = { _, _, _ ->
                            """{"ok":false,"detail":"touch was not accepted","dispatched":false,"recoverable":true}"""
                        },
                        videoFrameHandler = { _, _ ->
                            frameEntered.countDown()
                            assertTrue(killFrame.await(5, TimeUnit.SECONDS))
                            throw DeadObjectException()
                        },
                    )
                val secondHelper =
                    FakeDeviceControl(
                        videoFrameHandler = { size, _ ->
                            size?.set(0, 1080)
                            size?.set(1, 2400)
                            null
                        },
                    )
                val helpers = ArrayDeque(listOf(firstHelper, secondHelper))
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = dispatcher,
                        ipcDispatcher = Dispatchers.IO.limitedParallelism(4),
                        clockMillis = { 1_000L },
                        foregroundSurfaceOverride = { true },
                    )
                bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }
                bridge.onUnbind = { remove -> if (remove) killFrame.countDown() }

                // Prime binding so both calls start on firstHelper.
                assertEquals(ShizukuControlHost.ALLOWED, host.requestAccess())

                val frameJob =
                    async(dispatcher) {
                        host.withFrameRecovery { helper ->
                            val size = IntArray(2)
                            helper.videoFrame(size, 4_000L)
                            size[0] to size[1]
                        }
                    }
                assertTrue(frameEntered.await(5, TimeUnit.SECONDS))

                val screen = host.asTransport()
                (screen as TapRetryCheck).recheckTap = { true }
                val commandJob = async(dispatcher) { screen.command(ScreenPrimitives.tap(ScreenPoint(50, 60))) }

                assertTrue(commandJob.await())
                assertEquals(1080 to 2400, frameJob.await())
                assertEquals(1, firstHelper.commandCalls)
                assertEquals(1, secondHelper.commandCalls)
                assertEquals(1, firstHelper.videoFrameCalls)
                assertEquals(1, secondHelper.videoFrameCalls)
                assertEquals(1, bridge.unbindRemoveCalls)
            }
        }

    @Test
    fun `frame capture error does not kill helper while a command is in flight`() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
                val commandEntered = CountDownLatch(1)
                val finishCommand = CountDownLatch(1)
                val helper =
                    FakeDeviceControl(
                        commandHandler = { _, _, _ ->
                            commandEntered.countDown()
                            assertTrue(finishCommand.await(5, TimeUnit.SECONDS))
                            """{"ok":true}"""
                        },
                        videoFrameHandler = { _, _ -> throw IllegalStateException("The screen could not be captured") },
                    )
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = dispatcher,
                        ipcDispatcher = Dispatchers.IO.limitedParallelism(4),
                        foregroundSurfaceOverride = { true },
                    )
                bridge.onBind = { host.onHelperConnected(helper) }

                val commandJob = async(dispatcher) { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }
                assertTrue(commandEntered.await(5, TimeUnit.SECONDS))

                val frameResult =
                    runCatching {
                        host.withFrameRecovery { bound ->
                            val size = IntArray(2)
                            bound.videoFrame(size, 4_000L)
                            size[0]
                        }
                    }
                assertTrue(frameResult.exceptionOrNull() is IllegalStateException)
                assertEquals(0, bridge.unbindRemoveCalls)

                finishCommand.countDown()
                assertTrue(commandJob.await())
                assertEquals(1, helper.commandCalls)
            }
        }

    @Test
    fun `frame timeout does not kill helper while a command is in flight`() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
                val helperMonitor = Any()
                val commandEntered = CountDownLatch(1)
                val finishCommand = CountDownLatch(1)
                val helper =
                    FakeDeviceControl(
                        commandHandler = { _, _, _ ->
                            synchronized(helperMonitor) {
                                commandEntered.countDown()
                                assertTrue(finishCommand.await(5, TimeUnit.SECONDS))
                                """{"ok":true}"""
                            }
                        },
                        videoFrameHandler = { size, _ ->
                            synchronized(helperMonitor) {
                                size?.set(0, 1080)
                                size?.set(1, 2400)
                                null
                            }
                        },
                    )
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = dispatcher,
                        ipcDispatcher = Dispatchers.IO.limitedParallelism(4),
                        frameTimeoutMillis = 100L,
                        foregroundSurfaceOverride = { true },
                    )
                bridge.onBind = { host.onHelperConnected(helper) }

                val commandJob = async(dispatcher) { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }
                assertTrue(commandEntered.await(5, TimeUnit.SECONDS))

                val frameJob =
                    async(dispatcher) {
                        host.withFrameRecovery { bound ->
                            val size = IntArray(2)
                            bound.videoFrame(size, 100L)
                            size[0] to size[1]
                        }
                    }

                // Let the queued frame call exceed frameTimeoutMillis + 500ms while the command still holds the monitor.
                Thread.sleep(750L)
                assertEquals(0, bridge.unbindRemoveCalls)
                assertTrue(commandJob.isActive)

                finishCommand.countDown()
                assertTrue(commandJob.await())
                assertEquals(1080 to 2400, frameJob.await())
                assertEquals(0, bridge.unbindRemoveCalls)
                assertEquals(1, helper.commandCalls)
            }
        }

    @Test
    fun `hung frame cancellation does not kill helper while a command is in flight`() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
                val commandEntered = CountDownLatch(1)
                val finishCommand = CountDownLatch(1)
                val frameEntered = CountDownLatch(1)
                val now = AtomicLong(1_000L)
                val helper =
                    FakeDeviceControl(
                        commandHandler = { _, _, _ ->
                            commandEntered.countDown()
                            assertTrue(finishCommand.await(5, TimeUnit.SECONDS))
                            """{"ok":true}"""
                        },
                        videoFrameHandler = { _, _ ->
                            frameEntered.countDown()
                            assertTrue(finishCommand.await(5, TimeUnit.SECONDS))
                            null
                        },
                    )
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = dispatcher,
                        ipcDispatcher = Dispatchers.IO.limitedParallelism(4),
                        hungCancelMillis = 2_500L,
                        clockMillis = now::get,
                        foregroundSurfaceOverride = { true },
                    )
                bridge.onBind = { host.onHelperConnected(helper) }

                val commandJob = async(dispatcher) { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }
                assertTrue(commandEntered.await(5, TimeUnit.SECONDS))

                val frameJob =
                    async(dispatcher) {
                        host.withFrameRecovery { bound ->
                            bound.videoFrame(IntArray(2), 4_000L)
                            1
                        }
                    }
                assertTrue(frameEntered.await(5, TimeUnit.SECONDS))
                now.addAndGet(3_000L)
                frameJob.cancel()
                frameJob.join()
                assertEquals(0, bridge.unbindRemoveCalls)

                finishCommand.countDown()
                assertTrue(commandJob.await())
                assertEquals(0, bridge.unbindRemoveCalls)
            }
        }

    @Test
    fun `cancellation retires a hung helper without disturbing fast calls`() =
        runBlocking {
            Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { dispatcher ->
                val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
                val fastEntered = CountDownLatch(1)
                val releaseFast = CountDownLatch(1)
                val hungEntered = CountDownLatch(1)
                val releaseHung = CountDownLatch(1)
                val now = AtomicLong(1_000L)
                val firstHelper =
                    FakeDeviceControl(
                        videoFrameHandler = { _, _ ->
                            if (fastEntered.count > 0) {
                                fastEntered.countDown()
                                releaseFast.await(5, TimeUnit.SECONDS)
                            } else {
                                hungEntered.countDown()
                                releaseHung.await(5, TimeUnit.SECONDS)
                            }
                            null
                        },
                    )
                val freshHelper = FakeDeviceControl()
                val helpers = ArrayDeque(listOf(firstHelper, freshHelper))
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = dispatcher,
                        ipcDispatcher = Dispatchers.IO.limitedParallelism(4),
                        hungCancelMillis = 2_500L,
                        clockMillis = now::get,
                        foregroundSurfaceOverride = { true },
                    )
                bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }

                // Fast cancel (< hungCancelMillis) leaves helper intact.
                val fastJob =
                    async(dispatcher) {
                        host.withFrameRecovery {
                            it.videoFrame(IntArray(2), 4_000L)
                            1
                        }
                    }
                assertTrue(fastEntered.await(5, TimeUnit.SECONDS))
                now.addAndGet(100L)
                fastJob.cancel()
                fastJob.join()
                releaseFast.countDown()
                assertEquals(0, bridge.unbindRemoveCalls)

                // Hung cancel (>= hungCancelMillis) retires and removes the wedged helper.
                val hungJob =
                    async(dispatcher) {
                        host.withFrameRecovery {
                            it.videoFrame(IntArray(2), 4_000L)
                            2
                        }
                    }
                assertTrue(hungEntered.await(5, TimeUnit.SECONDS))
                now.addAndGet(3_000L)
                hungJob.cancel()
                hungJob.join()
                releaseHung.countDown()
                assertEquals(1, bridge.unbindRemoveCalls)

                assertTrue(host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(1, 2))))
                assertEquals(1, freshHelper.commandCalls)
            }
        }

    @Test
    fun `post-restart retry aborts without resending when canRetry turns false`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val firstHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        """{"ok":false,"detail":"touch was not accepted","dispatched":false,"recoverable":true}"""
                    },
                )
            val secondHelper = FakeDeviceControl()
            val helpers = ArrayDeque(listOf(firstHelper, secondHelper))
            var stillActive = true
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }
            bridge.onUnbind = { remove -> if (remove) stillActive = false }

            val screen = host.asTransport()
            (screen as TapRetryCheck).recheckTap = { true }
            val dispatched = screen.command(ScreenPrimitives.tap(ScreenPoint(10, 20))) { stillActive }
            assertFalse(dispatched)
            assertEquals(1, firstHelper.commandCalls)
            assertEquals(0, secondHelper.commandCalls)
            assertEquals(1, bridge.unbindRemoveCalls)
        }

    @Test
    fun `failed target check or revoked permission during recheck aborts before replay`() =
        runTest {
            for (reason in listOf("changed", "revoked", "paused", "stopped", "expired")) {
                val bridge = FakeShizukuBridge(granted = true)
                val first =
                    FakeDeviceControl(
                        commandHandler = { _, _, _ ->
                            """{"ok":false,"detail":"touch was not accepted","dispatched":false,"recoverable":true}"""
                        },
                    )
                val second = FakeDeviceControl()
                val helpers = ArrayDeque(listOf(first, second))
                var now = 1_000L
                var active = true
                val host =
                    ShizukuControlHost(
                        bridge = bridge,
                        mainDispatcher = StandardTestDispatcher(testScheduler),
                        clockMillis = { now },
                    )
                bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }
                val screen = host.asTransport()
                var checks = 0
                (screen as TapRetryCheck).recheckTap = {
                    delay(30)
                    checks++
                    when (reason) {
                        "revoked" -> bridge.granted = false
                        "paused" -> active = false
                        "stopped" -> bridge.deliverBinderDead()
                        "expired" -> now += 20_000L
                    }
                    reason != "changed"
                }
                assertFalse(screen.command(ScreenPrimitives.tap(ScreenPoint(40, 80))) { active })
                assertEquals(1, checks)
                assertEquals(1, first.commandCalls)
                assertEquals(0, second.commandCalls)
                assertFalse((screen as RetryAwareTransport).lastCommandRetried)
                assertEquals(0, bridge.permissionRequests)
            }
        }

    @Test
    fun `even a recoverable refusal cannot repeat text keys navigation or raw input`() =
        runTest {
            val bridge = FakeShizukuBridge(granted = true)
            val helper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ ->
                        """{"ok":false,"dispatched":false,"recoverable":true}"""
                    },
                )
            val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler))
            bridge.onBind = { host.onHelperConnected(helper) }
            val screen = host.asTransport()
            (screen as TapRetryCheck).recheckTap = { true }
            val commands =
                listOf(
                    ScreenPrimitives.inputCommand("测试", clear = false),
                    ScreenPrimitives.key(ScreenPrimitives.KEYCODE_ENTER),
                    ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME),
                    ScreenPrimitives.swipe(ScreenPoint(20, 10), ScreenPoint(25, 60), 100),
                )
            for (command in commands) {
                val failure = runCatching { screen.command(command) }.exceptionOrNull() as PortalCommandFailure
                assertFalse(failure.dispatched)
                assertFalse((screen as RetryAwareTransport).lastCommandRetried)
            }
            val tap = ScreenPrimitives.tap(ScreenPoint(1, 2))
            host.command(tap.method, tap.params)
            assertFalse(host.asTransport().command(tap))
            assertEquals(commands.size + 2, helper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)
        }

    @Test
    fun `malformed or non boolean acknowledgments cannot authorize another tap`() =
        runTest {
            val bridge = FakeShizukuBridge(granted = true)
            val helper = FakeDeviceControl()
            val host = ShizukuControlHost(bridge, StandardTestDispatcher(testScheduler))
            bridge.onBind = { host.onHelperConnected(helper) }
            val screen = host.asTransport()
            (screen as TapRetryCheck).recheckTap = { true }
            val replies =
                listOf(
                    "{",
                    "null",
                    """{"dispatched":false,"recoverable":true}""",
                    """{"ok":false,"dispatched":"false","recoverable":true}""",
                    """{"ok":false,"dispatched":false,"recoverable":"true"}""",
                )
            for (raw in replies) {
                helper.commandHandler = { _, _, _ -> raw }
                val failure =
                    runCatching { screen.command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                        as PortalCommandFailure
                assertTrue(failure.dispatched)
                assertFalse(failure.recoverable)
                assertFalse((screen as RetryAwareTransport).lastCommandRetried)
            }
            assertEquals(replies.size, helper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)
        }

    @Test
    fun `an unexpected command exception never includes its input in the reply`() {
        val exception = IllegalArgumentException("bad input private123")
        val failure = encodeCommandFailure(exception)
        assertFalse(failure.toString().contains("private123"))
        assertTrue(failure["dispatched"]!!.jsonPrimitive.boolean)
        assertFalse(failure["recoverable"]!!.jsonPrimitive.boolean)
        assertFalse(canRetryCommandAfterReconnect(exception))
    }

    @Test
    fun `missing reply safety flags fail closed without retrying`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val legacyHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ -> """{"ok":false,"detail":"legacy error"}""" },
                )
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(legacyHelper) }

            val failure =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as PortalCommandFailure
            assertTrue(failure.dispatched)
            assertFalse(failure.recoverable)
            assertFalse(failure.repaired)
            assertEquals(1, legacyHelper.commandCalls)
            assertEquals(0, bridge.unbindRemoveCalls)
        }

    @Test
    fun `route tracker does not pin access status and clears stale errors when Shizuku returns`() {
        val tracker = ShizukuRouteTracker()
        tracker.onAccessUpdated(ShizukuControlHost.ALLOWED)
        tracker.report("shizuku", ShizukuControlHost.SERVER_STOPPED)
        assertEquals(
            ScreenRouteStatus.Health.READY,
            tracker.probe(ShizukuControlHost.ALLOWED, virtualDisplay = false).health,
        )

        tracker.report("shizuku", ShizukuControlHost.HELPER_TIMEOUT)
        assertEquals(
            ScreenRouteStatus.Health.ERROR,
            tracker.probe(ShizukuControlHost.ALLOWED, virtualDisplay = false).health,
        )

        assertFalse(tracker.onAccessUpdated(ShizukuControlHost.SERVER_STOPPED))
        assertEquals(
            ScreenRouteStatus.Health.SETUP_NEEDED,
            tracker.probe(ShizukuControlHost.SERVER_STOPPED, virtualDisplay = false).health,
        )

        // When Shizuku restarts and becomes ALLOWED again, the previous helper error is cleared.
        assertTrue(tracker.onAccessUpdated(ShizukuControlHost.ALLOWED))
        assertEquals(
            ScreenRouteStatus.Health.READY,
            tracker.probe(ShizukuControlHost.ALLOWED, virtualDisplay = false).health,
        )
    }

    @Test
    fun `mid-command timeout removes wedged helper and marks input uncertain`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = true, granted = true)
            val wedgedHelper =
                FakeDeviceControl(
                    commandHandler = { _, _, _ -> throw ShizukuUnavailableException(ShizukuControlHost.HELPER_TIMEOUT) },
                )
            val freshHelper = FakeDeviceControl()
            val helpers = ArrayDeque(listOf(wedgedHelper, freshHelper))
            val host =
                ShizukuControlHost(
                    bridge = bridge,
                    mainDispatcher = dispatcher,
                    foregroundSurfaceOverride = { true },
                )
            bridge.onBind = { host.onHelperConnected(helpers.removeFirst()) }

            val failure =
                runCatching { host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20))) }.exceptionOrNull()
                    as ShizukuUnavailableException
            assertEquals(ShizukuControlHost.HELPER_TIMEOUT_DURING_INPUT, failure.message)
            assertTrue(failure.inputUncertain)
            assertEquals(1, wedgedHelper.commandCalls)
            assertEquals(1, bridge.unbindRemoveCalls)

            // Subsequent command gets a fresh helper instead of reusing the wedged one.
            host.asTransport().command(ScreenPrimitives.tap(ScreenPoint(10, 20)))
            assertEquals(1, freshHelper.commandCalls)
        }

    @Test
    fun `manual restart fails fast with SERVER_STOPPED when Shizuku is down`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val bridge = FakeShizukuBridge(installed = true, binderAlive = false, granted = false)
            val host = ShizukuControlHost(bridge = bridge, mainDispatcher = dispatcher)

            val failure = runCatching { host.restartHelper() }.exceptionOrNull() as ShizukuUnavailableException
            assertEquals(ShizukuControlHost.SERVER_STOPPED, failure.message)
            assertEquals(0, bridge.unbindCalls)
        }

    @Test
    fun `user service retry and failure encoding policies classify dispatched and semantic failures`() {
        val rejectedTap = ShizukuPrimitives.Failure("touch was not accepted", dispatched = false, recoverable = true)
        assertTrue(shouldReleaseAutomation(rejectedTap))
        assertTrue(canRetryCommandAfterReconnect(rejectedTap))
        val encodedTap = encodeCommandFailure(rejectedTap)
        assertEquals("touch was not accepted", encodedTap["detail"]?.jsonPrimitive?.content)
        assertFalse(encodedTap["dispatched"]!!.jsonPrimitive.boolean)
        assertTrue(encodedTap["recoverable"]!!.jsonPrimitive.boolean)

        val partialGesture = ShizukuPrimitives.Failure("the gesture was only partly delivered", dispatched = true, recoverable = true)
        assertTrue(shouldReleaseAutomation(partialGesture))
        assertFalse(canRetryCommandAfterReconnect(partialGesture))
        val encodedPartial = encodeCommandFailure(partialGesture)
        assertTrue(encodedPartial["dispatched"]!!.jsonPrimitive.boolean)
        assertTrue(encodedPartial["recoverable"]!!.jsonPrimitive.boolean)

        val noField = ShizukuPrimitives.Failure("no text field is focused", dispatched = false, recoverable = false)
        assertFalse(shouldReleaseAutomation(noField))
        assertFalse(canRetryCommandAfterReconnect(noField))
        val encodedNoField = encodeCommandFailure(noField)
        assertFalse(encodedNoField["recoverable"]!!.jsonPrimitive.boolean)

        val disconnected = IllegalStateException("UiAutomation not connected")
        assertTrue(shouldReleaseAutomation(disconnected))
        assertFalse(canRetryCommandAfterReconnect(disconnected))
        val unknown = encodeCommandFailure(disconnected)
        assertEquals("input outcome unknown", unknown["detail"]?.jsonPrimitive?.content)
        assertTrue(unknown["dispatched"]!!.jsonPrimitive.boolean)
        assertFalse(unknown["recoverable"]!!.jsonPrimitive.boolean)

        val missingKey = NoSuchElementException("Key x is missing in the map.")
        assertFalse(shouldReleaseAutomation(missingKey))
        assertFalse(canRetryCommandAfterReconnect(missingKey))
        assertFalse(encodeCommandFailure(missingKey)["recoverable"]!!.jsonPrimitive.boolean)

        val badJson = SerializationException("Unexpected JSON token")
        assertFalse(shouldReleaseAutomation(badJson))
        assertFalse(canRetryCommandAfterReconnect(badJson))
        assertFalse(canRetryCommandAfterReconnect(IllegalArgumentException("Unsupported command")))
    }

    private class AuxiliaryEditor {
        var enabled = true
        var connected = true
        var beforeCommit: () -> Unit = {}
        var confirm = true
        var value = ""
        val committed = mutableListOf<String>()
        val ime =
            MainIme({ enabled }) {
                if (!connected) {
                    null
                } else {
                    ImeField(
                        token = this,
                        owner = "editor",
                        inputType = android.text.InputType.TYPE_CLASS_TEXT,
                        composing = false,
                        read = { _, _ ->
                            if (committed.isEmpty()) beforeCommit()
                            ImeSnapshot(value, value.length, value.length, 0)
                        },
                        commit = {
                            committed += it
                            if (confirm) value += it
                        },
                    )
                }
            }
    }

    private fun TestScope.auxiliaryHost(
        editor: AuxiliaryEditor,
        helper: FakeDeviceControl,
        bridge: FakeShizukuBridge = FakeShizukuBridge(granted = true),
    ): ShizukuControlHost {
        val host =
            ShizukuControlHost(
                bridge,
                mainDispatcher = StandardTestDispatcher(testScheduler),
                clockMillis = { testScheduler.currentTime },
                mainIme = editor.ime,
            )
        bridge.onBind = { host.onHelperConnected(helper) }
        return host
    }

    @Test
    fun mainTransportCommitsOneMixedCommandAndKeepsTapsAndPlainDigitsOnShizuku() =
        runTest {
            val helper = FakeDeviceControl()
            val editor = AuxiliaryEditor()
            val route = auxiliaryHost(editor, helper).asTransport()
            val text = "12345上山打老虎"
            assertTrue(route.command(ScreenPrimitives.inputCommand(text, false)))
            assertTrue((route as RetryAwareTransport).usedAuxiliaryInput)
            assertEquals(listOf(text), editor.committed)
            assertEquals(0, helper.commandCalls)
            assertTrue(route.command(ScreenPrimitives.tap(ScreenPoint(11, 33))))
            assertFalse(route.usedAuxiliaryInput)
            assertTrue(route.command(ScreenPrimitives.inputCommand("12345", false)))
            assertTrue(route.command(ScreenPrimitives.inputCommand("中文", true)))
            editor.enabled = false
            assertTrue(route.command(ScreenPrimitives.inputCommand("中文", false)))
            assertFalse(route.usedAuxiliaryInput)
            assertEquals(4, helper.commandCalls)
            assertEquals(listOf(text), editor.committed)
        }

    @Test
    fun missingConnectionAndUnconfirmedCommitNeverFallThroughToHelperTyping() =
        runTest {
            val helper = FakeDeviceControl()
            val editor = AuxiliaryEditor()
            val route = auxiliaryHost(editor, helper).asTransport()
            val command = ScreenPrimitives.inputCommand("12345上山打老虎", false)
            editor.connected = false
            val refused = runCatching { route.command(command) }.exceptionOrNull() as PortalCommandFailure
            assertFalse(refused.dispatched)
            assertEquals(IME_NOT_READY, refused.detail)
            editor.connected = true
            editor.confirm = false
            val uncertain = runCatching { route.command(command) }.exceptionOrNull() as PortalCommandFailure
            assertTrue(uncertain.dispatched)
            assertEquals(TEXT_WRITE_UNVERIFIED, uncertain.detail)
            assertFalse((route as RetryAwareTransport).lastCommandRetried)
            assertEquals(listOf("12345上山打老虎"), editor.committed)
            assertEquals(0, helper.commandCalls)
        }

    @Test
    fun losingAuthorizationOrFrameDuringImePreflightDiscardsDraft() =
        runTest {
            for (case in 0..4) {
                val helper = FakeDeviceControl()
                val bridge = FakeShizukuBridge(granted = true)
                val editor = AuxiliaryEditor()
                val route = auxiliaryHost(editor, helper, bridge).asTransport()
                var active = true
                editor.beforeCommit = {
                    when (case) {
                        0 -> active = false
                        1 -> bridge.granted = false
                        2 -> bridge.binderAlive = false
                        3 -> helper.imeWindow = "8:editor"
                        4 -> bridge.deliverBinderDead()
                    }
                }
                val failure =
                    runCatching {
                        route.command(ScreenPrimitives.inputCommand("123中文", false)) { active }
                    }.exceptionOrNull() as PortalCommandFailure
                assertFalse(failure.dispatched)
                assertFalse(failure.recoverable)
                assertTrue(editor.committed.isEmpty())
                assertEquals(0, helper.commandCalls)
            }
        }

    @Test
    fun rawCommandAndVirtualSessionCannotInvokeTheMainEditor() =
        runTest {
            val helper = FakeDeviceControl()
            val editor = AuxiliaryEditor()
            val host = auxiliaryHost(editor, helper)
            val command = ScreenPrimitives.inputCommand("12345上山打老虎", false)
            host.command(command.method, command.params)
            assertEquals(1, helper.commandCalls)
            val display = host.VirtualControl(56L)
            val opening = async { display.open() }
            runCurrent()
            display.onAppsReady(7)
            opening.await()
            try {
                assertTrue(display.command(command))
                assertEquals(listOf("global", "keyboard/input"), helper.virtualCommands)
                assertTrue(editor.committed.isEmpty())
            } finally {
                display.close()
            }
        }

    private class FakeShizukuBridge(
        var installed: Boolean = true,
        var binderAlive: Boolean = true,
        var granted: Boolean = false,
        var preV11: Boolean = false,
        var stickyBinderReceived: Boolean = false,
    ) : ShizukuBridge {
        var permissionRequests = 0
        var bindCalls = 0
        var unbindCalls = 0
        var unbindRemoveCalls = 0
        var onBind: (() -> Unit)? = null
        var onAlive: (() -> Unit)? = null
        var onUnbind: ((Boolean) -> Unit)? = null

        private var permissionResultCallback: ((Int, Boolean) -> Unit)? = null
        private var binderDeadCallback: (() -> Unit)? = null
        private var binderReceivedCallback: (() -> Unit)? = null

        override fun addListeners(
            onPermissionResult: (requestCode: Int, granted: Boolean) -> Unit,
            onBinderDead: () -> Unit,
            onBinderReceived: () -> Unit,
        ) {
            permissionResultCallback = onPermissionResult
            binderDeadCallback = onBinderDead
            binderReceivedCallback = onBinderReceived
            if (stickyBinderReceived) {
                onBinderReceived()
            }
        }

        override fun isInstalled(): Boolean = installed

        override fun openApp(): Boolean = installed

        override fun isPreV11(): Boolean = preV11

        override fun pingBinder(): Boolean = binderAlive

        override fun permissionGranted(): Boolean = granted

        override fun requestPermission(requestCode: Int) {
            permissionRequests++
        }

        override fun bindUserService(connection: ServiceConnection) {
            bindCalls++
            onBind?.invoke()
        }

        override fun unbindUserService(
            connection: ServiceConnection,
            remove: Boolean,
        ) {
            unbindCalls++
            if (remove) unbindRemoveCalls++
            onUnbind?.invoke(remove)
        }

        override fun isServiceAlive(service: IDeviceControl): Boolean {
            onAlive?.invoke()
            return true
        }

        fun deliverPermissionResult(
            requestCode: Int,
            granted: Boolean,
        ) {
            permissionResultCallback?.invoke(requestCode, granted)
        }

        fun deliverBinderDead() {
            binderDeadCallback?.invoke()
        }

        fun deliverBinderReceived() {
            binderReceivedCallback?.invoke()
        }
    }

    private class FakeDeviceControl(
        var commandHandler: (String?, String?, Long) -> String = { _, _, _ -> """{"ok":true}""" },
        var videoFrameHandler: (IntArray?, Long) -> Bitmap? = { _, _ -> null },
    ) : IDeviceControl {
        var openedVirtualDisplay: Triple<Int, Int, Int>? = null
        var closeVirtualDisplayCalls = 0
        var commandCalls = 0
        var videoFrameCalls = 0
        val virtualCommands = mutableListOf<String>()
        var lastParams: String? = null
        val leases = mutableListOf<Long>()

        override fun asBinder(): IBinder? = null

        override fun destroy() = Unit

        var imeWindow = "5:editor"

        override fun mainInputWindow(timeoutMillis: Long): String = imeWindow

        override fun command(
            method: String?,
            params: String?,
            timeoutMillis: Long,
        ): String {
            commandCalls++
            return commandHandler(method, params, timeoutMillis)
        }

        override fun videoFrame(
            screenSize: IntArray?,
            timeoutMillis: Long,
        ): Bitmap? {
            videoFrameCalls++
            return videoFrameHandler(screenSize, timeoutMillis)
        }

        override fun openVirtualDisplay(
            leaseId: Long,
            width: Int,
            height: Int,
            densityDpi: Int,
            allowSharedWake: Boolean,
            timeoutMillis: Long,
        ): Int {
            leases += leaseId
            openedVirtualDisplay = Triple(width, height, densityDpi)
            return 7
        }

        override fun closeVirtualDisplay(leaseId: Long) {
            leases += leaseId
            closeVirtualDisplayCalls++
        }

        override fun virtualCommand(
            leaseId: Long,
            method: String?,
            params: String?,
            timeoutMillis: Long,
        ): String {
            leases += leaseId
            if (method != null) virtualCommands += method
            lastParams = params
            return commandHandler(method, params, timeoutMillis)
        }

        override fun virtualVideoFrame(
            leaseId: Long,
            screenSize: IntArray?,
            metadata: LongArray?,
            refreshAfterSequence: Long,
            timeoutMillis: Long,
        ): Bitmap? = null
    }
}
