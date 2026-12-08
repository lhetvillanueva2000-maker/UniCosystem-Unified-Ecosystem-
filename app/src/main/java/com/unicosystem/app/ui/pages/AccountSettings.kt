package com.unicosystem.app.ui.pages

import android.content.Context
import android.text.InputType
import android.widget.LinearLayout
import com.unicosystem.app.core.Prefs
import com.unicosystem.app.core.Ui
import com.unicosystem.app.feature.account.Account
import com.unicosystem.app.feature.account.DevMode
import com.unicosystem.app.ui.AppHost
import com.unicosystem.app.ui.kit.GlassButton
import com.unicosystem.app.ui.kit.GlassField
import com.unicosystem.app.ui.kit.GlassRow
import com.unicosystem.app.ui.kit.Icon
import com.unicosystem.app.ui.kit.IconView
import com.unicosystem.app.ui.kit.SheetLayer
import com.unicosystem.app.ui.kit.Theme
import com.unicosystem.app.ui.kit.add
import com.unicosystem.app.ui.kit.caption
import com.unicosystem.app.ui.kit.heading
import com.unicosystem.app.ui.kit.sectionLabel

/** Settings → Account & backup, the first-start welcome, and developer mode. */
object AccountSettings {

    private const val MIME = "application/octet-stream"

    fun build(ctx: Context, host: AppHost, c: LinearLayout, refresh: () -> Unit) {
        c.add(ctx.sectionLabel("Account"), bottom = 6)
        if (!Account.signedIn) {
            c.add(ctx.caption("Not signed in. You're using UniCosystem as a regular user; everything works. An account adds an encrypted backup of your settings, shortcuts, theme, gesture choices and voice commands to Google Drive, so a new phone gets them back."), bottom = 14)
            val found = Account.restoredBackup(ctx)
            if (found != null) {
                val name = Account.peekUser(found) ?: "your account"
                val r = GlassRow(ctx, Icon.DOWNLOAD, "Backup found for $name", "Android brought it back from Google Drive. Enter the password to restore", IconView(ctx, Icon.CHEVRON, Theme.TEXT3, 18f))
                r.pressable = true
                r.setOnClickListener { askPasswordAndRestore(ctx, host, found, name, refresh) }
                c.add(r, bottom = 10)
            }
            c.add(GlassButton(ctx, "Create an account", primary = true) { createSheet(ctx, host, refresh) }, w = -1, bottom = 10)
            c.add(GlassButton(ctx, "Sign in from a backup in Google Drive") { restoreFromFile(ctx, host, refresh) }, w = -1, bottom = 8)
            c.add(ctx.caption("Pick your UniCosystem backup file (UniCosystem-….ucbak) in Google Drive, then enter its password."), bottom = 18)
        } else {
            val last = Account.lastBackup
            val whenTxt = if (last == 0L) "No backup yet" else "Last backup " + android.text.format.DateUtils.getRelativeTimeSpanString(last, System.currentTimeMillis(), 60_000L)
            c.add(GlassRow(ctx, Icon.SHIELD, "Signed in as ${Account.user}", whenTxt), bottom = 12)
            c.add(GlassButton(ctx, "Back up now", primary = true) { backupNow(ctx, host, refresh) }, w = -1, bottom = 10)
            c.add(GlassButton(ctx, if (Account.hasDriveFile) "Save the backup to another file" else "Save the backup to Google Drive") {
                if (!Account.canBackUpSilently) { unlockThen(ctx, host) { saveToDrive(ctx, host, refresh) }; return@GlassButton }
                saveToDrive(ctx, host, refresh)
            }, w = -1, bottom = 8)
            c.add(ctx.caption(if (Account.hasDriveFile) "Your Drive file is updated with every backup." else "In the picker, choose Google Drive and a folder. That file is then updated with every backup."), bottom = 12)
            c.add(ctx.switchRow(Icon.HISTORY, "Back up automatically", "When you leave the app, at most every few hours", Prefs.bool("acct_auto", true)) { Prefs.set("acct_auto", it) }, bottom = 10)
            c.add(GlassButton(ctx, "Sign out") {
                val s = SheetLayer.body(ctx)
                s.add(ctx.heading("Sign out?"), bottom = 6)
                s.add(ctx.caption("Your settings stay on this phone. Backups stop. Copies already in Google Drive stay there and still open with your password."), bottom = 14)
                s.add(GlassButton(ctx, "Sign out", primary = true) { Account.signOut(ctx); host.sheets.dismiss(); refresh() }, w = -1)
                host.sheets.show(s)
            }, w = -1, bottom = 18)
        }
        c.add(ctx.sectionLabel("What a backup holds"), bottom = 6)
        c.add(ctx.caption("Included: settings, theme, shortcuts, gesture choices, voice commands.\nNever included: your device keys and pairings (a new phone pairs again), the app lock, files you received, custom icon pictures.\nNever restored: switches that let other devices control or open things on this phone. You turn those on again yourself.\nThe backup is encrypted with your password (AES-256). Without the password nobody can open it, including us, so keep it somewhere safe: it can't be reset."), bottom = 18)
    }

