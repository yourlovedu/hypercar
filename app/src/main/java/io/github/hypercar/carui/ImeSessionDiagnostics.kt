package io.github.hypercar.carui

import android.hardware.display.DisplayManager
import io.github.hypercar.session.HyperCarRepo
import io.github.hypercar.shizuku.ShizukuTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Read-only record of keyboard use on the car display and its state around disconnect. */
internal object ImeSessionDiagnostics {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var used = false
    @Volatile private var ime = "unknown"
    @Volatile private var lastDisplay = -1
    @Volatile private var lastDpi = -1

    private val imeField = Regex("""\bcurrentIme=(\S+)""")
    private val keyboardField = Regex("""\bkeyboardDisplay=([\d,]+)""")
    private val density = Regex("""\b(\d{2,4})dpi\b""")
    private val displayField = Regex("""\bmDisplayId=(\d+)\b""")
    private val header = Regex("""(?m)^[ \t]*Window #\d+ Window\{""")
    private val imeType = Regex("""\bty=(INPUT_METHOD|2011)\b""")

    private val DUMP = """
        echo '#IMMS'
        dumpsys -t 2 input_method | grep -E '^[[:space:]]*(mCurClient|mCurId|mCurImeId|mCurMethodId|mSelectedImeId|mShowRequested|mInputShown|mCurTokenDisplayId|mDisplayIdToShowIme|mCurDisplayId|mSelectedDisplayId)='
        echo '#WINDOWS'
        dumpsys -t 2 window windows | grep -E 'Window #[0-9]+ Window\{|mDisplayId=|ty=(INPUT_METHOD|2011)|isVisible=|mFullConfiguration='
    """.trimIndent()

    fun observe(mapDisplay: Int, snapshot: MapImeSnapshot) {
        imeField.find(snapshot.summary)?.groupValues?.get(1)?.takeIf { it != "unknown" && it != "none" }?.let { ime = it }
        val shownOn = keyboardField.find(snapshot.summary)?.groupValues?.get(1)?.split(',').orEmpty()
        if (mapDisplay > 0 && mapDisplay.toString() in shownOn) {
            used = true
            lastDisplay = mapDisplay
            lastDpi = dpi(mapDisplay)
        }
    }

    private fun dpi(display: Int): Int = runCatching {
        val context = HyperCarRepo.clusterContext ?: return -1
        val target = context.getSystemService(DisplayManager::class.java)?.getDisplay(display) ?: return -1
        context.createDisplayContext(target).resources.configuration.densityDpi
    }.getOrDefault(-1)

    /** Only identifiers, display numbers and densities leave the raw dump. */
    fun describe(display: Int, dump: String): String {
        val snapshot = MapImeSnapshot.parse(display, dump)
        val windows = header.split(dump.substringAfter("#WINDOWS", "")).drop(1)
            .filter { imeType.containsMatchIn(it) || it.lineSequence().first().endsWith(" InputMethod}:") }
            .take(4).joinToString(",") { window ->
                val id = displayField.find(window)?.groupValues?.get(1) ?: "?"
                val dpi = density.find(window)?.groupValues?.get(1) ?: "?"
                "$id@${dpi}dpi"
            }
        return "${snapshot.summary} imeWindows=${windows.ifEmpty { "none" }}"
    }

    private suspend fun sample(phase: String, display: Int, reason: String) {
        val dump = withContext(Dispatchers.IO) {
            withTimeoutOrNull(5_000) { ShizukuTools.exec(DUMP, timeoutMs = 4_500) { true } }
        }
        val state = if (dump == null || dump.out.isBlank()) "dump=unavailable" else describe(display, dump.out)
        HyperCarRepo.log("IME-SESSION: phase=$phase reason=$reason usedOnCar=$used ime=$ime " +
            "usedDisplay=$lastDisplay usedDpi=$lastDpi mapDisplay=$display mapDpi=${dpi(display)} phoneDpi=${dpi(0)} $state")
    }

    suspend fun beforeDisconnect(display: Int, reason: String) {
        if (display <= 0 || !HyperCarRepo.logRecording) return
        runCatching { withTimeoutOrNull(1_500) { sample("before", display, reason) } }
        scope.launch {
            delay(3_000)
            runCatching { sample("after3s", display, reason) }
            used = false
            lastDisplay = -1
            lastDpi = -1
        }
    }
}
