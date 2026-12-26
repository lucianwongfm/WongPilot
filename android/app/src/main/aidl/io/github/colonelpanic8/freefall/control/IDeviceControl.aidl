package io.github.colonelpanic8.freefall.control;
import android.graphics.Bitmap;

/**
 * Fixed input primitives and scaled screen capture executed by a Shizuku user service
 * running as shell (UID 2000). Never accepts arbitrary shell commands.
 */
interface IDeviceControl {
    void destroy() = 16777114;
    /** One Portal-shaped primitive command; returns {"ok":..., "detail":...}. */
    String command(String method, String params, long timeoutMillis) = 1;
    /** Scaled screen pixels plus the unscaled physical dimensions of that same capture. */
    Bitmap videoFrame(out int[] screenSize, long timeoutMillis) = 2;
    /** Open an offscreen virtual display (returns displayId > 0 or throws). */
    int openVirtualDisplay(long leaseId, int width, int height, int densityDpi, boolean allowSharedWake, long timeoutMillis) = 3;
    /** Retire this lease, including an open that has not completed yet. */
    void closeVirtualDisplay(long leaseId) = 4;
    /** One Portal-shaped primitive command targeted at the active virtual display. */
    String virtualCommand(long leaseId, String method, String params, long timeoutMillis) = 5;
    /** Frame metadata contains the producer sequence and timestamp, then the last input barrier. */
    // Transaction 6 was the old frame API. A stale helper must not interpret the extra argument as a timeout.
    Bitmap virtualVideoFrame(long leaseId, out int[] screenSize, out long[] metadata, long refreshAfterSequence, long timeoutMillis) = 7;
    /** Read-only main-screen window identity for the app-process auxiliary IME. */
    String mainInputWindow(long timeoutMillis) = 8;
}
