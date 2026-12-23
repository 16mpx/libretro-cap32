package dev.cpchobby.emulator

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock

/**
 * Starts the last used machine, and the next one whenever that is asked for. The emulator
 * itself runs in [EmulatorActivity], whose process has to end between two machines.
 */
class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("launch", MODE_PRIVATE) }
    private var startedAt = 0L
    private var hadGame = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(Color.BLACK)
        // A recreated activity still gets the result of the machine it had started
        if (savedInstanceState == null) launch(Intent())
        else hadGame = savedInstanceState.getBoolean("game")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("game", hadGame)
    }

    /** Starts a machine once the process of the previous one is gone. */
    private fun launch(extras: Intent, triesLeft: Int = 60) {
        val busy = getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
            .any { it.processName.endsWith(":emu") }
        if (busy && triesLeft > 0) {
            window.decorView.postDelayed({ launch(extras, triesLeft - 1) }, 50)
            return
        }
        val name = extras.getStringExtra(EmulatorActivity.MACHINE) ?: prefs.getString(MACHINE, null)
        val machine = Machine.entries.find { it.name == name } ?: Machine.CPC6128
        // A cartridge only borrows the Plus
        if (!extras.getBooleanExtra(EmulatorActivity.BORROWED, false)) prefs.edit().putString(MACHINE, machine.name).apply()
        startedAt = SystemClock.elapsedRealtime()
        hadGame = extras.hasExtra(EmulatorActivity.IMAGES)
        startActivityForResult(Intent(this, EmulatorActivity::class.java).putExtras(extras)
            .putExtra(EmulatorActivity.MACHINE, machine.name), RUN)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != RUN) return
        when {
            resultCode == RESULT_OK && data != null -> launch(data)
            resultCode == EmulatorActivity.QUIT -> finish()
            // The machine stopped by itself: go back to its start screen without the game,
            // and if that is what failed, without the changed settings
            hadGame -> launch(Intent().putExtra(EmulatorActivity.PROBLEM, true))
            SystemClock.elapsedRealtime() - startedAt < 15_000 && !prefs.getBoolean(SAFE, false) -> {
                prefs.edit().putBoolean(SAFE, true).apply()
                launch(Intent().putExtra(EmulatorActivity.PROBLEM, true).putExtra(EmulatorActivity.SAFE, true))
                return
            }
            else -> finish()
        }
        prefs.edit().putBoolean(SAFE, false).apply()
    }

    private companion object {
        const val RUN = 1
        const val MACHINE = "machine"
        const val SAFE = "safe"
    }
}
