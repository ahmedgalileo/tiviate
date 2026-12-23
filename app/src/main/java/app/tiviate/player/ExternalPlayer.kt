package app.tiviate.player

import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat

/** Hands a stream to another installed player (VLC, MX Player…) when the built-in engine can't play it. */
object ExternalPlayer {
    /** A stream was just handed to another player: Tiviate's own sound must not go on in the background (cleared on return). */
    @Volatile var handedOff = false

    // Kept on this device only (not in Settings, which backups and sync copy): another device has other apps.
    private const val PREFS = "external_player"
    private const val KEY = "package"

    /**
     * [useRemembered]: go straight to the player picked last time (switching channels with "Always open channels in another
     * player"), so the picker shows only the first time. Without it the picker always shows, and its choice is remembered.
     */
    fun open(context: Context, url: String, title: String, useRemembered: Boolean = false): Boolean {
        if (GalileoShield.enabled) {
            android.widget.Toast.makeText(context, app.tiviate.ui.t("External playback blocked by Galileo Shield."), android.widget.Toast.LENGTH_LONG).show()
            return false
        }
        // Report 318: a portal channel's link ("stalker://…") means nothing to VLC. The portal's real link is asked for
        // first (a network call: off the main thread), then handed over.
        if (url.startsWith(app.tiviate.data.stalker.StalkerLinks.SCHEME + "://")) {
            Thread {
                val real = runCatching { app.tiviate.data.stalker.StalkerLinks.resolve(url) }.getOrNull()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    if (real == null) app.tiviate.data.EventLog.note("Player", "Another player: the portal gave no link for $title")
                    else hand(context, real, title, useRemembered, app.tiviate.data.stalker.StalkerLinks.headers(url) + ("User-Agent" to app.tiviate.data.stalker.StalkerPortal.MAG_AGENT))
                }
            }.start()
            return true
        }
        return hand(context, url, title, useRemembered, emptyMap())
    }

    private fun hand(context: Context, url: String, title: String, useRemembered: Boolean, headers: Map<String, String>): Boolean {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(Uri.parse(url), "video/*")
            .putExtra("title", title)
            // MX Player and Just Player read headers from here; a portal's stream server may refuse a request without them.
            .apply { if (headers.isNotEmpty()) putExtra("headers", headers.flatMap { listOf(it.key, it.value) }.toTypedArray()) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val saved = remembered(context)
        if (useRemembered && saved != null) {
            try {
                context.startActivity(Intent(intent).setPackage(saved))
                handedOff = true
                app.tiviate.data.EventLog.note("Player", "Another player ($saved): ${app.tiviate.data.Logs.archiveForm(url)}")
                return true
            } catch (e: ActivityNotFoundException) {
                forget(context) // uninstalled: ask again
            }
        }
        // Android's picker tells PlayerChosenReceiver which app was picked; the system fills in the extra, so it must be mutable.
        val chosen = PendingIntent.getBroadcast(
            context, 0, Intent(context, PlayerChosenReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0),
        )
        return try {
            context.startActivity(Intent.createChooser(intent, title, chosen.intentSender).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            handedOff = true
            app.tiviate.data.EventLog.note("Player", "Another player (picker): ${app.tiviate.data.Logs.archiveForm(url)}")
            true
        } catch (e: ActivityNotFoundException) {
            app.tiviate.data.EventLog.note("Player", "Another player: none installed")
            false
        }
    }

    fun remembered(context: Context): String? = prefs(context).getString(KEY, null)

    fun remember(context: Context, packageName: String) {
        if (packageName != context.packageName) prefs(context).edit().putString(KEY, packageName).apply()
    }

    fun forget(context: Context) = prefs(context).edit().remove(KEY).apply()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

/** Receives the app picked in [ExternalPlayer]'s picker. */
class PlayerChosenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_CHOSEN_COMPONENT, ComponentName::class.java)
            ?.let { ExternalPlayer.remember(context, it.packageName) }
    }
}
