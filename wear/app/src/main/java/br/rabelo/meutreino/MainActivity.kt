package br.rabelo.meutreino

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.wear.ambient.AmbientLifecycleObserver

class MainActivity : ComponentActivity() {
    private val vm: WorkoutVm by viewModels()
    private val ambient = mutableStateOf(false)

    private val ambientCallback = object : AmbientLifecycleObserver.AmbientLifecycleCallback {
        override fun onEnterAmbient(ambientDetails: AmbientLifecycleObserver.AmbientDetails) { ambient.value = true }
        override fun onExitAmbient() { ambient.value = false; vm.onResume() }
        override fun onUpdateAmbient() { vm.onResume() }
    }

    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        maybeStartService()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycle.addObserver(AmbientLifecycleObserver(this, ambientCallback))
        Timers.ensureChannels(this)
        handleSetup(intent)
        setContent {
            BackHandler(enabled = vm.screen != Screen.Home) {
                vm.screen = when (vm.screen) {
                    Screen.Menu -> Screen.Workout
                    else -> Screen.Home
                }
            }
            App(vm, ambient.value) { ti -> startWorkout(ti) }
        }
        if (vm.active != null) maybeStartService()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleSetup(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onResume()
    }

    /** Configuração pelo computador: adb shell am start -n br.rabelo.meutreino/.MainActivity --es url "…" */
    private fun handleSetup(i: Intent?) {
        val url = i?.getStringExtra("url") ?: return
        if (url.startsWith("https://script.google.com/") || url.startsWith("http://10.0.2.2:")) {
            vm.setUrl(url)
            Toast.makeText(this, "Endereço configurado ✓", Toast.LENGTH_LONG).show()
        }
    }

    private fun startWorkout(ti: Int) {
        vm.start(ti)
        val need = buildList {
            add(Manifest.permission.BODY_SENSORS)
            if (Build.VERSION.SDK_INT >= 36) add("android.permission.health.READ_HEART_RATE")
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) maybeStartService() else askPerms.launch(need.toTypedArray())
    }

    private fun hasHr(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.BODY_SENSORS) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 36 && ContextCompat.checkSelfPermission(this, "android.permission.health.READ_HEART_RATE") == PackageManager.PERMISSION_GRANTED)

    private fun maybeStartService() {
        if (vm.active != null && hasHr()) WorkoutService.start(this)
    }
}
