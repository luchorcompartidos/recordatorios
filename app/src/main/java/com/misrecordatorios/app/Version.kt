package com.misrecordatorios.app

import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Estándar de versiones de la caja de apps, versión Android.
 * El número ya va compilado en la app (versionName). Desde las Releases de GitHub se leen
 * la fecha, el Changelog y si hay una versión más alta. Sin conexión se usa la última consulta guardada.
 *
 * Desde v1.2.5:
 * - Si la API de GitHub no responde (sin cuenta deja 60 consultas por hora por IP, y en datos móviles
 *   muchos comparten la misma IP), se lee la última versión desde `releases/latest` (redirección),
 *   así el número más reciente no queda viejo.
 * - Revisión en segundo plano dos veces por día: si hay una versión nueva, notificación
 *   «Tocá para descargarla e instalarla» (una sola vez por versión).
 * - La descarga se hace dentro de la app ([Actualizador]) y al terminar se abre el instalador de Android.
 */
object VersionGitHub {
    const val REPO = "luchorcompartidos/recordatorios"
    private const val PREFS = "version_github"
    private const val MIN_ENTRE_CONSULTAS = 10 * 60_000L
    private const val CANAL = "versiones_v1"
    private const val ID_NOTIF = 7_000_001
    const val EXTRA_DESCARGAR = "descargar_version"
    /** Link fijo que siempre baja el instalador de la última versión (asset `recordatorios.apk` de cada Release). */
    const val LINK_ULTIMA = "https://github.com/$REPO/releases/latest/download/recordatorios.apk"

    data class Rel(val tag: String, val fecha: String, val notas: String, val apk: String?)

    fun instalada(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"

    /** Las compilaciones de prueba ("prueba-N") no tienen número: no avisan versiones nuevas. */
    fun esPrueba(v: String) = v.firstOrNull()?.isDigit() != true

    private fun partes(v: String): List<Int> =
        (v.removePrefix("v").split(".").map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 } + listOf(0, 0, 0)).take(3)

    /** Positivo si a es más alta que b. */
    fun comparar(a: String, b: String): Int {
        val x = partes(a); val y = partes(b)
        for (i in 0..2) if (x[i] != y[i]) return x[i] - y[i]
        return 0
    }

    fun mismaVersion(tag: String, inst: String) = tag.removePrefix("v") == inst

    /** Instalador de una versión (nombre estándar de los assets que sube compilar.yml). */
    fun apkDe(tag: String) = "https://github.com/$REPO/releases/download/$tag/recordatorios-${tag.removePrefix("v")}.apk"

    /** Releases guardadas, de la más nueva a la más vieja (incluye la última leída por la vía alternativa). */
    fun guardadas(ctx: Context): List<Rel> {
        val p = ctx.getSharedPreferences(PREFS, 0)
        val lista = leer(p.getString("rels", null))
        val alt = p.getString("ultTag", null)
        return if (alt != null && (lista.isEmpty() || comparar(alt, lista[0].tag) > 0))
            listOf(Rel(alt, "", "", apkDe(alt))) + lista
        else lista
    }