    // ---- create / restore -------------------------------------------------------------------

    private fun createSheet(ctx: Context, host: AppHost, refresh: () -> Unit) {
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Create an account"), bottom = 4)
        s.add(ctx.caption("It lives in your encrypted backups only; there is no UniCosystem server."), bottom = 14)
        val name = GlassField(ctx, "Account name")
        val pass = GlassField(ctx, "Password (10+ characters)", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val pass2 = GlassField(ctx, "Password again", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val note = ctx.caption("")
        s.add(name, w = -1, bottom = 8); s.add(pass, w = -1, bottom = 8); s.add(pass2, w = -1, bottom = 8); s.add(note, bottom = 10)
        var busy = false
        s.add(GlassButton(ctx, "Create", primary = true) {
            if (busy) return@GlassButton
            val n = name.text; val p = pass.edit.text.toString(); val p2 = pass2.edit.text.toString()
            val err = Account.nameProblem(n) ?: Account.passwordProblem(p) ?: if (p != p2) "The passwords don't match." else null
            if (err != null) { note.text = err; note.setTextColor(Theme.BAD); return@GlassButton }
            busy = true; note.setTextColor(Theme.TEXT3); note.text = "Creating and backing up…"
            Thread {
                Account.create(ctx, n, p)
                Ui.post { host.sheets.dismiss(); host.toast("Signed in as $n"); refresh() }
            }.start()
        }, w = -1)
        host.sheets.show(s)
    }

    private fun restoreFromFile(ctx: Context, host: AppHost, refresh: () -> Unit) {
        host.pickDocument("*/*") { uris ->
            val u = uris.firstOrNull() ?: return@pickDocument
            val bytes = Account.readUri(ctx, u)
            val name = bytes?.let { Account.peekUser(it) }
            if (bytes == null || name == null) { host.toast("That isn't a UniCosystem backup"); return@pickDocument }
            askPasswordAndRestore(ctx, host, bytes, name, refresh)
        }
    }

    private fun askPasswordAndRestore(ctx: Context, host: AppHost, bytes: ByteArray, name: String, refresh: () -> Unit) {
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Restore $name"), bottom = 4)
        s.add(ctx.caption("Your settings on this phone are replaced by the backup's."), bottom = 14)
        val pass = GlassField(ctx, "Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val note = ctx.caption("")
        s.add(pass, w = -1, bottom = 8); s.add(note, bottom = 10)
        var busy = false
        s.add(GlassButton(ctx, "Restore", primary = true) {
            if (busy) return@GlassButton
            busy = true; note.setTextColor(Theme.TEXT3); note.text = "Opening the backup…"
            val p = pass.edit.text.toString()
            Thread {
                val err = Account.signInFrom(ctx, bytes, p)
                Ui.post {
                    busy = false
                    if (err != null) { note.text = err; note.setTextColor(Theme.BAD) }
                    else { host.sheets.dismiss(); host.toast("Welcome back, $name"); host.restart() }
                }
            }.start()
        }, w = -1)
        host.sheets.show(s)
    }

    private fun unlockThen(ctx: Context, host: AppHost, then: () -> Unit) {
        val s = SheetLayer.body(ctx)
        s.add(ctx.heading("Enter your account password"), bottom = 4)
        s.add(ctx.caption("Needed once on this phone to make encrypted backups."), bottom = 14)
        val pass = GlassField(ctx, "Password", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val note = ctx.caption("")
        s.add(pass, w = -1, bottom = 8); s.add(note, bottom = 10)
        s.add(GlassButton(ctx, "Continue", primary = true) {
            val p = pass.edit.text.toString()
            note.text = "Checking…"
            Thread {
                val ok = Account.unlockBackups(p)
                Ui.post { if (ok) { host.sheets.dismiss(); then() } else { note.text = "Wrong password"; note.setTextColor(Theme.BAD) } }
            }.start()
        }, w = -1)
        host.sheets.show(s)
    }

    private fun backupNow(ctx: Context, host: AppHost, refresh: () -> Unit) {
        if (!Account.canBackUpSilently) { unlockThen(ctx, host) { backupNow(ctx, host, refresh) }; return }
        Thread {
            val ok = Account.backupNow(ctx)
            Ui.post { host.toast(if (ok) "Backed up. Android sends it to Google Drive with its next backup" else "Backup failed: see Diagnostics"); refresh() }
        }.start()
    }

    private fun saveToDrive(ctx: Context, host: AppHost, refresh: () -> Unit) {
        host.createDocument("UniCosystem-${Account.user}.ucbak", MIME) { uri ->
            if (uri == null) return@createDocument
            Thread {
                val ok = Account.saveTo(ctx, uri)
                Ui.post { host.toast(if (ok) "Saved. It stays up to date with each backup" else "Couldn't save there"); refresh() }
            }.start()
        }
    }

    /** First start: offer to restore, sign up, or carry on as a regular user. */
    fun welcome(ctx: Context, host: AppHost) {
        if (Account.signedIn || Account.guestChosen) return
        val found = Account.restoredBackup(ctx)
        val s = SheetLayer.body(ctx)
        if (found != null) {
            val name = Account.peekUser(found) ?: "your account"
            s.add(ctx.heading("Welcome back"), bottom = 4)
            s.add(ctx.caption("Android restored a UniCosystem backup for $name from your Google Drive."), bottom = 14)
            s.add(GlassButton(ctx, "Restore $name", primary = true) { host.sheets.dismiss(); Ui.postDelayed(250) { askPasswordAndRestore(ctx, host, found, name) {} } }, w = -1, bottom = 8)
        } else {
            s.add(ctx.heading("You don't have login info yet"), bottom = 4)
            s.add(ctx.caption("No UniCosystem backup came back from Google Drive with this install. You can create an account (it backs your settings up to Drive), sign in from a backup file, or just use the app as a regular user."), bottom = 14)
            s.add(GlassButton(ctx, "Create an account", primary = true) { host.sheets.dismiss(); Ui.postDelayed(250) { createSheet(ctx, host) {} } }, w = -1, bottom = 8)
            s.add(GlassButton(ctx, "Sign in from a backup file") { host.sheets.dismiss(); restoreFromFile(ctx, host) {} }, w = -1, bottom = 8)
        }
        s.add(GlassButton(ctx, "Use as a regular user") { Account.guestChosen = true; host.sheets.dismiss() }, w = -1)
        host.sheets.show(s)
    }

    // ---- developer mode ---------------------------------------------------------------------

    private var taps = 0
    private var lastTap = 0L

    /** The version row in Settings → General: 7 quick taps open developer mode. */
    fun versionTapped(ctx: Context, host: AppHost, refresh: () -> Unit) {
        val now = System.currentTimeMillis()
        taps = if (now - lastTap < 800) taps + 1 else 1
        lastTap = now
        if (DevMode.on) { if (taps == 1) host.toast("Developer mode is on"); return }
        if (taps in 4..6) host.toast("${7 - taps} more")
        if (taps < 7) return
        taps = 0
        val s = SheetLayer.body(ctx)
        val first = !DevMode.hasPassphrase
        s.add(ctx.heading(if (first) "Set a developer passphrase" else "Developer mode"), bottom = 4)
        s.add(ctx.caption(if (first) "Developer mode shows the debug menu and Diagnostics. Choose your own passphrase (${DevMode.MIN_PASSPHRASE}+ characters); it's stored only as a salted hash on this phone. There is no built-in developer login." else "Enter your developer passphrase."), bottom = 14)
        val f = GlassField(ctx, "Passphrase", "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val note = ctx.caption("")
        s.add(f, w = -1, bottom = 8); s.add(note, bottom = 10)
        s.add(GlassButton(ctx, if (first) "Set and turn on" else "Turn on", primary = true) {
            val p = f.edit.text.toString()
            note.setTextColor(Theme.TEXT3); note.text = "Checking…"
            Thread {
                val err = if (first) DevMode.setPassphrase(p) else DevMode.unlock(p)
                Ui.post {
                    if (err != null) { note.text = err; note.setTextColor(Theme.BAD) }
                    else { host.sheets.dismiss(); host.toast("Developer mode is on"); refresh() }
                }
            }.start()
        }, w = -1)
        host.sheets.show(s)
    }
}
