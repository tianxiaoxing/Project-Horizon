package org.projecthorizon.sx

import android.hardware.input.InputManager
import android.view.InputDevice
import android.view.MotionEvent
import com.droiddeck.launcher.input.PadBridgeRoutingTest
import com.nx.android.input.PadAxes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.projecthorizon.library.PresentationCorrection
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.InputDeviceBuilder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE, shadows = [PadBridgeRoutingTest.RegisteredMotionEvent::class])
class SxPadAxesTest {
    @Test fun y700TouchBuffersTrackPointerIdReordering() {
        val points = SxPlayActivity.TouchPoints(2)
        val ids = points.ids
        for (order in listOf(intArrayOf(2, 5), intArrayOf(5, 2))) {
            val event = MotionEvent.obtain(0L, 1L, MotionEvent.ACTION_MOVE, 2,
                Array(2) { i -> MotionEvent.PointerProperties().apply { id = order[i] } },
                Array(2) { i -> MotionEvent.PointerCoords().apply { x = order[i] * 6f; y = order[i] * 3f } },
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                points.read(event)
                assertSame(ids, points.ids)
                assertArrayEquals(order, points.ids)
                assertArrayEquals(FloatArray(2) { order[it] * 6f }, points.x, 0f)
                assertArrayEquals(FloatArray(2) { order[it] * 3f }, points.y, 0f)
                for (mode in PresentationCorrection.values()) {
                    points.read(event, mode, 1280, 720)
                    assertSame(ids, points.ids)
                    assertArrayEquals(order, points.ids)
                    assertArrayEquals(FloatArray(2) { if (mode.flipX) 1280 - order[it] * 6f else order[it] * 6f }, points.x, 0f)
                    assertArrayEquals(FloatArray(2) { if (mode.flipY) 720 - order[it] * 3f else order[it] * 3f }, points.y, 0f)
                }
            } finally { event.recycle() }
        }
    }

    @Test fun shiftedSticksReachTheNativeSlotsAndReleaseAtRest() {
        val pairs = listOf(MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ, MotionEvent.AXIS_RX to MotionEvent.AXIS_RY)
        for ((index, pair) in pairs.withIndex()) {
            val (rightX, rightY) = pair
            val device = device(710 + index, 0x057e, 0x2009, rightX, rightY)
            val rest = floatArrayOf(-0.5f, 0.5f, -0.5f, 0.5f)
            assertArrayEquals(FloatArray(4), motion(device, pair, rest).copyOf(4), 0.001f)
            val moved = motion(device, pair, floatArrayOf(-1f, 0f, 0f, 1f))
            assertArrayEquals(floatArrayOf(-1f, -1f, 1f, 1f), moved.copyOf(4), 0.001f)
            assertEquals(0.25f, moved[4], 0.001f)
            assertEquals(-1f, moved[7], 0.001f)
            assertArrayEquals(FloatArray(4), motion(device, pair, rest).copyOf(4), 0.001f)
        }
    }

    @Test fun theSameAxisSamplesKeepTheirValuesForAnotherController() {
        val pair = MotionEvent.AXIS_Z to MotionEvent.AXIS_RZ
        val device = device(712, 0x045e, 0x0b13, pair.first, pair.second)
        val samples = floatArrayOf(-0.5f, 0.5f, -0.5f, 0.5f)
        assertArrayEquals(samples, motion(device, pair, samples).copyOf(4), 0.001f)
    }

    private fun motion(device: InputDevice, right: Pair<Int, Int>, samples: FloatArray): FloatArray {
        val coords = MotionEvent.PointerCoords().apply {
            setAxisValue(MotionEvent.AXIS_X, samples[0])
            setAxisValue(MotionEvent.AXIS_Y, samples[1])
            setAxisValue(right.first, samples[2])
            setAxisValue(right.second, samples[3])
            setAxisValue(MotionEvent.AXIS_LTRIGGER, 0.25f)
            setAxisValue(MotionEvent.AXIS_HAT_Y, -1f)
        }
        val event = MotionEvent.obtain(0L, 0L, MotionEvent.ACTION_MOVE, 1,
            arrayOf(MotionEvent.PointerProperties().apply { id = 0 }), arrayOf(coords),
            0, 0, 1f, 1f, device.id, 0, InputDevice.SOURCE_JOYSTICK, 0)
        return try {
            assertSame(device, event.device)
            val expected = PadAxes.read(event)
            val reused = FloatArray(PadAxes.COUNT) { Float.NaN }
            assertSame(reused, PadAxes.read(event, reused))
            assertArrayEquals(expected, reused, 0f)
            reused
        } finally {
            event.recycle()
        }
    }

    private fun device(id: Int, vendor: Int, product: Int, rightX: Int, rightY: Int): InputDevice {
        val builder = InputDeviceBuilder.newBuilder().setId(id).setName("Switch player test controller")
            .setDescriptor("sx-pad-$id").setExternal(true)
            .setSources(InputDevice.SOURCE_GAMEPAD or InputDevice.SOURCE_JOYSTICK)
            .setVendorId(vendor).setProductId(product)
        for (axis in listOf(MotionEvent.AXIS_X, MotionEvent.AXIS_Y, rightX, rightY)) {
            builder.addMotionRange(axis, InputDevice.SOURCE_JOYSTICK, -1f, 1f, 0f, 0f, 0f)
        }
        return builder.build().also { device ->
            shadowOf(RuntimeEnvironment.getApplication().getSystemService(InputManager::class.java)).addInputDevice(device)
        }
    }
}