    private fun leer(json: String?): List<Rel> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
            .map { o ->
                val assets = o.optJSONArray("assets") ?: JSONArray()
                val lista = (0 until assets.length()).map { assets.getJSONObject(it) }
                val apks = lista.filter { it.optString("name").endsWith(".apk") }
                // Se prefiere el instalador con número (recordatorios-X.Y.Z.apk); el de nombre fijo es igual.
                val apk = (apks.firstOrNull { it.optString("name").startsWith("recordatorios-") } ?: apks.firstOrNull())
                    ?.optString("browser_download_url")
                val fechaArchivo = lista.map { it.optString("updated_at") }.filter { it.isNotEmpty() }.maxOrNull()
                Rel(o.optString("tag_name"), fechaArchivo ?: o.optString("published_at"), o.optString("body"), apk)
            }
            .filter { it.tag.isNotEmpty() }
            .sortedWith { r1, r2 -> comparar(r2.tag, r1.tag) }
    }.getOrDefault(emptyList())

    /** Hay una versión publicada más alta que la instalada. */
    fun nueva(ctx: Context): Rel? {
        val inst = instalada(ctx)
        if (esPrueba(inst)) return null
        return guardadas(ctx).firstOrNull()?.takeIf { comparar(it.tag, inst) > 0 }
    }

    /**
     * Consulta GitHub en este mismo hilo (usar fuera del hilo principal). Primero la API (fecha y Changelog);
     * si falla, la redirección de `releases/latest` (solo el número). Devuelve true si obtuvo datos.
     */
    fun consultarAhora(ctx: Context): Boolean {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, 0)
        val api = runCatching {
            val c = URL("https://api.github.com/repos/$REPO/releases?per_page=40").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            try {
                if (c.responseCode != 200) return@runCatching false
                val txt = c.inputStream.bufferedReader().use { it.readText() }
                if (leer(txt).isEmpty()) return@runCatching false
                p.edit().putString("rels", txt).remove("ultTag").putLong("hora", System.currentTimeMillis()).apply()
                true
            } finally { c.disconnect() }
        }.getOrDefault(false)
        if (api) return true
        val tag = runCatching {
            val c = URL("https://github.com/$REPO/releases/latest").openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000; c.readTimeout = 8000
            try {
                c.responseCode
                c.getHeaderField("Location")?.substringAfterLast("/tag/", "")?.takeIf { Regex("v\\d+\\.\\d+\\.\\d+").matches(it) }
            } finally { c.disconnect() }
        }.getOrNull() ?: return false
        p.edit().putString("ultTag", tag).putLong("hora", System.currentTimeMillis()).apply()
        return true
    }

    /** Consulta en segundo plano (como mucho cada 10 min, salvo forzar) y avisa en el hilo principal. */
    fun consultar(ctx: Context, forzar: Boolean = false, listo: () -> Unit) {
        val p = ctx.getSharedPreferences(PREFS, 0)
        if (!forzar && System.currentTimeMillis() - p.getLong("hora", 0) < MIN_ENTRE_CONSULTAS) { listo(); return }
        val app = ctx.applicationContext
        Thread {
            consultarAhora(app)
            Handler(Looper.getMainLooper()).post(listo)
        }.start()
    }

    fun fecha(iso: String): String = runCatching {
        DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault()).format(Instant.parse(iso))
    }.getOrDefault(iso)

    /** " (dd/MM/yyyy HH:mm)" o vacío si no se conoce la fecha. */
    fun cuando(r: Rel) = if (r.fecha.isBlank()) "" else " (${fecha(r.fecha)})"

    fun abrirWeb(ctx: Context, url: String = "https://github.com/$REPO/releases/latest") {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    // ---------- Revisión en segundo plano y notificación ----------

    /** Programa (o reprograma) la revisión dos veces por día. Alarma inexacta: no necesita permisos. */
    fun programarRevision(ctx: Context) {
        val pi = PendingIntent.getBroadcast(ctx, 7001, Intent(ctx, VersionReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        runCatching {
            ctx.getSystemService(AlarmManager::class.java).setInexactRepeating(AlarmManager.RTC,
                System.currentTimeMillis() + AlarmManager.INTERVAL_HOUR, AlarmManager.INTERVAL_HALF_DAY, pi)
        }
    }

    /** Desde el receptor (fuera del hilo principal): si hay versión nueva y no se avisó todavía, notifica. */
    fun revisarEnSegundoPlano(ctx: Context) {
        consultarAhora(ctx)
        val n = nueva(ctx) ?: return
        val p = ctx.getSharedPreferences(PREFS, 0)
        if (p.getString("avisada", null) == n.tag) return
        notificarNueva(ctx, n)
        p.edit().putString("avisada", n.tag).apply()
    }

    private fun notificarNueva(ctx: Context, n: Rel) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANAL, "Versiones nuevas", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Aviso cuando hay una versión nueva de la app para instalar" })
        val abrir = PendingIntent.getActivity(ctx, 7002,
            Intent(ctx, MainActivity::class.java).putExtra(EXTRA_DESCARGAR, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notif = Notification.Builder(ctx, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Hay una versión nueva: ${n.tag}")
            .setContentText("Instalada: ${instalada(ctx)}. Tocá para descargarla e instalarla.")
            .setContentIntent(abrir)
            .addAction(Notification.Action.Builder(null, "Descargar e instalar", abrir).build())
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID_NOTIF, notif) }
    }

    fun quitarNotificacion(ctx: Context) =
        runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(ID_NOTIF) }

    // ---------- Diálogos ----------

    /** Diálogo de versión: instalada, fecha en GitHub, aviso de versión nueva y acceso a los cambios. */
    fun dialogo(act: Activity, tema: Int) {
        val inst = instalada(act)
        val rels = guardadas(act)
        val esta = rels.firstOrNull { mismaVersion(it.tag, inst) }
        val ult = rels.firstOrNull()
        val n = nueva(act)
        val msg = buildString {
            append("Versión instalada: $inst\n")
            append(when {
                esPrueba(inst) -> "Compilación de prueba (no avisa versiones nuevas)."
                esta != null && esta.fecha.isNotBlank() -> "Publicada el ${fecha(esta.fecha)}"
                esta != null -> "Publicada en GitHub."
                rels.isEmpty() -> "Fecha no disponible (requiere conexión)."
                else -> "Esta versión no figura en las Releases de GitHub."
            })
            if (ult != null) append("\nMás reciente en GitHub: ${ult.tag}${cuando(ult)}")
            if (n != null) append("\n\nHay una versión nueva. Tocá «Descargar e instalar»: se baja dentro de la app y " +
                "al terminar se abre el instalador de Android (los recordatorios se conservan).")
        }
        val b = AlertDialog.Builder(act, tema)
            .setTitle("Versión")
            .setMessage(msg)
            .setNeutralButton("Changelog") { _, _ -> changelog(act, tema) }
        if (n != null) b.setPositiveButton("Descargar e instalar ${n.tag}") { _, _ -> Actualizador.descargar(act, n) }
            .setNegativeButton("Cerrar", null)
        else b.setPositiveButton("Cerrar", null)
        b.show()
    }

    /** Notas vacías o genéricas (las primeras versiones, subidas a mano): se agrupan en una sola línea. */
    private fun sinDetalle(r: Rel) = r.notas.isBlank() || r.notas.trim().startsWith("Compilación automática")

    fun textoChangelog(ctx: Context): String {
        val inst = instalada(ctx)
        val rels = guardadas(ctx)
        if (rels.isEmpty()) return "Sin datos todavía (requiere conexión)."
        val bloques = mutableListOf<String>()
        var i = 0
        while (i < rels.size) {
            val r = rels[i]
            if (sinDetalle(r) && r.fecha.isNotBlank()) {
                var j = i
                while (j + 1 < rels.size && sinDetalle(rels[j + 1])) j++
                if (j > i) {
                    val grupo = rels.subList(i, j + 1)
                    val laInstalada = grupo.any { mismaVersion(it.tag, inst) }
                    bloques += "${rels[j].tag} a ${r.tag}" + (if (laInstalada) " (incluye la instalada)" else "") +
                        " · del ${fecha(rels[j].fecha).take(10)} al ${fecha(r.fecha).take(10)}\nPrimeras versiones (sin detalle de cambios)."
                    i = j + 1
                    continue
                }
            }
            bloques += r.tag + (if (mismaVersion(r.tag, inst)) " (la instalada)" else "") + cuando(r).replace(" (", " · ").removeSuffix(")") +
                (if (!sinDetalle(r)) "\n" + r.notas.trim() else "")
            i++
        }
        val ult = rels.first()
        return "Instalada: $inst · Más reciente: ${ult.tag}\n\n" + bloques.joinToString("\n\n")
    }

    fun changelog(act: Activity, tema: Int) {
        val n = nueva(act)
        val b = AlertDialog.Builder(act, tema)
            .setTitle("Changelog (Releases de GitHub)")
            .setMessage(textoChangelog(act))
            .setNeutralButton("Ver en GitHub") { _, _ -> abrirWeb(act, "https://github.com/$REPO/releases") }
        if (n != null) b.setPositiveButton("Descargar e instalar ${n.tag}") { _, _ -> Actualizador.descargar(act, n) }
            .setNegativeButton("Cerrar", null)
        else b.setPositiveButton("Cerrar", null)
        b.show()
    }
}

/**
 * Descarga el instalador dentro de la app (DownloadManager, con progreso en la bandeja) y, al terminar,
 * abre el instalador de Android; si la app no está a la vista, deja una notificación «Tocá para instalar».
 * Android siempre pide confirmar la instalación; la primera vez pide además permitir «Instalar apps desconocidas»
 * para Recordatorios. Si algo falla, se baja con el navegador.
 */
object Actualizador {
    private const val PREFS = "actualizador"
    private const val MIME = "application/vnd.android.package-archive"
    private const val CANAL = "versiones_v1"
    private const val ID_NOTIF = 7_000_002

    /** Pantallas de la app a la vista (lo mantiene ActividadBase). */
    @Volatile var visibles = 0

    /** Consulta GitHub y descarga la versión más reciente (desde la notificación o desde Ajustes). */
    fun descargarUltima(act: Activity) {
        Toast.makeText(act, "Buscando la última versión…", Toast.LENGTH_SHORT).show()
        VersionGitHub.consultar(act, forzar = true) {
            if (act.isFinishing) return@consultar
            val ult = VersionGitHub.guardadas(act).firstOrNull()
            if (ult == null) { VersionGitHub.abrirWeb(act, VersionGitHub.LINK_ULTIMA); return@consultar }
            descargar(act, ult)
        }
    }

    fun descargar(act: Activity, r: VersionGitHub.Rel) {
        VersionGitHub.quitarNotificacion(act)
        val url = r.apk ?: VersionGitHub.apkDe(r.tag)
        if (!act.packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(act, act.temaDialogo())
                .setTitle("Permitir instalar la actualización")
                .setMessage("Para instalar ${r.tag} desde la app, Android pide habilitar «Permitir de esta fuente» " +
                    "para Recordatorios (una sola vez). Habilitalo, volvé con «Atrás» y tocá de nuevo «Descargar e instalar».\n\n" +
                    "También podés bajarla con el navegador y abrir el archivo al terminar.")
                .setPositiveButton("Habilitar") { _, _ ->
                    runCatching {
                        act.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${act.packageName}")))
                    }.onFailure { VersionGitHub.abrirWeb(act, url) }
                }
                .setNeutralButton("Con el navegador") { _, _ -> VersionGitHub.abrirWeb(act, url) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        val ok = runCatching {
            val nombre = "recordatorios-${r.tag.removePrefix("v")}.apk"
            // Si quedó un archivo de otra descarga con el mismo nombre, DownloadManager le cambiaría el nombre.
            act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { File(it, nombre).delete() }
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle("Recordatorios ${r.tag}")
                .setDescription("Descargando la versión nueva")
                .setMimeType(MIME)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(act, Environment.DIRECTORY_DOWNLOADS, nombre)
            val id = act.getSystemService(DownloadManager::class.java).enqueue(req)
            act.getSharedPreferences(PREFS, 0).edit().putLong("id", id).putString("tag", r.tag).putString("url", url).apply()
        }.isSuccess
        if (ok) Toast.makeText(act, "Descargando ${r.tag}… Al terminar se abre el instalador.", Toast.LENGTH_LONG).show()
        else VersionGitHub.abrirWeb(act, url)
    }

    /** Lo llama el receptor de DOWNLOAD_COMPLETE. */
    fun terminada(ctx: Context, id: Long) {
        val p = ctx.getSharedPreferences(PREFS, 0)
        if (id < 0 || id != p.getLong("id", -1)) return
        val tag = p.getString("tag", "") ?: ""
        val url = p.getString("url", null) ?: VersionGitHub.LINK_ULTIMA
        val dm = ctx.getSystemService(DownloadManager::class.java)
        val exito = runCatching {
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
            }
        }.getOrDefault(false)
        val uri = if (exito) runCatching { dm.getUriForDownloadedFile(id) }.getOrNull() else null
        if (uri == null) {
            notificar(ctx, "No se pudo descargar $tag", "Tocá para bajarla con el navegador.",
                Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            return
        }
        val instalar = Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Con la app a la vista se abre el instalador directamente; si no, Android no deja abrir pantallas: aviso.
        if (visibles > 0 && runCatching { ctx.startActivity(instalar) }.isSuccess) return
        notificar(ctx, "Recordatorios $tag descargada", "Tocá para instalarla (los recordatorios se conservan).", instalar)
    }

    private fun notificar(ctx: Context, titulo: String, texto: String, intent: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CANAL, "Versiones nuevas", NotificationManager.IMPORTANCE_DEFAULT)
            .apply { description = "Aviso cuando hay una versión nueva de la app para instalar" })
        val pi = PendingIntent.getActivity(ctx, 7003, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(ctx, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID_NOTIF, n) }
    }

    /** Después de actualizar: borra los instaladores bajados y el aviso de «descargada». */
    fun limpiar(ctx: Context) {
        runCatching {
            ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()
                ?.filter { it.name.startsWith("recordatorios") && it.name.endsWith(".apk") }?.forEach { it.delete() }
            ctx.getSystemService(NotificationManager::class.java).cancel(ID_NOTIF)
        }
        VersionGitHub.quitarNotificacion(ctx)
    }
}

/** Revisión periódica de versión nueva (alarma inexacta, dos veces por día). */
class VersionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val pendiente = goAsync()
        Thread {
            runCatching { VersionGitHub.revisarEnSegundoPlano(ctx.applicationContext) }
            pendiente.finish()
        }.start()
    }
}

/** Fin de una descarga de DownloadManager (Android la envía solo a esta app). */
class DescargaReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        Actualizador.terminada(ctx, intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1))
    }
}
