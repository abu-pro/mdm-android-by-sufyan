package com.sufyan.mdmbridge

import android.content.Context

/**
 * JNI declarations for libmdm_bridge.so (Rust bridge over mdm-engine).
 * The class name and package MUST stay exactly as-is: the exported JNI
 * symbols in the native library are mangled for com.sufyan.mdmbridge.NativeBridge.
 *
 * Threading contract (from the bridge):
 *  - nativeWait and nativeProbe block on network I/O — background threads only.
 *  - nativeStart/nativeResume/nativeCancel/nativeSetSpeedLimit/nativeSnapshot are quick.
 * Errors are values: 0 / false / {"ok":false,...} plus nativeLastError().
 */
object NativeBridge {
    init {
        System.loadLibrary("mdm_bridge")
    }

    /** Start (or continue) a download. Returns an id > 0, or 0 on error. */
    external fun nativeStart(url: String, destPath: String, headersJson: String): Long

    /**
     * Like [nativeStart], with the engine options chosen up front:
     * [connections] = max simultaneous connections (<= 0 = engine default 8;
     * the engine clamps to 1..=128) and [speedLimitBytesPerSec] (<= 0 =
     * unlimited). Both are remembered across pause/resume.
     */
    external fun nativeStartWithOptions(
        url: String,
        destPath: String,
        headersJson: String,
        connections: Int,
        speedLimitBytesPerSec: Long
    ): Long

    /**
     * Start (or re-register and resume) a torrent via mdm-torrent.
     * [source] is a magnet link or a real path to a .torrent file inside
     * app storage; [destDir] is the folder downloads land in. Returns an
     * id > 0, or 0 on error. BLOCKS — a magnet's metadata comes from the
     * swarm and can take up to ~2 minutes; background thread only.
     */
    external fun nativeTorrentStart(source: String, destDir: String): Long

    /** Torrent progress/state as JSON (name, sizes, speeds, peers). */
    external fun nativeTorrentSnapshot(id: Long): String

    /** Pause a torrent (a real pause in the session; data is kept). */
    external fun nativeTorrentCancel(id: Long): Boolean

    /** Resume a paused torrent. */
    external fun nativeTorrentResume(id: Long): Boolean

    /** Human-readable description of the most recent bridge error. */
    external fun nativeLastError(): String

    /** Progress/state snapshot as JSON for the given download id. */
    external fun nativeSnapshot(id: Long): String

    /** Pause/stop: closes connections and writes resume state to disk. */
    external fun nativeCancel(id: Long): Boolean

    /** Resume a stopped download from its on-disk state. */
    external fun nativeResume(id: Long): Boolean

    /** Per-download speed limit in bytes/sec; <= 0 means unlimited. */
    external fun nativeSetSpeedLimit(id: Long, bytesPerSec: Long): Boolean

    /** Blocks until the download finishes; returns the outcome as JSON. */
    external fun nativeWait(id: Long): String

    /** Probes a URL; returns JSON with finalUrl / size / fileName when ok. */
    external fun nativeProbe(url: String, headersJson: String): String

    /** Hands the application Context to rustls-platform-verifier. Call once at startup. */
    external fun nativeInitTls(context: Context): Boolean
}
