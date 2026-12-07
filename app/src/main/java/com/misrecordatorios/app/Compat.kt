package com.misrecordatorios.app

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.telephony.SmsManager

/**
 * Compatibilidad con Android 10 a 13 (la app mínima es Android 10, API 29).
 * Cada función usa la API moderna cuando existe y, en versiones viejas, el equivalente
 * (o asume "permitido" cuando ese permiso todavía no existía). En Android 14+ el
 * comportamiento es exactamente el mismo que antes.
 */
object Compat {
    /** Alarmas exactas: el permiso existe desde Android 12 (API 31); antes siempre se podía. */
    fun alarmasExactas(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    /** Pantalla completa: el permiso se puede revocar desde Android 14 (API 34); antes siempre estaba. */
    fun pantallaCompleta(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()

    /** El permiso de notificaciones se pide desde Android 13 (API 33); antes viene activado. */
    fun pedirNotificaciones(act: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            act.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    /** SmsManager como servicio del sistema existe desde Android 12 (API 31). */
    fun sms(ctx: Context): SmsManager =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) ctx.getSystemService(SmsManager::class.java)
        else @Suppress("DEPRECATION") SmsManager.getDefault()

    /** El tema por app del sistema (UiModeManager.setApplicationNightMode) existe desde Android 12 (API 31). */
    val temaPorSistema get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** En Android 10 y 11: aplica el tema claro/oscuro elegido en Ajustes a la pantalla que se crea. */
    fun contextoConTema(base: Context): Context {
        if (temaPorSistema) return base
        val noche = when (Apariencia.modo(base)) {
            Apariencia.CLARO -> Configuration.UI_MODE_NIGHT_NO
            Apariencia.OSCURO -> Configuration.UI_MODE_NIGHT_YES
            else -> return base
        }
        val conf = Configuration(base.resources.configuration)
        conf.uiMode = (conf.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or noche
        return base.createConfigurationContext(conf)
    }
}

/**
 * Base de todas las pantallas. En Android 12+ no cambia nada (el sistema aplica el tema).
 * En Android 10 y 11 aplica el tema elegido y, si se cambió en Ajustes, redibuja la pantalla al volver.
 */
abstract class ActividadBase : Activity() {
    private var temaAplicado: String? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(Compat.contextoConTema(base))
        if (!Compat.temaPorSistema) temaAplicado = Apariencia.modo(base)
    }

    override fun onResume() {
        super.onResume()
        Actualizador.visibles++
        if (!Compat.temaPorSistema && temaAplicado != null && temaAplicado != Apariencia.modo(this)) recreate()
    }

    override fun onPause() {
        super.onPause()
        Actualizador.visibles = (Actualizador.visibles - 1).coerceAtLeast(0)
    }
}
