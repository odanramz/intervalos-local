package com.example.boxingtimer

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.app.NotificationManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.boxingtimer.session.BrandFrame
import kotlinx.coroutines.delay
import com.example.boxingtimer.service.TrainingService
import com.example.boxingtimer.service.TrainingServiceLauncher
import com.example.boxingtimer.session.trainingNotice
import com.example.boxingtimer.ui.training.*
import com.example.boxingtimer.ui.routines.*
import com.example.boxingtimer.ui.sounds.*

class ExperimentalActivity : ComponentActivity() {
    private val runtime get() = (application as BoxingTimerApplication).sessions
    private var notificationsAllowed by mutableStateOf(false)
    private var brandEligible by mutableStateOf(false)
    private val branding get() = (application as BoxingTimerApplication).branding
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { refreshNotificationPermission() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        brandEligible=(application as BoxingTimerApplication).claimBranding(
            intent.action==Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER),
            savedInstanceState!=null, intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0)
        if(Build.VERSION.SDK_INT>=31) splashScreen.setOnExitAnimationListener { it.remove() }
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.rgb(16,18,20)),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.rgb(16,18,20)))
        val provider=ViewModelProvider(this,object:ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T:ViewModel> create(modelClass:Class<T>):T = when(modelClass) {
                TrainingViewModel::class.java -> TrainingViewModel(runtime)
                RoutinesViewModel::class.java -> RoutinesViewModel(runtime)
                SoundsViewModel::class.java -> SoundsViewModel(runtime)
                else -> error("Modelo desconocido")
            } as T
        })
        val model=provider[TrainingViewModel::class.java]
        val routines=provider[RoutinesViewModel::class.java]
        val sounds=provider[SoundsViewModel::class.java]
        setContent {
            val ui by routines.presenter.state.collectAsStateWithLifecycle()
            val soundSettings by sounds.presenter.state.collectAsStateWithLifecycle()
            val state by model.session.collectAsStateWithLifecycle()
            val busy by model.busy.collectAsStateWithLifecycle()
            val attached by model.serviceAttachment.collectAsStateWithLifecycle()
            val message by model.serviceMessage.collectAsStateWithLifecycle()
            var deadlinePassed by remember { mutableStateOf(false) }
            LaunchedEffect(brandEligible) {
                if(brandEligible) delay(branding.remaining(android.os.SystemClock.uptimeMillis()))
                deadlinePassed=true
            }
            val frame=branding.frame(brandEligible && !deadlinePassed,android.os.SystemClock.uptimeMillis(),state,attached)
            DisposableEffect(frame) {
                if(frame!=BrandFrame.CONTENT) enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.BLACK),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.BLACK))
                onDispose {
                    enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.rgb(16,18,20)),navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.rgb(16,18,20)))
                }
            }
            if(frame!=BrandFrame.CONTENT) {
                BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(),contentAlignment=Alignment.Center) {
                    if(frame==BrandFrame.LOGO) Image(painterResource(R.drawable.interval_mark),
                        contentDescription="Intervalos · Local",contentScale=ContentScale.Fit,
                        modifier=Modifier.size(minOf(maxWidth,maxHeight)*0.52f).padding(8.dp))
                }
            } else {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xFF62D995),onPrimary=Color(0xFF101214),background=Color(0xFF101214),surface=Color(0xFF101214))) {
                Scaffold(containerColor=Color(0xFF101214),bottomBar={
                    NavigationBar(containerColor=Color(0xFF101214)) {
                        listOf("training" to "Entrenamiento","routines" to "Rutinas","sounds" to "Sonidos").forEach { (page,label) ->
                            NavigationBarItem(selected=ui.page==page,onClick={routines.presenter.page(page)},icon={},label={Text(label)},enabled=!ui.busy && !soundSettings.busy)
                        }
                    }
                }) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        if(ui.page=="routines") RoutinesScreen(ui,state,routines)
                        else if(ui.page=="sounds") SoundsScreen(sounds,state,attached)
                        else TrainingScreen(state,busy || ui.busy,listOfNotNull(message,ui.trainingNotice(state)).distinct().joinToString("\n").ifEmpty { null },
                            onCommand={command -> model.control(command) { TrainingServiceLauncher.send(this@ExperimentalActivity,it) }},
                            notificationsAllowed=notificationsAllowed,serviceAttached=attached,
                            appliedCopy=!ui.loading && ui.error==null && state.routine!=null && ui.routines.none {it.reference.id==state.routine?.id},
                            onNotifications={
                                if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                else startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE,packageName))
                            })
                    }
                }
            }
            }
        }
    }
    override fun onResume() { super.onResume();notificationsAllowed=getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    override fun onStop() { brandEligible=false; branding.cancel(); super.onStop() }
    override fun onNewIntent(intent:Intent) { super.onNewIntent(intent); brandEligible=false; branding.cancel() }
    private fun refreshNotificationPermission() {
        notificationsAllowed=getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        runtime.reportService(if(notificationsAllowed) "Notificaciones permitidas." else "Notificaciones no permitidas. Puedes habilitarlas en los ajustes de Android.")
        if(runtime.serviceAttached) runCatching { startService(Intent(this,TrainingService::class.java).setAction(TrainingService.ACTION_REFRESH)) }
    }
}
