package com.unicosystem.app.feature.notifs

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon as GIcon
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.service.notification.StatusBarNotification
import android.util.Base64
import com.unicosystem.app.core.Diag
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.feature.island.UniNotificationListener
import com.unicosystem.app.feature.remote.Remote
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * The shared notification centre: what is in this device's notification shade, as data another
 * device can show, plus the things you can do to a notification from far away (open it here,
 * reply, press one of its buttons, snooze or dismiss it).
 *
 * Every device answers for itself; the Alerts tab asks each linked device in turn. Needs
 * Notification access on the device whose notifications are shown.
 */
object NotifCenter {
    /** Goes up whenever this device's shade changes, so viewers can skip unchanged lists. */
    @Volatile var version = 1L
        private set
    private val iconCache = ConcurrentHashMap<String, String>()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun changed() {
        version++
        for (l in listeners) try { l() } catch (_: Throwable) {}
    }

    /** Called (on any thread) whenever this device's notifications change. Returns an unsubscribe. */
    fun listen(l: () -> Unit): () -> Unit { listeners.add(l); return { listeners.remove(l) } }

    fun available(): Boolean = UniNotificationListener.instance != null

    // ---- reading -------------------------------------------------------------------------------

    private fun active(): List<StatusBarNotification> {
        val l = UniNotificationListener.instance ?: return emptyList()
        return try { l.activeNotifications?.toList() ?: emptyList() } catch (t: Throwable) { Diag.err("notifs", "active", t); emptyList() }
    }

    private fun find(key: String): StatusBarNotification? = active().firstOrNull { it.key == key }

    private fun shown(c: Context, all: List<StatusBarNotification>): List<StatusBarNotification> {
        val groupsWithChildren = all.filter { (it.notification.flags and Notification.FLAG_GROUP_SUMMARY) == 0 && it.notification.group != null }
            .map { it.packageName + "|" + it.notification.group }.toSet()
        return all.filter { sbn ->
            val n = sbn.notification ?: return@filter false
            if (sbn.packageName == c.packageName) return@filter false
            val summary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
            if (summary && (sbn.packageName + "|" + n.group) in groupsWithChildren) return@filter false
            val e = n.extras
            !(e.getCharSequence(Notification.EXTRA_TITLE).isNullOrBlank() && e.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank())
        }.sortedWith(compareBy<StatusBarNotification> { it.isOngoing }.thenByDescending { it.notification.`when`.takeIf { w -> w > 0 } ?: it.postTime })
    }

    fun appName(c: Context, pkg: String): String = try {
        c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) { pkg }

