package com.unicosystem.app.core

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * Checks a file another app hands us (Share sheet, drag and drop). The classic trick is to "share"
 * a path inside UniCosystem's own private storage, so the app reads its own secrets and sends them
 * on. We refuse those: only other apps' content, and shared storage, can go out.
 */
object SafeUri {
    fun allowed(ctx: Context, u: Uri): Boolean = when (u.scheme?.lowercase()) {
        "content" -> {
            val auth = u.authority
            if (auth.isNullOrEmpty()) false
            else {
                val owner = runCatching { ctx.packageManager.resolveContentProvider(auth, 0)?.packageName }.getOrNull()
                owner != ctx.packageName
            }
        }
        "file" -> {
            val path = u.path
            if (path.isNullOrEmpty()) false
            else {
                val canon = runCatching { File(path).canonicalPath }.getOrNull()
                canon != null && isSharedStorage(canon, ctx)
            }
        }
        else -> false
    }

    /** True only for shared storage (/storage/…, /sdcard/…), never /data/… where app-private files live. */
    fun isSharedStorage(canonical: String, ctx: Context? = null): Boolean {
        if (canonical.contains("/../") || canonical.endsWith("/..")) return false
        val privateRoots = buildList {
            add("/data/")
            ctx?.let { add(it.applicationInfo.dataDir.trimEnd('/') + "/"); it.filesDir.parentFile?.let { d -> add(d.path.trimEnd('/') + "/") } }
        }
        if (privateRoots.any { canonical.startsWith(it) }) return false
        return canonical.startsWith("/storage/") || canonical.startsWith("/sdcard/") || canonical.startsWith("/mnt/media_rw/")
    }

    /** A received file's name, made safe: no folders, no hidden or "..", no control characters, not too long. */
    fun cleanName(raw: String): String {
        var n = raw.replace('/', '_').replace('\\', '_').filter { it >= ' ' && it != '\u007F' }.trim()
        n = n.trimStart('.').trim()
        if (n.length > 120) {
            val dot = n.lastIndexOf('.')
            val ext = if (dot > 0 && n.length - dot <= 10) n.substring(dot) else ""
            n = n.take(120 - ext.length) + ext
        }
        return n.ifEmpty { "file" }
    }
}
