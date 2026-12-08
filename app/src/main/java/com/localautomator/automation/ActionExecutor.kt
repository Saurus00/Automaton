package com.localautomator.automation

import android.content.Context
import android.content.Intent
import com.localautomator.model.AutomationAction

/**
 * Executes structured [AutomationAction] commands on the Android device.
 */
class ActionExecutor(private val context: Context) {

    fun execute(action: AutomationAction): Pair<Boolean, String> {
        val service = AutomationAccessibilityService.instance

        return when (action) {
            is AutomationAction.OpenApp -> openAppByName(action.appName)
            is AutomationAction.TapText -> {
                if (service == null) return false to "Accessibility service not enabled."
                val ok = service.tapByText(action.text)
                ok to if (ok) "Tapped '${action.text}'" else "Could not find '${action.text}'"
            }
            is AutomationAction.TypeText -> {
                if (service == null) return false to "Accessibility service not enabled."
                val ok = service.typeText(action.text)
                ok to if (ok) "Typed '${action.text}'" else "No editable field found"
            }
            is AutomationAction.Scroll -> {
                if (service == null) return false to "Accessibility service not enabled."
                val down = !action.direction.equals("up", ignoreCase = true)
                val ok = service.scroll(down)
                ok to if (ok) "Scrolled ${action.direction}" else "No scrollable view found"
            }
            AutomationAction.PressBack -> {
                if (service == null) return false to "Accessibility service not enabled."
                val ok = service.pressBack()
                ok to if (ok) "Pressed Back" else "Back action failed"
            }
            AutomationAction.PressHome -> {
                if (service == null) return false to "Accessibility service not enabled."
                val ok = service.pressHome()
                ok to if (ok) "Pressed Home" else "Home action failed"
            }
            is AutomationAction.Done -> true to action.message
            is AutomationAction.Error -> false to action.reason
        }
    }

    private fun openAppByName(appName: String): Pair<Boolean, String> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull {
            val label = it.loadLabel(pm).toString()
            label.contains(appName.trim(), ignoreCase = true)
        } ?: return false to "App '$appName' not found"

        val launchIntent = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            ?: return false to "Cannot launch '${match.loadLabel(pm)}'"
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        return true to "Opened ${match.loadLabel(pm)}"
    }
}
