package com.abapp.dualcast

import java.io.DataOutputStream

/** One message on its way to a receiver (or to this phone's own overlay). */
class Packet(val type: Int, val pts: Long, val data: ByteArray)

/**
 * Wire protocol (TCP, mostly sender -> receiver; a receiver only sends VIEW_REQ). Every message:
 *   [type: 1 byte][pts: 8 bytes, microseconds][length: 4 bytes][payload: length bytes]
 */
object Protocol {
    const val PORT = 7777

    /** Member name of "this phone" in the list of screens that share a picture. */
    const val LOCAL = "@local"

    const val INFO = 0    // payload (40 bytes): int width, height, index, count, col, row, cols, rows, rot, flags
    //   flags: bit 0 = the receiver must not rotate (always 1 since 1.0.3)
    //   index/count = number of this screen (reading order)
    //   col,row / cols,rows = its cell in the grid of screens and the grid size
    //   rot = degrees (0/90/180/270, clockwise) the picture is turned on this screen
    const val CONFIG = 1  // payload: H.264 SPS/PPS
    const val KEY = 2     // payload: H.264 key frame
    const val DELTA = 3   // payload: H.264 delta frame
    const val AUDIO = 4   // payload: raw PCM 16-bit stereo, 48 kHz
    const val VIEW = 5    // sender -> screen, payload (20 bytes): int fill, int rot, float zoom, float panX, float panY
    //   how the picture looks; the SAME on every screen
    const val VIEW_REQ = 6 // screen -> sender, same payload: "please change the view"; the sender sends VIEW to all

    const val LOCK = 7    // no longer sent (since 1.0.3 receivers are always locked); old messages are ignored

    const val GEO = 8     // sender -> screen, payload (24 bytes): float wallW, wallH, x, y, w, h (millimetres)
    //   this screen's rectangle inside the wall; the screens may have different sizes / orientations
    const val SCREEN = 9  // screen -> sender, payload (16 bytes): int width, height (pixels of the viewer), float xdpi, ydpi
    //   sent when the viewer opens and whenever its size changes (rotation)
    const val IDENT = 10  // sender -> screen, no payload: flash this screen's number

    const val ORIENT = 11     // sender -> screen, payload (4 bytes): int Orient.* (0 free, 1 portrait, 2 landscape)
    //   turn this screen to portrait / landscape (every screen gets it, the sender turns itself as well)
    const val ORIENT_REQ = 12 // screen -> sender, same payload: "please turn everybody"; the sender sends ORIENT to all

    const val WALL = 13       // sender -> screen, payload: int pick, cols, rows, n, then n x (int col, int row, int you)
    //   the wall as it is now. pick = 1: a screen that just joined shows "where is this screen?"; 2: refresh it if open
    const val PLACE_REQ = 14  // screen -> sender, payload (8 bytes): int col, int row = "put me in this cell" (swaps with whoever is there)

    const val PING = 15       // screen -> sender, payload (8 bytes): long t0 = this phone's clock (microseconds)
    const val PONG = 16       // sender -> screen, payload (16 bytes): long t0 (echo), long the sender's clock at that moment
    //   together they tell every screen how far its clock is from the sender's clock
    const val SYNC_CFG = 17   // sender -> screen, payload (4 bytes): int delay in milliseconds (0 = off)
    //   every screen shows a frame exactly this long after the sender made it, so all screens show the SAME frame at the SAME moment.
    //   The "pts" of video and audio packets is now the sender's System.nanoTime() / 1000 at the moment it was made.

    const val HOLD = 18       // sender -> screen, payload (4 bytes): int 0 = the app is shown, 1 = out of sight, 2 = only a small floating window, 3 = a playing video stopped changing
    //   the screens show a message over the black picture while it is not 0

    const val TUNE = 19       // sender -> screen, payload (20 bytes): int screenBright (-1 = leave alone, else 1..100 %), int bright, contrast, sat, warm
    //   the same brightness on every screen, and this screen's own colour correction (see Tune)

    const val AUDIO_RATE = 48_000
    const val AUDIO_CHUNK = 3_840 // 20 ms of 48 kHz stereo 16-bit

    fun write(out: DataOutputStream, type: Int, pts: Long, payload: ByteArray) {
        out.writeByte(type)
        out.writeLong(pts)
        out.writeInt(payload.size)
        out.write(payload)
    }
}