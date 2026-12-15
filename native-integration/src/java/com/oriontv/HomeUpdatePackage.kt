package com.oriontv

import com.example.appupdater.AppUpdater
import com.facebook.react.ReactPackage
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.NativeModule
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.uimanager.ViewManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class HomeUpdatePackage : ReactPackage {
    override fun createNativeModules(context: ReactApplicationContext): List<NativeModule> =
        listOf(OrionAppUpdate(context))

    override fun createViewManagers(context: ReactApplicationContext): List<ViewManager<*, *>> = emptyList()
}

private class OrionAppUpdate(private val context: ReactApplicationContext) :
    ReactContextBaseJavaModule(context), LifecycleEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun getName() = "OrionAppUpdate"

    override fun initialize() {
        super.initialize()
        context.addLifecycleEventListener(this)
        scope.launch(Dispatchers.IO) { AppUpdater.cleanupInstalled(context) }
    }

    @ReactMethod
    fun check() {
        scope.launch { prompt(interactive = true) }
    }

    @ReactMethod
    fun refreshPersonalContent() {
        HomeContentService.invalidatePersonal()
    }

    override fun onHostResume() = prompt(interactive = false)
    override fun onHostPause() = Unit
    override fun onHostDestroy() = Unit

    private fun prompt(interactive: Boolean) {
        val activity = context.currentActivity ?: return
        if (!activity.isFinishing && !activity.isDestroyed) {
            AppUpdater.checkAndPrompt(activity, scope, "earthpanda/oriontv-custom", interactive)
        }
    }

    override fun invalidate() {
        context.removeLifecycleEventListener(this)
        scope.cancel()
        super.invalidate()
    }
}