    private fun png(d: Drawable?, size: Int): String? {
        d ?: return null
        return try {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val cv = Canvas(b)
            d.setBounds(0, 0, size, size)
            d.draw(cv)
            val out = ByteArrayOutputStream()
            b.compress(Bitmap.CompressFormat.PNG, 100, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) { null }
    }

    fun appIcon(c: Context, pkg: String): String? = iconCache[pkg] ?: try {
        png(c.packageManager.getApplicationIcon(pkg), 96)?.also { iconCache[pkg] = it }
    } catch (_: Throwable) { null }

    private fun avatar(c: Context, n: Notification): String? {
        val ic: GIcon = n.getLargeIcon() ?: return null
        return try { png(ic.loadDrawable(c), 80) } catch (_: Throwable) { null }
    }

    @Suppress("DEPRECATION")
    private fun messages(e: Bundle): List<String> {
        val arr: Array<Parcelable>? = try { e.getParcelableArray(Notification.EXTRA_MESSAGES) } catch (_: Throwable) { null }
        if (arr.isNullOrEmpty()) return emptyList()
        return arr.takeLast(6).mapNotNull { p ->
            val b = p as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
            val sender = b.getCharSequence("sender")?.toString()
                ?: (try { b.getParcelable<Person>("sender_person") } catch (_: Throwable) { null })?.name?.toString()
            if (sender.isNullOrEmpty()) text else "$sender: $text"
        }
    }

    private fun replyAction(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }

    fun item(c: Context, sbn: StatusBarNotification, withAvatar: Boolean = true): JSONObject {
        val n = sbn.notification
        val e = n.extras
        val title = (e.getCharSequence(Notification.EXTRA_TITLE_BIG) ?: e.getCharSequence(Notification.EXTRA_TITLE))?.toString() ?: ""
        val big = e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val text = big ?: e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.map { it.toString() } ?: emptyList()
        val o = JSONObject()
            .put("key", sbn.key)
            .put("pkg", sbn.packageName)
            .put("app", appName(c, sbn.packageName))
            .put("title", title.take(300))
            .put("text", text.take(2000))
            .put("sub", e.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.take(120) ?: "")
            .put("time", n.`when`.takeIf { it > 0 } ?: sbn.postTime)
            .put("ongoing", sbn.isOngoing)
            .put("clear", sbn.isClearable)
            .put("open", n.contentIntent != null)
        val msgs = messages(e)
        if (msgs.isNotEmpty()) o.put("lines", JSONArray(msgs.map { it.take(400) }))
        else if (lines.isNotEmpty()) o.put("lines", JSONArray(lines.take(8).map { it.take(300) }))
        val reply = replyAction(n)
        if (reply != null) o.put("reply", reply.title?.toString()?.ifEmpty { null } ?: "Reply")
        val acts = JSONArray()
        n.actions?.forEachIndexed { i, a -> if (a !== reply && !a.title.isNullOrBlank()) acts.put(JSONObject().put("i", i).put("t", a.title.toString().take(40))) }
        if (acts.length() > 0) o.put("actions", acts)
        if (withAvatar) avatar(c, n)?.let { o.put("avatar", it) }
        val prog = e.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        if (prog > 0) o.put("progress", e.getInt(Notification.EXTRA_PROGRESS, 0).toFloat() / prog)
        return o
    }

    /** This device's notifications; [have] lists the apps whose icons the asker already has. */
    fun list(c: Context, have: Set<String>, since: Long): JSONObject {
        val o = JSONObject().put("v", version).put("access", available())
        if (since == version) return o.put("same", true)
        val items = JSONArray()
        val icons = JSONObject()
        for (sbn in shown(c, active()).take(80)) {
            items.put(item(c, sbn))
            if (sbn.packageName !in have && !icons.has(sbn.packageName)) appIcon(c, sbn.packageName)?.let { icons.put(sbn.packageName, it) }
        }
        return o.put("items", items).put("icons", icons)
    }

    fun count(c: Context): Int = shown(c, active()).count { !it.isOngoing }

    // ---- acting --------------------------------------------------------------------------------

    private fun bal(): Bundle? = if (Build.VERSION.SDK_INT >= 34)
        ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle()
    else null

    private fun send(c: Context, pi: PendingIntent, fill: Intent? = null) =
        pi.send(c, 0, fill, null, null, null, bal())

    private fun locked(c: Context) = try { c.getSystemService(KeyguardManager::class.java).isKeyguardLocked } catch (_: Throwable) { false }

    private fun ok(msg: String, data: JSONObject = JSONObject()) = Remote.Result(Remote.OK, msg, data)
    private fun fail(msg: String) = Remote.Result(Remote.ERROR, msg)

    /** Runs one notification-centre action on this device. [from] names the asking device. */
    fun handle(c: Context, action: String, args: JSONObject, from: String): Remote.Result {
        val me = Prefs.deviceName
        val l = UniNotificationListener.instance
        if (l == null && action != "count") return Remote.Result(Remote.UNAVAILABLE, "Turn on Notification access for UniCosystem on $me")
        return when (action) {
            "list" -> {
                val have = HashSet<String>()
                args.optJSONArray("have")?.let { a -> for (i in 0 until a.length()) have.add(a.optString(i)) }
                ok("", list(c, have, args.optLong("since", -1)))
            }
            "count" -> ok("", JSONObject().put("n", if (l == null) -1 else count(c)))
            "dismiss" -> {
                val key = args.optString("key")
                try { l!!.cancelNotification(key); changed(); ok("Dismissed on $me") } catch (t: Throwable) { fail("Couldn't dismiss it") }
            }
            "dismiss_all" -> {
                try { l!!.cancelAllNotifications(); changed(); ok("Cleared $me") } catch (t: Throwable) { fail("Couldn't clear") }
            }
            "snooze" -> {
                val key = args.optString("key")
                val mins = args.optInt("min", 60).coerceIn(5, 24 * 60)
                try { l!!.snoozeNotification(key, mins * 60_000L); changed(); ok("Snoozed for ${if (mins >= 60) "${mins / 60} h" else "$mins min"} on $me") }
                catch (_: Throwable) { fail("This app's notification can't be snoozed") }
            }
            "open" -> {
                val sbn = find(args.optString("key")) ?: return fail("That notification is gone")
                val n = sbn.notification
                val pi = n.contentIntent
                try {
                    if (pi != null) send(c, pi) else {
                        val li = c.packageManager.getLaunchIntentForPackage(sbn.packageName) ?: return fail("Nothing to open")
                        com.unicosystem.app.feature.remote.Handlers.startOrNotify(c, li, "Open ${appName(c, sbn.packageName)}", from)
                    }
                    if ((n.flags and Notification.FLAG_AUTO_CANCEL) != 0) try { l!!.cancelNotification(sbn.key) } catch (_: Throwable) {}
                    changed()
                    ok(if (locked(c)) "Opened on $me (unlock it to see)" else "Opened on $me")
                } catch (t: Throwable) { Diag.err("notifs", "open", t); fail("The app on $me didn't open it") }
            }
            "action" -> {
                val sbn = find(args.optString("key")) ?: return fail("That notification is gone")
                val a = sbn.notification.actions?.getOrNull(args.optInt("i", -1)) ?: return fail("That button is gone")
                try { send(c, a.actionIntent); changed(); ok("\"${a.title}\" on $me") } catch (_: Throwable) { fail("The app didn't accept it") }
            }
            "reply" -> {
                val text = args.optString("text").trim()
                if (text.isEmpty()) return fail("Type a reply first")
                val sbn = find(args.optString("key")) ?: return fail("That notification is gone")
                val a = replyAction(sbn.notification) ?: return fail("This notification can't be answered")
                try {
                    val inputs = a.remoteInputs.filter { it.allowFreeFormInput }.toTypedArray()
                    val results = Bundle()
                    for (ri in inputs) results.putCharSequence(ri.resultKey, text)
                    val fill = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                    RemoteInput.addResultsToIntent(inputs, fill, results)
                    RemoteInput.setResultsSource(fill, RemoteInput.SOURCE_FREE_FORM_INPUT)
                    send(c, a.actionIntent, fill)
                    changed()
                    ok("Replied from $me")
                } catch (t: Throwable) { Diag.err("notifs", "reply", t); fail("The app didn't accept the reply") }
            }
            else -> Remote.Result(Remote.UNAVAILABLE, "Unknown action")
        }
    }
}
