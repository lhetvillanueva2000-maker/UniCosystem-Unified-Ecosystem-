package com.unicosystem.app.feature.shortcuts

import android.app.PendingIntent
import android.content.Intent
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.ControlAction
import android.service.controls.templates.StatelessTemplate
import com.unicosystem.app.core.Ui
import com.unicosystem.app.core.net.Hub
import com.unicosystem.app.core.net.Pairing
import com.unicosystem.app.feature.remote.FindNet
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Flow
import java.util.function.Consumer

/**
 * Device controls (the "Controls" / "Device controls" panel, e.g. on Samsung's quick panel and in
 * Android's power menu / quick settings): every shortcut as a button, plus a "Ring" button per
 * device that also shows whether it is linked and its battery.
 */
class UniControls : ControlsProviderService() {

    /** A tiny Flow.Publisher: hands out the controls it is given; stays open for updates. */
    private inner class Pub(private val first: List<Control>, private val keepOpen: Boolean) : Flow.Publisher<Control> {
        var sub: Flow.Subscriber<in Control>? = null
        @Volatile var cancelled = false
        override fun subscribe(s: Flow.Subscriber<in Control>) {
            sub = s
            s.onSubscribe(object : Flow.Subscription {
                private var sent = false
                override fun request(n: Long) {
                    if (sent || cancelled) return
                    sent = true
                    for (c in first) s.onNext(c)
                    if (!keepOpen) s.onComplete()
                }
                override fun cancel() { cancelled = true; open.remove(this@Pub) }
            })
        }
        fun push(c: Control) { if (!cancelled) try { sub?.onNext(c) } catch (_: Throwable) {} }
    }

    private val open = CopyOnWriteArrayList<Pub>()
    private val status = HashMap<String, String>()

    private fun appIntent(code: Int): PendingIntent {
        val i = Intent(this, com.unicosystem.app.ui.MainActivity::class.java).putExtra("open", "shortcuts").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(this, 8600 + (code and 0xff), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun deviceText(id: String): String {
        val l = Hub.link(id)
        val b = l?.info?.battery?.takeIf { it >= 0 } ?: FindNet.lastBattery(id)
        val batt = if (b >= 0) " · $b%" else ""
        return (if (l == null) "Offline" else if (l.viaBluetooth) "Linked (Bluetooth)" else "Linked") + batt
    }

    private fun allIds(): List<String> = Shortcuts.all().map { it.id } + Pairing.list().map { "dev:" + it.id }

    private fun stateless(id: String): Control? {
        if (id.startsWith("dev:")) {
            val d = Pairing.list().firstOrNull { "dev:" + it.id == id } ?: return null
            return Control.StatelessBuilder(id, appIntent(id.hashCode())).setTitle("Ring ${d.name}").setSubtitle(deviceText(d.id))
                .setStructure("UniCosystem").setZone("My devices").setDeviceType(DeviceTypes.TYPE_ROUTINE).build()
        }
        val s = Shortcuts.byId(id) ?: return null
        return Control.StatelessBuilder(id, appIntent(id.hashCode())).setTitle(s.name).setSubtitle(s.summary().take(60))
            .setStructure("UniCosystem").setZone("Shortcuts").setDeviceType(DeviceTypes.TYPE_ROUTINE).build()
    }

    private fun stateful(id: String): Control {
        val pi = appIntent(id.hashCode())
        if (id.startsWith("dev:")) {
            val d = Pairing.list().firstOrNull { "dev:" + it.id == id }
                ?: return Control.StatefulBuilder(id, pi).setStatus(Control.STATUS_NOT_FOUND).build()
            return Control.StatefulBuilder(id, pi).setTitle("Ring ${d.name}").setSubtitle(deviceText(d.id))
                .setStructure("UniCosystem").setZone("My devices").setDeviceType(DeviceTypes.TYPE_ROUTINE)
                .setControlTemplate(StatelessTemplate(id)).setStatus(Control.STATUS_OK)
                .setStatusText(status[id] ?: if (Hub.link(d.id) != null) "Tap to ring" else "Offline").build()
        }
        val s = Shortcuts.byId(id) ?: return Control.StatefulBuilder(id, pi).setStatus(Control.STATUS_NOT_FOUND).build()
        return Control.StatefulBuilder(id, pi).setTitle(s.name).setSubtitle(s.summary().take(60))
            .setStructure("UniCosystem").setZone("Shortcuts").setDeviceType(DeviceTypes.TYPE_ROUTINE)
            .setControlTemplate(StatelessTemplate(id)).setStatus(Control.STATUS_OK)
            .setStatusText(status[id] ?: "Tap to run").build()
    }

    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> =
        Pub(allIds().mapNotNull { stateless(it) }, keepOpen = false)

    override fun createPublisherFor(controlIds: MutableList<String>): Flow.Publisher<Control> {
        val p = Pub(controlIds.map { stateful(it) }, keepOpen = true)
        open.add(p)
        return p
    }

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        consumer.accept(ControlAction.RESPONSE_OK)
        Widgets.init(this)
        val sc = if (controlId.startsWith("dev:")) {
            val id = controlId.removePrefix("dev:")
            Shortcuts.Shortcut("dev-ring", "Ring", com.unicosystem.app.ui.kit.Icon.SPEAKER, mutableListOf(Shortcuts.Step("ring", id)))
        } else Shortcuts.byId(controlId)
        if (sc == null) { update(controlId, "Deleted"); return }
        update(controlId, "Running…")
        Shortcuts.run(this, sc) { msg ->
            update(controlId, msg)
            Ui.postDelayed(5000) { status.remove(controlId); update(controlId, null) }
        }
    }

    private fun update(id: String, text: String?) {
        if (text != null) status[id] = text
        val c = stateful(id)
        for (p in open) p.push(c)
    }
}
