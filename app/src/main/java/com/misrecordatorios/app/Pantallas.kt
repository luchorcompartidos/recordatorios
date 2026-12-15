package com.misrecordatorios.app

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.app.KeyguardManager
import android.widget.ImageView
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.content.res.Configuration
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalTime
import android.text.InputType
import android.view.ContextThemeWrapper
import android.widget.ScrollView
import java.time.ZonedDateTime

/** "Dar por Cumplida" con confirmación. */
fun Activity.confirmarCumplir(id: Int, alTerminar: () -> Unit) {
    val r = Repositorio.obtener(this, id) ?: return
    val repite = r.activo && r.repeticion != Repeticion.NINGUNA && r.pospuestoHasta == 0L
    AlertDialog.Builder(this, temaDialogo())
        .setTitle("Dar por Cumplida")
        .setMessage("¿Dar por cumplida «${r.titulo}»" +
            (if (repite) " (ocurrencia del ${Formato.completo(r.proxima)})? El recordatorio sigue desde la próxima ocurrencia."
             else "?"))
        .let { b ->
            fun cumplir(aTiempo: Boolean) {
                val c = Estados.cumplir(this, id, aTiempo)
                if (c != null) Toast.makeText(this,
                    if (c.cumplidoVencido) "Cumplida (fuera de término): pasa a Cumplidos → Vencidos" else "Cumplida: pasa a Cumplidos",
                    Toast.LENGTH_LONG).show()
                alTerminar()
            }
            // Si ya pasó el día del vencimiento, se puede registrar como hecha a tiempo (se cargó con demora).
            val ocurrencia = Estados.ocurrenciaACumplir(r)
            val tarde = java.time.LocalDate.now().isAfter(Calculo.zdt(ocurrencia).toLocalDate())
            if (tarde) {
                b.setMessage("«${r.titulo}» vencía el ${Formato.completo(ocurrencia)}. ¿La hiciste a tiempo y la estás " +
                    "registrando ahora, o la cumpliste tarde?" + (if (repite) " El recordatorio sigue desde la próxima ocurrencia." else ""))
                b.setPositiveButton("La hice a tiempo") { _, _ -> cumplir(true) }
                b.setNeutralButton("La cumplí tarde") { _, _ -> cumplir(false) }
            } else b.setPositiveButton("Dar por Cumplida") { _, _ -> cumplir(false) }
            b
        }
        .setNegativeButton("Cancelar", null)
        .show()
}

fun Activity.confirmarBorrado(r: Recordatorio, alTerminar: () -> Unit) {
    AlertDialog.Builder(this)
        .setTitle("Borrar recordatorio")
        .setMessage("¿Borrar «${r.titulo}»?")
        .setPositiveButton("Borrar") { _, _ -> Programador.borrar(this, r.id); alTerminar() }
        .setNegativeButton("Cancelar", null)
        .show()
}

/** Diálogos con la paleta de la app; claro u oscuro según el tema activo (values / values-night). */
fun Activity.temaDialogo(): Int = R.style.DialogoApp

/** Aplica la posposición y avisa hasta cuándo quedó. */
fun Activity.aplicarPosponer(id: Int, codigo: String): Boolean {
    val momento = Programador.posponer(this, id, codigo)
    val texto = if (momento != null) "Pospuesto hasta el " + Formato.completo(momento)
                else "No se pudo posponer: " + Programador.motivo
    Toast.makeText(this, texto, Toast.LENGTH_LONG).show()
    return momento != null
}

/** Set completo de opciones + "Personalizado…". [alCerrar] recibe true si se pospuso. */
fun Activity.elegirPosponer(id: Int, alCerrar: (Boolean) -> Unit) {
    val opciones = Posposicion.OPCIONES
    val textos = (opciones.map { it.texto } + "Personalizado…").toTypedArray()
    var pospuesto = false
    var sigue = false
    AlertDialog.Builder(this, temaDialogo())
        .setTitle("Posponer")
        .setItems(textos) { _, i ->
            if (i == opciones.size) {
                sigue = true
                elegirPersonalizado(id, alCerrar)
            } else {
                pospuesto = aplicarPosponer(id, opciones[i].codigo)
            }
        }
        .setNegativeButton("Cancelar", null)
        .setOnDismissListener { if (!sigue) alCerrar(pospuesto) }
        .show()
}

fun Activity.elegirPersonalizado(id: Int, alCerrar: (Boolean) -> Unit) {
    var sigue = false
    AlertDialog.Builder(this, temaDialogo())
        .setTitle("Personalizado")
        .setItems(arrayOf("Fecha y hora puntuales", "Plazo (número y unidad)")) { _, i ->
            sigue = true
            if (i == 0) elegirFechaHora(id, alCerrar) else elegirPlazo(id, alCerrar)
        }
        .setNegativeButton("Cancelar", null)
        .setOnDismissListener { if (!sigue) alCerrar(false) }
        .show()
}

private fun Activity.elegirFechaHora(id: Int, alCerrar: (Boolean) -> Unit) {
    val ahora = ZonedDateTime.now()
    var fechaElegida = false
    val dp = DatePickerDialog(this, temaDialogo(), { _, a, m, d ->
        fechaElegida = true
        // La hora arranca en la última usada en "Personalizado"; si es hoy y esa hora ya pasó, en la actual.
        val fecha = LocalDate.of(a, m + 1, d)
        val horaActual = LocalTime.now().withSecond(0).withNano(0)
        val ultima = Ajustes.ultimaHora(this)
        val inicial = if (ultima == null || (fecha == LocalDate.now() && !ultima.isAfter(horaActual))) horaActual else ultima
        fun pedirHora(desde: LocalTime) {
            elegirHora(desde, alCancelar = { alCerrar(false) }) { t ->
                val ms = ZonedDateTime.of(fecha, t, ahora.zone).toInstant().toEpochMilli()
                if (ms <= System.currentTimeMillis()) {
                    Toast.makeText(this, "Esa hora ya pasó. Elegí una hora futura.", Toast.LENGTH_LONG).show()
                    pedirHora(t)   // vuelve a mostrar el selector en lugar de fallar
                } else {
                    Ajustes.guardarUltimaHora(this, t)
                    alCerrar(aplicarPosponer(id, "t:$ms"))
                }
            }
        }
        pedirHora(inicial)
    }, ahora.year, ahora.monthValue - 1, ahora.dayOfMonth)
    dp.datePicker.minDate = System.currentTimeMillis() - 1000
    dp.setOnDismissListener { if (!fechaElegida) alCerrar(false) }
    dp.show()
}

private fun Activity.elegirPlazo(id: Int, alCerrar: (Boolean) -> Unit) {
    val c = ContextThemeWrapper(this, temaDialogo())
    val margen = (20 * resources.displayMetrics.density).toInt()
    val unidades = listOf("Minutos" to "m", "Horas" to "h", "Días" to "d",
        "Semanas" to "w", "Meses" to "M", "Años" to "y")
    val (ultimoN, ultimaU) = Ajustes.ultimoPlazo(this)
    val numero = EditText(c).apply {
        inputType = InputType.TYPE_CLASS_NUMBER
        setText(ultimoN.toString())
        setSelectAllOnFocus(true)
    }
    val unidad = Spinner(c).apply {
        adapter = ArrayAdapter(c, android.R.layout.simple_spinner_dropdown_item, unidades.map { it.first })
        setSelection(unidades.indexOfFirst { it.second == ultimaU }.coerceAtLeast(0))
    }
    val caja = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(margen, margen / 2, margen, 0)
        addView(numero, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(unidad, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
    }
    var listo = false
    AlertDialog.Builder(this, temaDialogo())
        .setTitle("Posponer durante")
        .setView(caja)
        .setPositiveButton("Posponer") { _, _ ->
            listo = true
            val n = numero.text.toString().toIntOrNull()
            if (n == null || n <= 0 || n > 10_000) {
                Toast.makeText(this, "Ingresá un número entre 1 y 10000", Toast.LENGTH_LONG).show()
                alCerrar(false)
            } else {
                val u = unidades[unidad.selectedItemPosition].second
                Ajustes.guardarUltimoPlazo(this, n, u)
                alCerrar(aplicarPosponer(id, "$u:$n"))
            }
        }
        .setNegativeButton("Cancelar", null)
        .setOnDismissListener { if (!listo) alCerrar(false) }
        .show()
}

const val EXTRA_PERSONALIZADO = "personalizado"

/** Ventanita que se abre desde "Posponer…" (o "Posponer personalizado…") en la notificación. */
class PosponerActivity : ActividadBase() {
    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        val id = intent.getIntExtra(Programador.EXTRA_ID, -1)
        if (intent.getBooleanExtra(EXTRA_PERSONALIZADO, false)) elegirPersonalizado(id) { finish() }
        else elegirPosponer(id) { finish() }
    }
}

/** Pantalla de alarma: aparece sobre la pantalla bloqueada. */
class AlarmaActivity : ActividadBase() {
    private var recId = -1   // id del recordatorio (no confundir con el id de una vista)

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setContentView(R.layout.activity_alarma)
        cargar(intent)
    }

    override fun onNewIntent(nuevo: Intent) {
        super.onNewIntent(nuevo)
        setIntent(nuevo)
        cargar(nuevo)
    }

    private fun cargar(i: Intent) {
        recId = i.getIntExtra(Programador.EXTRA_ID, -1)
        val r = Repositorio.obtener(this, recId) ?: run { finish(); return }
        findViewById<TextView>(R.id.alHora).text = Formato.hora(System.currentTimeMillis())
        findViewById<TextView>(R.id.alTitulo).text = r.titulo
        val pospuesta = Notificador.esPospuesta(this, recId)
        val nota = if (pospuesta) "{\"Original Vencido\"}" + (if (r.nota.isBlank()) "" else "\n" + r.nota) else r.nota
        findViewById<TextView>(R.id.alNota).apply {
            text = nota
            visibility = if (nota.isBlank()) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.alWhatsapp).apply {
            val wa = Envios.destinatarios(this@AlarmaActivity, r).filter { it.modo.whatsapp }
            visibility = if (wa.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                Registro.anotar(this@AlarmaActivity, "#$recId botón WhatsApp de la pantalla completa")
                Notificador.silenciar(this@AlarmaActivity, recId)
                startActivity(Envios.intentWhatsapp(this@AlarmaActivity, recId, Envios.AHORA, pospuesta, wa.map { it.id }))
            }
        }
        val callar = findViewById<Button>(R.id.alCallar)
        callar.isEnabled = true
        callar.text = "Callar"
        callar.setOnClickListener {
            Notificador.silenciar(this, recId)
            callar.isEnabled = false
            callar.text = "Silenciada"
        }
        findViewById<Button>(R.id.alHecho).setOnClickListener {
            Notificador.quitar(this, recId)
            Estados.marcarRevisar(this, recId)
            finish()
        }
        val rapido = Ajustes.posponerRapido(this)
        findViewById<Button>(R.id.alPosponer5).apply {
            text = Posposicion.textoBoton(rapido)
            setOnClickListener {
                if (rapido == Posposicion.PERSONALIZADO) elegirPersonalizado(recId) { pospuesto -> if (pospuesto) finish() }
                else if (aplicarPosponer(recId, rapido)) finish()
            }
        }
        findViewById<Button>(R.id.alPosponerOtro).setOnClickListener {
            elegirPosponer(recId) { pospuesto -> if (pospuesto) finish() }
        }
        findViewById<Button>(R.id.alEditar).setOnClickListener {
            Notificador.silenciar(this, recId)
            conDesbloqueo {
                startActivity(Intent(this, EditarActivity::class.java).putExtra(Programador.EXTRA_ID, recId))
                finish()
            }
        }
        findViewById<Button>(R.id.alCerrar).setOnClickListener {
            Notificador.silenciar(this, recId)   // la notificación queda en la bandeja, sin sonido
            finish()
        }
    }
}

/** Cada cuánto se busca una versión nueva mientras la lista queda abierta (ESTANDAR-VERSIONES.md). */
private const val CADA_30_MIN = 30 * 60_000L

/** Pantalla principal: lista de recordatorios. */
class MainActivity : ActividadBase() {
    private lateinit var lista: LinearLayout
    private lateinit var aviso: TextView

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        setContentView(R.layout.activity_main)
        lista = findViewById(R.id.lista)
        findViewById<Button>(R.id.btnSms).setOnClickListener {
            val suspendidos = SuspensionSms.activa(this)
            AlertDialog.Builder(this, temaDialogo())
                .setTitle(if (suspendidos) "Reanudar SMS" else "Suspender/Anular SMS")
                .setMessage(if (suspendidos)
                    "Se vuelven a permitir los SMS, pero se arranca de cero: los recordatorios afectados por la " +
                        "suspensión siguen SIN SMS. Para que uno vuelva a enviarlos, editalo y desmarcá «Anular envío de SMS». " +
                        "Los recordatorios nuevos usan SMS según cada contacto."
                else
                    "Se anulan los SMS de todos los recordatorios vigentes (los programados dejan de existir) y no se " +
                        "envía ningún SMS mientras dure la suspensión, tampoco al crear o editar. WhatsApp sigue igual.")
                .setPositiveButton(if (suspendidos) "Reanudar" else "Suspender/Anular") { _, _ ->
                    if (suspendidos) SuspensionSms.reanudar(this) else SuspensionSms.suspender(this)
                    actualizarSms()
                    mostrarLista()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
        findViewById<Button>(R.id.btnFiltro).setOnClickListener { elegirFiltro() }
        findViewById<Button>(R.id.btnSecciones).setOnClickListener { alternarGrupo(SECCIONES) }
        findViewById<Button>(R.id.btnSubsecciones).setOnClickListener { alternarGrupo(SUBSECCIONES) }
        findViewById<Button>(R.id.btnAcciones).setOnClickListener { accionesSeleccion() }
        findViewById<Button>(R.id.btnCancelarSeleccion).setOnClickListener { salirSeleccion() }
        findViewById<Button>(R.id.btnOrden).setOnClickListener { elegirOrden() }
        // Un solo control de notas: la etiqueta muestra la acción que se va a ejecutar.
        findViewById<Button>(R.id.btnNotas).setOnClickListener {
            if (todasNotasOcultas()) guardarColapsadas(emptySet())
            else { guardarColapsadas(idsConNota()); expandidas.clear() }
            mostrarLista()
        }
        // Pestañas
        findViewById<View>(R.id.tabPendientes).setOnClickListener { elegirPestania("pendientes") }
        findViewById<View>(R.id.tabRecordatorios).setOnClickListener { elegirPestania("recordatorios") }
        findViewById<Button>(R.id.btnNuevoPendiente).setOnClickListener {
            startActivity(Intent(this, PendienteActivity::class.java))
        }
        aviso = findViewById(R.id.aviso)
        // Diseño "Agenda": el encabezado propio (mes + Ajustes) reemplaza la barra superior.
        actionBar?.hide()
        findViewById<View>(R.id.btnAjustes).setOnClickListener { startActivity(Intent(this, AjustesActivity::class.java)) }
        findViewById<View>(R.id.btnSemSig).setOnClickListener { moverSemana(+1) }
        findViewById<View>(R.id.btnSemAnt).setOnClickListener { moverSemana(-1) }
        // Deslizar la tira con el dedo: hacia la izquierda avanza, hacia la derecha vuelve.
        val gestos = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true
            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                val dx = e2.x - (e1?.x ?: e2.x)
                if (kotlin.math.abs(dx) < 80 || kotlin.math.abs(vx) < kotlin.math.abs(vy)) return false
                moverSemana(if (dx < 0) +1 else -1); return true
            }
        })
        toqueSemana = android.view.View.OnTouchListener { _, ev -> gestos.onTouchEvent(ev); false }
        findViewById<View>(R.id.semana).setOnTouchListener { _, ev -> gestos.onTouchEvent(ev) }
        findViewById<Button>(R.id.btnNuevo).setOnClickListener {
            startActivity(Intent(this, EditarActivity::class.java))
        }
        Notificador.crearCanales(this)
        Contactos.cargarTachado(this)
        Compat.pedirNotificaciones(this)
        VersionGitHub.programarRevision(this)
        if (estado == null) ofrecerCarpetaInicial()
        atenderDescarga(intent)
    }

    override fun onNewIntent(nuevo: Intent) {
        super.onNewIntent(nuevo)
        setIntent(nuevo)
        atenderDescarga(nuevo)
    }

    /** Desde la notificación «Hay una versión nueva»: descarga la última e instala. */
    private fun atenderDescarga(i: Intent?) {
        if (i == null || !i.getBooleanExtra(VersionGitHub.EXTRA_DESCARGAR, false)) return
        i.removeExtra(VersionGitHub.EXTRA_DESCARGAR)
        Actualizador.descargarUltima(this)
    }

    @Deprecated("API de plataforma")
    override fun onActivityResult(codigo: Int, resultado: Int, datos: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(codigo, resultado, datos)
        if (codigo == PEDIDO_CARPETA && resultado == RESULT_OK) datos?.data?.let { carpetaElegida(it) { mostrarLista() } }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Ajustes")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == 1) { startActivity(Intent(this, AjustesActivity::class.java)); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun actualizarSms() {
        val suspendidos = SuspensionSms.activa(this)
        findViewById<TextView>(R.id.avisoSms).visibility = if (suspendidos) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnSms).apply {
            text = if (suspendidos) "Reanudar SMS" else "Suspender/Anular SMS"
            setTextColor(getColor(if (suspendidos) R.color.rojo else R.color.sms_texto))
        }
    }

    override fun onResume() {
        super.onResume()
        // Si la app se detuvo a la fuerza, Android borra sus alarmas: al abrirla se vuelven a programar todas.
        Programador.reprogramarTodos(this, margenMs = 2 * 60_000L, registrar = false)
        mostrarPendientes()
        actualizarPestanias()
        actualizarSms()
        revisarPermisos()
        mostrarLista()
        mostrarAvisoVersion()
        // Versión nueva: al abrir y al volver (como mucho cada 10 min) y cada 30 min mientras la lista está a la vista.
        VersionGitHub.consultar(this) { if (!isFinishing) mostrarAvisoVersion() }
        relojVersion.removeCallbacks(consultaPeriodica)
        relojVersion.postDelayed(consultaPeriodica, CADA_30_MIN)
    }

    override fun onPause() {
        relojVersion.removeCallbacks(consultaPeriodica)
        super.onPause()
    }

    private val relojVersion = Handler(Looper.getMainLooper())
    private val consultaPeriodica = object : Runnable {
        override fun run() {
            VersionGitHub.consultar(this@MainActivity) { if (!isFinishing) mostrarAvisoVersion() }
            relojVersion.postDelayed(this, CADA_30_MIN)
        }
    }

    /** Franja "Hay una versión nueva": tocarla descarga e instala; mantenerla presionada muestra el detalle. */
    private fun mostrarAvisoVersion() {
        val v = findViewById<TextView>(R.id.avisoVersion)
        val n = VersionGitHub.nueva(this)
        if (n == null) { v.visibility = View.GONE; return }
        v.text = "Hay una versión nueva (${n.tag}; tenés la ${VersionGitHub.instalada(this)}). " +
            "Tocá acá para descargarla e instalarla."
        v.visibility = View.VISIBLE
        v.setOnClickListener { Actualizador.descargar(this, n) }
        v.setOnLongClickListener { VersionGitHub.dialogo(this, temaDialogo()); true }
    }

    override fun onRequestPermissionsResult(codigo: Int, permisos: Array<out String>, resultados: IntArray) {
        super.onRequestPermissionsResult(codigo, permisos, resultados)
        revisarPermisos()
    }

    private fun revisarPermisos() {
        val nm = getSystemService(NotificationManager::class.java)
        when {
            !nm.areNotificationsEnabled() -> mostrarAviso("Las notificaciones están desactivadas. Tocá acá para activarlas.") {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            !Compat.alarmasExactas(this) -> mostrarAviso("Falta el permiso de alarmas exactas. Tocá acá para habilitarlo.") {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
            usaAlarmas() && !Compat.pantallaCompleta(this) ->
                mostrarAviso("Para que las alarmas aparezcan a pantalla completa falta un permiso. Tocá acá para habilitarlo.") {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                }
            getSystemService(ActivityManager::class.java).isBackgroundRestricted ->
                mostrarAviso("La batería de la app está en modo «Restringido» y los recordatorios pueden no sonar. " +
                    "Tocá acá y en «Batería» elegí «Optimizado» o «Sin restricciones».") {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            else -> aviso.visibility = View.GONE
        }
    }

    private fun usaAlarmas() =
        Ajustes.alarmaPorDefecto(this) || Repositorio.todos(this).any { it.alarma && it.activo }

    private fun mostrarAviso(texto: String, alTocar: () -> Unit) {
        aviso.text = texto
        aviso.visibility = View.VISIBLE
        aviso.setOnClickListener { alTocar() }
    }

    private fun mostrarLista() {
        lista.removeAllViews()
        armarSemana()
        val todos = Repositorio.todos(this)
        if (todos.isEmpty()) {
            agregarTitulo("No hay recordatorios. Tocá «Nuevo recordatorio» para crear uno.")
            return
        }
        actualizarFiltroYOrden()
        val rango = rangoFiltro()
        val visibles = if (rango == null) todos else todos.filter { Calculo.ocurreEntre(it, rango.first, rango.second) }
        if (visibles.isEmpty()) { agregarTitulo("No hay recordatorios para ese período."); return }
        val enJuego = visibles.filter { !it.archivado && !it.cumplido }
        val proximos = ordenar(enJuego.filter { it.activo }) { it.proxima }
        val pospuestos = ordenar(enJuego.filter { it.pospuestoHasta > 0 }) { it.pospuestoHasta }
        val vencidos = ordenar(enJuego.filter { !it.activo && it.pospuestoHasta == 0L }) { it.proxima }
        val cumplidos = visibles.filter { !it.archivado && it.cumplido }
        val cumplidosATiempo = ordenar(cumplidos.filter { !it.cumplidoVencido }) { it.ocurrencia }
        val cumplidosVencidos = ordenar(cumplidos.filter { it.cumplidoVencido }) { it.ocurrencia }
        val archivados = ordenar(visibles.filter { it.archivado }) { it.proxima }

        if (seccion("proximos", "Próximos", proximos.size + pospuestos.size, color = R.color.acento)) {
            agregarProximos(proximos)
            if (pospuestos.isNotEmpty() && seccion("pospuestos", "Pospuestos", pospuestos.size, sub = true, color = R.color.chip_alarma))
                pospuestos.forEach { agregarItem(it, pospuesto = true, tono = R.color.chip_alarma) }
        }
        if (seccion("vencidos", "Vencidos", vencidos.size, color = R.color.rojo))
            vencidos.forEach { agregarItem(it, tono = R.color.rojo, fondo = R.color.rojo_suave) }
        if (seccion("cumplidos", "Cumplidos", cumplidos.size, color = R.color.chip_cont)) {
            cumplidosATiempo.forEach { agregarItem(it, tono = R.color.chip_cont, gris = !Estados.cumplidoEncendido(it, todos)) }
            if (cumplidosVencidos.isNotEmpty() && seccion("cumplidos_vencidos", "Vencidos", cumplidosVencidos.size, sub = true, color = R.color.texto3))
                cumplidosVencidos.forEach { agregarItem(it, tono = R.color.rojo, gris = true) }
        }
        if (seccion("archivados", "Archivados", archivados.size, color = R.color.texto3))
            archivados.forEach { agregarItem(it, tono = R.color.texto3, gris = true) }
        actualizarSeleccion()
        findViewById<Button>(R.id.btnNotas).apply {
            text = if (todasNotasOcultas()) "Mostrar notas" else "Ocultar notas"
            marcarChip(this, todasNotasOcultas())
        }
    }

    // ---------- Diseño "Agenda": próximos agrupados por día y tira de la semana ----------
    private val locAr = java.util.Locale.forLanguageTag("es-AR")

    /** Próximos: si el orden es por fecha, se agrupan por día con la línea de tiempo; si no, lista simple. */
    private fun agregarProximos(proximos: List<Recordatorio>) {
        val porFecha = vista().getString("orden", "fecha_asc")!!.startsWith("fecha")
        if (!porFecha) { proximos.forEach { agregarItem(it) }; return }
        val zona = java.time.ZoneId.systemDefault()
        val grupos = proximos.groupBy { java.time.Instant.ofEpochMilli(it.proxima).atZone(zona).toLocalDate() }
        grupos.forEach { (dia, items) ->
            agregarDia(dia)
            items.forEachIndexed { i, r -> agregarItem(r, conHora = true, conLinea = i < items.size - 1) }
        }
    }

    private fun textoDia(dia: LocalDate): String {
        val hoy = LocalDate.now()
        val nombre = dia.format(java.time.format.DateTimeFormatter.ofPattern(
            if (dia.year == hoy.year) "EEEE d 'de' MMMM" else "EEEE d 'de' MMMM yyyy", locAr))
        return when (dia) {
            hoy -> "Hoy · $nombre"
            hoy.plusDays(1) -> "Mañana · $nombre"
            else -> nombre.replaceFirstChar { it.titlecase(locAr) }
        }
    }

    private fun agregarDia(dia: LocalDate) {
        val v = layoutInflater.inflate(R.layout.item_titulo, lista, false) as TextView
        v.text = textoDia(dia)
        v.textSize = 14f
        v.setPadding(v.paddingLeft, (10 * resources.displayMetrics.density).toInt(), v.paddingRight, v.paddingBottom)
        if (dia == LocalDate.now()) v.setTextColor(getColor(R.color.acento))
        lista.addView(v)
    }

    /**
     * Desplazamiento de la tira (en días desde hoy). 0 = vista inicial: 7 días desde hoy.
     * Desplazada: 6 días desde [inicioSemana] y, en el último lugar, el botón «Volver a Hoy».
     */
    private var inicioSemana = 0
    private var toqueSemana: android.view.View.OnTouchListener? = null

    private fun moverSemana(sentido: Int) {
        inicioSemana = when {
            sentido > 0 && inicioSemana == 0 -> 7          // después de los 7 días iniciales
            sentido > 0 -> inicioSemana + 6
            inicioSemana - 6 < 7 -> 0                        // vuelve a la vista inicial
            else -> inicioSemana - 6
        }
        armarSemana()
    }

    /** Tira de días: tocar un día filtra por ese día; tocarlo de nuevo vuelve a "Todos". */
    private fun armarSemana() {
        val cont = findViewById<LinearLayout>(R.id.semana)
        cont.removeAllViews()
        val hoy = LocalDate.now()
        val desplazada = inicioSemana > 0
        val cantidad = if (desplazada) 6 else 7
        val primero = hoy.plusDays(inicioSemana.toLong())
        val ultimo = primero.plusDays((cantidad - 1).toLong())
        val fMes = java.time.format.DateTimeFormatter.ofPattern(if (primero.year == hoy.year) "MMMM" else "MMMM yyyy", locAr)
        findViewById<TextView>(R.id.tvSemana).text = (if (primero.month == ultimo.month) primero.format(fMes)
            else primero.format(java.time.format.DateTimeFormatter.ofPattern("MMM", locAr)).trimEnd('.') + " – " + ultimo.format(fMes))
            .replaceFirstChar { it.titlecase(locAr) }
        findViewById<View>(R.id.btnSemAnt).apply { isEnabled = desplazada; alpha = if (desplazada) 1f else 0.35f }
        val f = vista().getString("filtro", "todos")
        val diaFiltro = if (f == "dia") LocalDate.ofEpochDay(vista().getLong("filtro_dia", hoy.toEpochDay())) else null
        val zona = java.time.ZoneId.systemDefault()
        val conAlgo = Repositorio.todos(this).filter { it.activo && !it.archivado && !it.cumplido }
            .map { java.time.Instant.ofEpochMilli(it.proxima).atZone(zona).toLocalDate() }.toSet()
        val letras = listOf("L", "M", "M", "J", "V", "S", "D")
        val finSemana = hoy.plusDays((7 - hoy.dayOfWeek.value).toLong())   // domingo de la semana en curso
        val d = resources.displayMetrics.density
        for (k in 0 until cantidad) {
            val dia = primero.plusDays(k.toLong())
            val i = inicioSemana + k   // días desde hoy
            val elegido = dia == diaFiltro || (f == "hoy" && i == 0) || (f == "manana" && i == 1)
            val celda = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER
                // Hoy > día elegido como filtro > día 1 del mes > resto de la semana en curso > días siguientes (gris).
                val enSemana = !dia.isAfter(finSemana)
                setBackgroundResource(when {
                    elegido -> R.drawable.dia_on
                    i == 0 -> R.drawable.dia_hoy
                    dia.dayOfMonth == 1 -> if (enSemana) R.drawable.dia_mes_semana else R.drawable.dia_mes
                    enSemana -> R.drawable.dia_semana
                    else -> R.drawable.dia_gris
                })
                minimumHeight = (60 * d).toInt()
                contentDescription = textoDia(dia)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (3 * d).toInt(); marginEnd = (3 * d).toInt()
                }
                isClickable = true
                setOnClickListener {
                    if (elegido) vista().edit().putString("filtro", "todos").apply()
                    else vista().edit().putString("filtro", "dia").putLong("filtro_dia", dia.toEpochDay()).apply()
                    mostrarLista()
                }
            }
            val colorTexto = getColor(when {
                elegido -> R.color.sobre_acento; i == 0 -> R.color.acento; dia.dayOfMonth == 1 -> R.color.chip_rep; else -> R.color.texto
            })
            celda.addView(TextView(this).apply {
                text = letras[dia.dayOfWeek.value - 1]; textSize = 11f
                setTextColor(if (elegido) colorTexto else getColor(R.color.texto2)); gravity = android.view.Gravity.CENTER
            })
            celda.addView(TextView(this).apply {
                text = dia.dayOfMonth.toString(); textSize = 16f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(colorTexto); gravity = android.view.Gravity.CENTER
            })
            celda.addView(View(this).apply {   // puntito: ese día hay recordatorios
                setBackgroundResource(R.drawable.punto)
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    if (dia in conAlgo) colorTexto else android.graphics.Color.TRANSPARENT)
                layoutParams = LinearLayout.LayoutParams((5 * d).toInt(), (5 * d).toInt()).apply { topMargin = (3 * d).toInt() }
            })
            celda.setOnTouchListener(toqueSemana)
            cont.addView(celda)
        }
        if (desplazada) cont.addView(LinearLayout(this).apply {   // último lugar: «Volver a Hoy»
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setBackgroundResource(R.drawable.dia_hoy)
            minimumHeight = (60 * d).toInt()
            contentDescription = "Volver a Hoy"
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (3 * d).toInt(); marginEnd = (3 * d).toInt()
            }
            isClickable = true
            setOnClickListener { inicioSemana = 0; armarSemana() }
            setOnTouchListener(toqueSemana)
            addView(TextView(this@MainActivity).apply {
                text = "↺"; textSize = 16f; setTextColor(getColor(R.color.acento)); gravity = android.view.Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = "Hoy"; textSize = 12f; setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.acento)); gravity = android.view.Gravity.CENTER
            })
        })
    }

    /** Chip "encendido" (relleno suave y texto del color principal) cuando algo modifica la vista de la lista. */
    private fun marcarChip(b: Button, activo: Boolean) {
        b.setBackgroundResource(if (activo) R.drawable.chip_activo else R.drawable.chip)
        b.setTextColor(getColor(if (activo) R.color.acento else R.color.texto))
    }

    /** Etiqueta de color (Alarma, repetición, contactos…). */
    private fun etiqueta(cont: LinearLayout, texto: String, fondo: Int, color: Int) {
        val d = resources.displayMetrics.density
        cont.addView(TextView(this).apply {
            text = texto; textSize = 11f; setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(color))
            setBackgroundResource(R.drawable.etiqueta)
            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(fondo))
            setPadding((10 * d).toInt(), (3 * d).toInt(), (10 * d).toInt(), (3 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = (6 * d).toInt() }
        })
        cont.visibility = View.VISIBLE
    }

    // ---------- Filtro por fechas y orden (se recuerdan) ----------
    private fun vista() = getSharedPreferences("vista", MODE_PRIVATE)
    private val FILTROS = listOf("todos" to "Todos", "hoy" to "Hoy", "manana" to "Mañana",
        "semana" to "Próximos 7 días", "dia" to "Elegir día…")
    private val ORDENES = listOf("fecha_asc" to "Fecha (más próxima primero)", "fecha_desc" to "Fecha (más lejana primero)",
        "titulo_az" to "Título (A-Z)", "titulo_za" to "Título (Z-A)",
        "nuevos" to "Creación (más nuevos primero)", "antiguos" to "Creación (más antiguos primero)")

    /** Desde/hasta (en ms) del filtro elegido, o null si se ven todos. */
    private fun rangoFiltro(): Pair<Long, Long>? {
        val hoy = LocalDate.now()
        val (desde, dias) = when (vista().getString("filtro", "todos")) {
            "hoy" -> hoy to 1L
            "manana" -> hoy.plusDays(1) to 1L
            "semana" -> hoy to 7L
            "dia" -> LocalDate.ofEpochDay(vista().getLong("filtro_dia", hoy.toEpochDay())) to 1L
            else -> return null
        }
        val zona = java.time.ZoneId.systemDefault()
        return desde.atStartOfDay(zona).toInstant().toEpochMilli() to
            desde.plusDays(dias).atStartOfDay(zona).toInstant().toEpochMilli() - 1
    }

    private fun textoFiltro(): String {
        val f = vista().getString("filtro", "todos")
        return if (f == "dia") {
            val d = LocalDate.ofEpochDay(vista().getLong("filtro_dia", LocalDate.now().toEpochDay()))
            Formato.fecha(d.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
        } else FILTROS.first { it.first == f }.second
    }

    private fun ordenar(l: List<Recordatorio>, fecha: (Recordatorio) -> Long): List<Recordatorio> =
        when (vista().getString("orden", "fecha_asc")) {
            "fecha_desc" -> l.sortedByDescending(fecha)
            "titulo_az" -> l.sortedBy { it.titulo.lowercase() }
            "titulo_za" -> l.sortedByDescending { it.titulo.lowercase() }
            "nuevos" -> l.sortedByDescending { it.id }
            "antiguos" -> l.sortedBy { it.id }
            else -> l.sortedBy(fecha)
        }

    private fun actualizarFiltroYOrden() {
        val f = vista().getString("filtro", "todos")
        findViewById<Button>(R.id.btnFiltro).apply { text = "⏷ Filtro: " + textoFiltro(); marcarChip(this, f != "todos") }
        findViewById<Button>(R.id.btnOrden).apply {
            val o = vista().getString("orden", "fecha_asc")
            text = if (o == "fecha_asc") "⇅ Orden" else "⇅ " + ORDENES.first { it.first == o }.second.substringBefore(" (")
            marcarChip(this, o != "fecha_asc")
        }
        findViewById<TextView>(R.id.avisoFiltro).apply {
            visibility = if (f == "todos") View.GONE else View.VISIBLE
            text = "Mostrando solo: ${textoFiltro()} · tocá para ver todos"
            setOnClickListener { vista().edit().putString("filtro", "todos").apply(); mostrarLista() }
        }
    }

    private fun elegirFiltro() {
        AlertDialog.Builder(this, temaDialogo())
            .setTitle("Filtrar por fecha")
            .setItems(FILTROS.map { it.second }.toTypedArray()) { _, i ->
                val clave = FILTROS[i].first
                if (clave == "dia") {
                    val hoy = LocalDate.now()
                    DatePickerDialog(this, temaDialogo(), { _, a, m, d ->
                        vista().edit().putString("filtro", "dia").putLong("filtro_dia", LocalDate.of(a, m + 1, d).toEpochDay()).apply()
                        mostrarLista()
                    }, hoy.year, hoy.monthValue - 1, hoy.dayOfMonth).show()
                } else {
                    vista().edit().putString("filtro", clave).apply()
                    mostrarLista()
                }
            }
            .show()
    }

    private fun elegirOrden() {
        val actual = ORDENES.indexOfFirst { it.first == vista().getString("orden", "fecha_asc") }
        AlertDialog.Builder(this, temaDialogo())
            .setTitle("Ordenar por")
            .setSingleChoiceItems(ORDENES.map { it.second }.toTypedArray(), actual) { d, i ->
                vista().edit().putString("orden", ORDENES[i].first).apply()
                d.dismiss()
                mostrarLista()
            }
            .show()
    }

    // ---------- Pestañas ----------
    private fun elegirPestania(p: String) {
        vista().edit().putString("pestania", p).apply()
        actualizarPestanias()
    }

    private fun actualizarPestanias() {
        val enPendientes = vista().getString("pestania", "recordatorios") == "pendientes"
        findViewById<View>(R.id.panelPendientes).visibility = if (enPendientes) View.VISIBLE else View.GONE
        findViewById<View>(R.id.panelRecordatorios).visibility = if (enPendientes) View.GONE else View.VISIBLE
        // Píldora marcada = pestaña elegida.
        findViewById<View>(R.id.tabPendientes).setBackgroundResource(if (enPendientes) R.drawable.chip_on else R.drawable.chip)
        findViewById<View>(R.id.tabRecordatorios).setBackgroundResource(if (enPendientes) R.drawable.chip else R.drawable.chip_on)
        findViewById<TextView>(R.id.tvTabPendientes).apply {
            text = "Pendientes (${Pendientes.todos(this@MainActivity).size})"
            setTextColor(getColor(if (enPendientes) R.color.sobre_tab_on else R.color.texto))
        }
        findViewById<TextView>(R.id.tvTabRecordatorios).apply {
            // Solo muestra la cantidad cuando no hay ninguno: "(0)".
            text = if (Repositorio.todos(this@MainActivity).isEmpty()) "Recordatorios (0)" else "Recordatorios"
            setTextColor(getColor(if (enPendientes) R.color.texto else R.color.sobre_tab_on))
        }
        findViewById<View>(R.id.semana).visibility = if (enPendientes) View.GONE else View.VISIBLE
        findViewById<View>(R.id.encabezado).visibility = if (enPendientes) View.GONE else View.VISIBLE   // mes y flechas
    }

    private fun mostrarPendientes() {
        val cont = findViewById<LinearLayout>(R.id.listaPendientes)
        cont.removeAllViews()
        val lista = Pendientes.todos(this).sortedByDescending { it.creado }
        if (lista.isEmpty()) {
            cont.addView(TextView(this).apply {
                text = "No hay pendientes. Tocá «Carga de \"Pendiente\"» para agregar uno."
                setPadding(24, 32, 24, 0)
            })
        }
        lista.forEach { p ->
            val v = layoutInflater.inflate(R.layout.item_recordatorio, cont, false)
            v.findViewById<TextView>(R.id.titulo).text = p.titulo
            v.findViewById<TextView>(R.id.detalle).text = "Cargado el " + Formato.completo(p.creado)
            v.findViewById<View>(R.id.linea).visibility = View.INVISIBLE
            v.findViewById<View>(R.id.punto).backgroundTintList =
                android.content.res.ColorStateList.valueOf(getColor(R.color.texto3))
            if (p.nota.isNotBlank()) v.findViewById<TextView>(R.id.nota).apply { text = p.nota; visibility = View.VISIBLE }
            v.setOnClickListener {
                startActivity(Intent(this, PendienteActivity::class.java).putExtra(Pendientes.EXTRA_PEND_ID, p.id))
            }
            v.setOnLongClickListener { confirmarBorrarPendiente(p) { mostrarPendientes(); actualizarPestanias() }; true }
            cont.addView(v)
        }
    }

    // ---------- Notas (control único) ----------
    private fun idsConNota(): Set<String> = Repositorio.todos(this)
        .filter { textoNota(it, it.pospuestoHasta > 0).isNotEmpty() }.map { it.id.toString() }.toSet()
    private fun todasNotasOcultas(): Boolean { val ids = idsConNota(); return ids.isNotEmpty() && colapsadas().containsAll(ids) }

    // ---------- Secciones colapsables ----------
    private val SECCIONES = listOf("proximos", "vencidos", "cumplidos", "archivados")
    private val SUBSECCIONES = listOf("pospuestos", "cumplidos_vencidos")
    private fun seccionesCerradas(): MutableSet<String> =
        vista().getStringSet("secciones_cerradas", emptySet())!!.toMutableSet()
    private fun guardarSeccionesCerradas(c: Set<String>) = vista().edit().putStringSet("secciones_cerradas", c).apply()

    /** Dibuja el título de la sección (si tiene elementos) y devuelve true si está expandida. */
    private fun seccion(clave: String, texto: String, cantidad: Int, sub: Boolean = false, color: Int = R.color.texto): Boolean {
        if (cantidad == 0) return false
        val cerrada = clave in seccionesCerradas()
        agregarTitulo((if (cerrada) "▸ " else "▾ ") + "$texto ($cantidad)", sub)
        (lista.getChildAt(lista.childCount - 1) as TextView).setTextColor(getColor(color))
        (lista.getChildAt(lista.childCount - 1) as TextView).setOnClickListener {
            val c = seccionesCerradas()
            if (cerrada) c -= clave else c += clave
            guardarSeccionesCerradas(c)
            mostrarLista()
        }
        return !cerrada
    }

    /** Colapsa o expande en forma conjunta todas las secciones o todas las subsecciones. */
    private fun alternarGrupo(claves: List<String>) {
        val c = seccionesCerradas()
        if (claves.all { it in c }) c.removeAll(claves.toSet()) else c.addAll(claves)
        guardarSeccionesCerradas(c)
        mostrarLista()
    }

    // ---------- Selección múltiple ----------
    private val seleccionados = mutableSetOf<Int>()
    private var modoSeleccion = false

    private fun actualizarSeleccion() {
        findViewById<LinearLayout>(R.id.barraSeleccion).visibility = if (modoSeleccion) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.tvSeleccion).text = "${seleccionados.size} seleccionado(s)"
        val sc = seccionesCerradas()
        findViewById<Button>(R.id.btnSecciones).apply {
            text = "Secciones " + if (SECCIONES.all { it in sc }) "▸" else "▾"; marcarChip(this, SECCIONES.any { it in sc })
        }
        findViewById<Button>(R.id.btnSubsecciones).apply {
            text = "Subsecciones " + if (SUBSECCIONES.all { it in sc }) "▸" else "▾"; marcarChip(this, SUBSECCIONES.any { it in sc })
        }
    }

    @Deprecated("API de plataforma")
    override fun onBackPressed() {
        if (modoSeleccion) salirSeleccion() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun salirSeleccion() { modoSeleccion = false; seleccionados.clear(); mostrarLista() }

    /** Acciones sobre los seleccionados. Para sumar acciones a futuro, agregarlas a esta lista. */
    private fun accionesSeleccion() {
        if (seleccionados.isEmpty()) { aviso("No hay recordatorios seleccionados"); return }
        val todos = Repositorio.todos(this).filter { it.id in seleccionados }
        val acciones = mutableListOf<Pair<String, () -> Unit>>()
        if (todos.any { !it.archivado }) acciones += "Mover a Archivados" to {
            confirmar("Mover a Archivados", "¿Archivar ${todos.count { !it.archivado }} recordatorio(s)? " +
                "Dejan de sonar y de enviar avisos.") {
                Estados.archivar(this, todos.filter { !it.archivado }.map { it.id }); salirSeleccion()
            }
        }
        if (todos.any { it.archivado }) acciones += "Restaurar desde Archivados" to {
            confirmar("Restaurar desde Archivados", "¿Restaurar ${todos.count { it.archivado }} recordatorio(s)? " +
                "Los que tengan fecha futura vuelven a sonar.") {
                Estados.restaurar(this, todos.filter { it.archivado }.map { it.id }); salirSeleccion()
            }
        }
        AlertDialog.Builder(this, temaDialogo())
            .setTitle("Acciones")
            .setItems(acciones.map { it.first }.toTypedArray()) { _, i -> acciones[i].second() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmar(titulo: String, mensaje: String, accion: () -> Unit) {
        AlertDialog.Builder(this, temaDialogo())
            .setTitle(titulo).setMessage(mensaje)
            .setPositiveButton("Confirmar") { _, _ -> accion() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun aviso(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun agregarTitulo(texto: String, sub: Boolean = false) {
        val v = layoutInflater.inflate(R.layout.item_titulo, lista, false) as TextView
        v.text = texto
        val d = resources.displayMetrics.density
        if (sub) {
            v.textSize = 13f
            v.setPadding((20 * d).toInt(), v.paddingTop / 2, v.paddingRight, v.paddingBottom)
        } else {
            v.textSize = 13f
            v.letterSpacing = 0.08f
            v.isAllCaps = true
        }
        lista.addView(v)
    }

    // Notas: colapsadas (se recuerda) y "Mostrar más" (mientras la pantalla está abierta).
    private val expandidas = mutableSetOf<Int>()
    private fun colapsadas(): MutableSet<String> =
        getSharedPreferences("vista", MODE_PRIVATE).getStringSet("colapsadas", emptySet())!!.toMutableSet()
    private fun guardarColapsadas(c: Set<String>) =
        getSharedPreferences("vista", MODE_PRIVATE).edit().putStringSet("colapsadas", c).apply()

    private fun textoNota(r: Recordatorio, pospuesto: Boolean): String {
        val partes = mutableListOf<String>()
        if (pospuesto) partes += "{\"Original Vencido\"}"
        if (r.nota.isNotBlank()) partes += r.nota
        return partes.joinToString("\n")
    }

    /**
     * [conHora]: agrupado por día (muestra la hora arriba y un detalle corto). [conLinea]: línea de tiempo
     * hacia el siguiente del mismo día. [tono]: color del punto (verde azulado, rojo para vencidos, gris…).
     */
    private fun agregarItem(r: Recordatorio, pospuesto: Boolean = false, conHora: Boolean = false,
                            conLinea: Boolean = false, tono: Int = R.color.acento,
                            fondo: Int? = null, gris: Boolean = false) {
        val v = layoutInflater.inflate(R.layout.item_recordatorio, lista, false)
        val d = resources.displayMetrics.density
        if (fondo != null) {   // tarjeta de color suave (ej. vencidos en rojo suave)
            v.setBackgroundResource(R.drawable.tarjeta)
            v.backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(fondo))
            v.setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), 0)
            v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = (8 * d).toInt() }
        }
        if (gris) v.alpha = 0.6f
        v.findViewById<TextView>(R.id.titulo).text =
            r.titulo
        v.findViewById<View>(R.id.linea).visibility = if (conLinea) View.VISIBLE else View.INVISIBLE
        v.findViewById<View>(R.id.punto).backgroundTintList =
            android.content.res.ColorStateList.valueOf(getColor(tono))
        if (conHora) v.findViewById<TextView>(R.id.hora).apply { text = Formato.hora(r.proxima); visibility = View.VISIBLE }
        val etiquetas = v.findViewById<LinearLayout>(R.id.etiquetas)
        if (r.alarma) etiqueta(etiquetas, "Alarma", R.color.chip_alarma_fondo, R.color.chip_alarma)
        Formato.repeticionCorta(r).takeIf { it.isNotEmpty() }?.let { etiqueta(etiquetas, it, R.color.chip_rep_fondo, R.color.chip_rep) }
        if (runCatching { Envios.destinatarios(this, r).isNotEmpty() }.getOrDefault(false))
            etiqueta(etiquetas, "Avisa a contactos", R.color.chip_cont_fondo, R.color.chip_cont)
        if (r.sinSms) etiqueta(etiquetas, "SMS anulado", R.color.chip_gris_fondo, R.color.chip_gris)
        val tvDetalle = v.findViewById<TextView>(R.id.detalle)
        tvDetalle.text = when {
            pospuesto -> "Pospuesto hasta el " + Formato.completo(r.pospuestoHasta)
            r.cumplido -> "Cumplido el ${Formato.completo(r.cumplidoEn)} · ocurrencia del ${Formato.completo(r.ocurrencia)}"
            conHora -> Formato.extra(r).removePrefix(" · ")
            else -> Formato.detalle(r)
        } + (if (r.archivado) " · Archivado" else "")
        if (tvDetalle.text.isNullOrBlank()) tvDetalle.visibility = View.GONE
        if (pospuesto) v.setPadding(v.paddingLeft * 3, v.paddingTop, v.paddingRight, v.paddingBottom)
        // Vencidos: ya no se atenúan; se distinguen por la tarjeta rojo suave.
        // "Hecho" en la notificación: marca para revisar y confirmar el cumplimiento.
        if (r.revisar && !r.cumplido) {
            v.backgroundTintList = null
            v.setBackgroundColor(getColor(R.color.revisar))
            v.findViewById<TextView>(R.id.titulo).text = "⚑ " + r.titulo
            v.findViewById<TextView>(R.id.detalle).append("\nRevisar: se marcó «Hecho». ¿Lo das por cumplido?")
        }
        if (modoSeleccion && r.id in seleccionados) { v.backgroundTintList = null; v.setBackgroundColor(getColor(R.color.seleccion)) }
        val nota = textoNota(r, pospuesto)
        if (nota.isNotEmpty()) {
            val clave = r.id.toString()
            val colapsada = clave in colapsadas()
            val tvNota = v.findViewById<TextView>(R.id.nota)
            val tvMas = v.findViewById<TextView>(R.id.masNota)
            val tvContiene = v.findViewById<TextView>(R.id.contieneNotas)
            v.findViewById<ImageView>(R.id.colapsar).apply {
                visibility = View.VISIBLE
                setImageResource(if (colapsada) android.R.drawable.arrow_down_float else android.R.drawable.arrow_up_float)
                contentDescription = if (colapsada) "Mostrar nota" else "Ocultar nota"
                setOnClickListener {
                    val c = colapsadas()
                    if (colapsada) c -= clave else c += clave
                    guardarColapsadas(c)
                    mostrarLista()
                }
            }
            if (colapsada) {
                tvContiene.visibility = View.VISIBLE
                tvContiene.setOnClickListener { guardarColapsadas(colapsadas() - clave); mostrarLista() }
            } else {
                tvNota.text = nota
                tvNota.visibility = View.VISIBLE
                val completa = r.id in expandidas
                tvNota.maxLines = if (completa) Int.MAX_VALUE else 3
                tvMas.setOnClickListener {
                    if (completa) expandidas -= r.id else expandidas += r.id
                    mostrarLista()
                }
                if (completa) {
                    tvMas.text = "Mostrar menos"
                    tvMas.visibility = View.VISIBLE
                } else tvNota.post {
                    val l = tvNota.layout ?: return@post
                    if (l.lineCount > 3 || l.getEllipsisCount(l.lineCount - 1) > 0) {
                        tvMas.text = "Mostrar más..."
                        tvMas.visibility = View.VISIBLE
                    }
                }
            }
        }
        v.setOnClickListener {
            if (modoSeleccion) {
                if (r.id in seleccionados) seleccionados -= r.id else seleccionados += r.id
                mostrarLista()
            } else startActivity(Intent(this, EditarActivity::class.java).putExtra(Programador.EXTRA_ID, r.id))
        }
        v.setOnLongClickListener {
            if (modoSeleccion) return@setOnLongClickListener false
            val opciones = mutableListOf<Pair<String, () -> Unit>>(
                "Seleccionar (varios)" to { modoSeleccion = true; seleccionados.clear(); seleccionados += r.id; mostrarLista() },
                "Editar" to { startActivity(Intent(this, EditarActivity::class.java).putExtra(Programador.EXTRA_ID, r.id)) },
                "Replicar" to { startActivity(Intent(this, EditarActivity::class.java).putExtra(EXTRA_REPLICAR, r.id)) }
            )
            if (!r.cumplido && !r.archivado) opciones += "Dar por Cumplida" to { confirmarCumplir(r.id) { mostrarLista() } }
            if (r.revisar) opciones += "Quitar marca «Revisar»" to { Estados.quitarRevisar(this, r.id); mostrarLista() }
            if (!r.archivado) opciones += "Archivar" to {
                confirmar("Archivar", "¿Archivar «${r.titulo}»? Deja de sonar y de enviar avisos. " +
                    "Se puede restaurar desde Archivados.") { Estados.archivar(this, listOf(r.id)); mostrarLista() }
            } else opciones += "Restaurar desde Archivados" to {
                confirmar("Restaurar", "¿Restaurar «${r.titulo}»? Si tiene fecha futura, vuelve a sonar.") {
                    Estados.restaurar(this, listOf(r.id)); mostrarLista()
                }
            }
            if (r.cumplido && !r.cumplidoVencido && !r.archivado) {
                if (Estados.cumplidoEncendido(r, Repositorio.todos(this)))
                    opciones += "Apagar (ver en gris)" to { Estados.apagar(this, r.id, true); mostrarLista() }
                else if (r.apagado && Estados.cumplidoEncendido(r.copy(apagado = false), Repositorio.todos(this)))
                    opciones += "Encender" to { Estados.apagar(this, r.id, false); mostrarLista() }
            }
            if (r.cumplidoVencido) opciones += "Marcar como cumplida a tiempo" to {
                confirmar("Cumplida a tiempo", "«${r.titulo}» pasa de Cumplidos → Vencidos a Cumplidos, " +
                    "como si se hubiera cumplido el ${Formato.completo(r.ocurrencia)}.") {
                    Estados.marcarATiempo(this, r.id); mostrarLista()
                }
            }
            opciones += "Borrar" to { confirmarBorrado(r) { mostrarLista() } }
            AlertDialog.Builder(this, temaDialogo())
                .setTitle(r.titulo)
                .setItems(opciones.map { it.first }.toTypedArray()) { _, i -> opciones[i].second() }
                .show()
            true
        }
        lista.addView(v)
    }
}

/** Crear o editar un recordatorio. */
const val EXTRA_REPLICAR = "replicar"

/** Crear, editar o replicar un recordatorio. */
class EditarActivity : ActividadBase() {
    private var original: Recordatorio? = null
    private var replica = false
    private var pendienteOrigen = -1   // si viene de la pestaña Pendientes, se elimina de ahí al guardar
    private var fechaHora: ZonedDateTime = ZonedDateTime.now()
    private lateinit var etTitulo: EditText
    private lateinit var etNota: EditText
    private lateinit var btnFecha: Button
    private lateinit var btnHora: Button
    private lateinit var spRep: Spinner
    private lateinit var filaDias: LinearLayout
    private lateinit var filaNSemana: LinearLayout
    private lateinit var spOrdinal: Spinner
    private lateinit var spDiaSemana: Spinner
    private lateinit var filaTerminar: LinearLayout
    private lateinit var spTerminar: Spinner
    private lateinit var etVeces: EditText
    private lateinit var tvVeces: TextView
    private lateinit var cbAlarma: CheckBox
    private lateinit var btnContactos: Button
    private lateinit var listaAvisos: LinearLayout
    private lateinit var swSms: Switch
    private lateinit var tvSmsBloqueo: TextView
    private var smsTocado = false
    private var msInicial = 0L
    private lateinit var filaAnticipos: LinearLayout
    private val anticipos = mutableListOf<Anticipacion>()

    /** Avisos anticipados: hasta 3; cada uno se edita o se quita (los cumplidos se pueden reconfigurar). */
    private fun armarAnticipos() {
        filaAnticipos.removeAllViews()
        filaAnticipos.addView(TextView(this).apply {
            text = "Avisos anticipados (${anticipos.size} de ${Anticipacion.MAXIMO})"
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        val ms = fechaHora.toInstant().toEpochMilli()
        val ahora = System.currentTimeMillis()
        val repite = repeticionElegida() != Repeticion.NINGUNA
        anticipos.forEachIndexed { i, a ->
            val m = a.momento(ms)
            val estado = when {
                m <= ahora && (a.fija || !repite) -> " — cumplido (editalo para volver a usarlo)"
                m <= ahora -> " — se renueva con la próxima repetición"
                a.fija -> ""
                else -> " (${Formato.completo(m)})"
            }
            filaAnticipos.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(TextView(this@EditarActivity).apply {
                    text = "• " + a.texto() + estado
                    if (m <= ahora && (a.fija || !repite)) alpha = 0.6f
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Button(this@EditarActivity, null, android.R.attr.borderlessButtonStyle).apply {
                    text = "Editar"
                    setOnClickListener { editarAnticipo(i) }
                })
                addView(Button(this@EditarActivity, null, android.R.attr.borderlessButtonStyle).apply {
                    text = "Quitar"
                    setOnClickListener { anticipos.removeAt(i); armarAnticipos() }
                })
            })
        }
        if (anticipos.size < Anticipacion.MAXIMO) filaAnticipos.addView(Button(this).apply {
            text = "+ Agregar aviso anticipado"
            setOnClickListener { editarAnticipo(-1) }
        })
    }

    /** Diálogo para crear ([pos] = -1) o editar un aviso anticipado. */
    private fun editarAnticipo(pos: Int) {
        val actual = anticipos.getOrNull(pos)
        val unidades = listOf("m", "h", "d", Anticipacion.FIJA)
        val sp = spinner(listOf("Minutos antes", "Horas antes", "Días antes", "Fecha y hora específica"))
        val et = EditText(this).apply { hint = "Cantidad"; inputType = InputType.TYPE_CLASS_NUMBER }
        var fija = ZonedDateTime.now().withSecond(0).withNano(0).plusHours(1)
        if (actual != null) {
            sp.setSelection(unidades.indexOf(actual.unidad).coerceAtLeast(0))
            if (actual.fija) fija = Calculo.zdt(actual.momentoFijo) else et.setText(actual.cantidad.toString())
        } else et.setText("15")
        val btnF = Button(this); val btnH = Button(this)
        fun pintar() { val m = fija.toInstant().toEpochMilli(); btnF.text = Formato.fecha(m); btnH.text = Formato.hora(m) }
        pintar()
        btnF.setOnClickListener {
            DatePickerDialog(this, { _, a, mes, d ->
                fija = ZonedDateTime.of(LocalDate.of(a, mes + 1, d), fija.toLocalTime(), fija.zone); pintar()
            }, fija.year, fija.monthValue - 1, fija.dayOfMonth).show()
        }
        btnH.setOnClickListener {
            elegirHora(fija.toLocalTime()) { t -> fija = ZonedDateTime.of(fija.toLocalDate(), t, fija.zone); pintar() }
        }
        val filaFija = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btnF, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
            addView(btnH, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        fun visibles() {
            val esFija = sp.selectedItemPosition == 3
            et.visibility = if (esFija) View.GONE else View.VISIBLE
            filaFija.visibility = if (esFija) View.VISIBLE else View.GONE
        }
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = visibles()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        visibles()
        val vista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(sp); addView(et); addView(filaFija)
        }
        val dlg = AlertDialog.Builder(this, temaDialogo())
            .setTitle(if (actual == null) "Nuevo aviso anticipado" else "Editar aviso anticipado")
            .setView(vista)
            .setPositiveButton("Aceptar", null)
            .setNegativeButton("Cancelar", null)
            .show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val u = unidades[sp.selectedItemPosition]
            val nueva = if (u == Anticipacion.FIJA) {
                val m = fija.toInstant().toEpochMilli()
                if (m <= System.currentTimeMillis()) { aviso("Elegí una fecha y hora futura"); return@setOnClickListener }
                if (repeticionElegida() == Repeticion.NINGUNA && m >= fechaHora.toInstant().toEpochMilli()) {
                    aviso("Tiene que ser antes de la fecha y hora del recordatorio"); return@setOnClickListener
                }
                Anticipacion(u, 0, m)
            } else {
                val n = et.text.toString().toIntOrNull() ?: 0
                if (n < 1) { aviso("Indicá la cantidad"); return@setOnClickListener }
                Anticipacion(u, n)
            }
            if (pos >= 0) anticipos[pos] = nueva else anticipos.add(nueva)
            armarAnticipos()
            dlg.dismiss()
        }
    }

    /** Bloqueo del control de SMS: por Ajustes Generales o por suspensión masiva. */
    private fun actualizarSms() {
        val porAjustes = !Contactos.smsHabilitado(this)
        val porSuspension = SuspensionSms.activa(this)
        // Cambios hechos por la app (no por el usuario): sin disparar el listener.
        swSms.setOnCheckedChangeListener(null)
        if (!porAjustes && !porSuspension && original == null && !smsTocado) swSms.isChecked = true   // nuevo: activo por defecto
        if (porAjustes && original == null && !smsTocado) swSms.isChecked = false
        swSms.setOnCheckedChangeListener { _, _ -> smsTocado = true; actualizarSms() }
        swSms.isEnabled = !porAjustes && !porSuspension
        swSms.text = "Envío de SMS: " + if (swSms.isChecked && swSms.isEnabled) "Activo" else "Inactivo"
        when {
            porSuspension -> {
                tvSmsBloqueo.visibility = View.VISIBLE
                tvSmsBloqueo.text = "Suspendidos/Anulados desde la lista principal"
                tvSmsBloqueo.setOnClickListener(null)
            }
            porAjustes -> {
                tvSmsBloqueo.visibility = View.VISIBLE
                val t = android.text.SpannableString("Deshabilitado desde Ajustes Generales")
                val ini = t.indexOf("Ajustes Generales")
                t.setSpan(android.text.style.UnderlineSpan(), ini, t.length, 0)
                t.setSpan(android.text.style.ForegroundColorSpan(0xFF4A90E2.toInt()), ini, t.length, 0)
                tvSmsBloqueo.text = t
                tvSmsBloqueo.setOnClickListener {
                    startActivity(Intent(this, AjustesActivity::class.java).putExtra(EXTRA_FOCO_SMS, true))
                }
            }
            else -> tvSmsBloqueo.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        if (::swSms.isInitialized) actualizarSms()   // al volver de Ajustes
    }

    override fun onSaveInstanceState(estado: Bundle) {
        super.onSaveInstanceState(estado)
        estado.putLong("fecha", fechaHora.toInstant().toEpochMilli())
        estado.putIntArray("sel", seleccion.toIntArray())
        estado.putIntArray("excl", excluidos.toIntArray())
        estado.putBoolean("sms", swSms.isChecked)
        estado.putBoolean("smsTocado", smsTocado)
        estado.putString("antic", org.json.JSONArray(anticipos.map { it.aJson() }).toString())
    }
    private val seleccion = mutableSetOf<Int>()
    private val excluidos = mutableSetOf<Int>()
    private val checks = mutableListOf<CheckBox>()

    private fun actualizarContactos() {
        val activos = Contactos.activos(this).map { it.id }.toSet()
        btnContactos.text = "Contactos a avisar (${seleccion.count { it in activos && it !in excluidos }})"
        armarListaAvisos()
    }

    /** Lista de contactos de avisos debajo de "Borrar": casilla = recibe avisos; "Eliminar" lo quita de la lista. */
    private fun armarListaAvisos() {
        listaAvisos.removeAllViews()
        val todos = Contactos.todos(this).associateBy { it.id }
        val activos = Contactos.activos(this).map { it.id }.toSet()
        val enLista = seleccion.mapNotNull { todos[it] }
        listaAvisos.addView(TextView(this).apply {
            text = "Contactos de avisos de este recordatorio"
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, 24, 0, 4)
        })
        if (enLista.isEmpty()) {
            listaAvisos.addView(TextView(this).apply { text = "Sin contactos. Agregalos con «Contactos a avisar»." })
            return
        }
        listaAvisos.addView(TextView(this).apply {
            text = "Desmarcado = queda en la lista pero no recibe avisos. Los cambios se aplican al Guardar."
            textSize = 12f
        })
        enLista.forEach { c ->
            listaAvisos.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                isBaselineAligned = false
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(CheckBox(this@EditarActivity).apply {
                    text = "${c.etiqueta} — ${c.modo.texto}" + if (c.id !in activos) " (desactivado en Ajustes)" else ""
                    isChecked = c.id !in excluidos
                    setOnCheckedChangeListener { _, v ->
                        if (v) excluidos -= c.id else excluidos += c.id
                        val n = seleccion.count { it in activos && it !in excluidos }
                        btnContactos.text = "Contactos a avisar ($n)"
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(Button(this@EditarActivity, null, android.R.attr.borderlessButtonStyle).apply {
                    text = "Eliminar"
                    setOnClickListener {
                        AlertDialog.Builder(this@EditarActivity, temaDialogo())
                            .setTitle("Eliminar de los avisos")
                            .setMessage("¿Quitar definitivamente a «${c.etiqueta}» de la lista de avisos de este recordatorio?")
                            .setPositiveButton("Eliminar") { _, _ -> seleccion -= c.id; excluidos -= c.id; actualizarContactos() }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                })
            })
        }
    }

    private fun spinner(opciones: List<String>) = Spinner(this).apply {
        adapter = ArrayAdapter(this@EditarActivity, android.R.layout.simple_spinner_dropdown_item, opciones)
    }

    override fun onCreate(estado: Bundle?) {
        super.onCreate(estado)
        setContentView(R.layout.activity_editar)
        etTitulo = findViewById(R.id.etTitulo)
        etNota = findViewById(R.id.etNota)
        btnFecha = findViewById(R.id.btnFecha)
        btnHora = findViewById(R.id.btnHora)
        spRep = findViewById(R.id.spRepeticion)
        filaDias = findViewById(R.id.filaDias)
        cbAlarma = findViewById(R.id.cbAlarma)
        btnContactos = findViewById(R.id.btnContactos)
        listaAvisos = findViewById(R.id.listaAvisos)
        swSms = findViewById(R.id.swSms)
        tvSmsBloqueo = findViewById(R.id.tvSmsBloqueo)
        filaAnticipos = findViewById(R.id.filaAnticipos)
        val extra = findViewById<LinearLayout>(R.id.filaExtra)
        val btnBorrar = findViewById<Button>(R.id.btnBorrar)
        val btnReplicar = findViewById<Button>(R.id.btnReplicar)

        listOf("L", "M", "X", "J", "V", "S", "D").forEachIndexed { i, letra ->
            val cb = CheckBox(this).apply { text = letra; tag = i + 1 }
            filaDias.addView(cb, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            checks.add(cb)
        }

        // "El n.º [día] del mes"
        spOrdinal = spinner(Formato.ORDINALES)
        spDiaSemana = spinner(Formato.DIAS_SEMANA)
        filaNSemana = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(this@EditarActivity).apply { text = "El" })
            addView(spOrdinal, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(spDiaSemana, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        // Terminar: nunca / después de X veces
        spTerminar = spinner(listOf("Nunca", "Después de X veces"))
        etVeces = EditText(this).apply { hint = "X"; inputType = InputType.TYPE_CLASS_NUMBER; visibility = View.GONE }
        tvVeces = TextView(this).apply { textSize = 12f; visibility = View.GONE }
        filaTerminar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(this@EditarActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                addView(TextView(this@EditarActivity).apply { text = "Terminar:" })
                addView(spTerminar, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2f))
                addView(etVeces, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
            addView(tvVeces)
        }
        extra.addView(filaNSemana)
        extra.addView(filaTerminar)
        spTerminar.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                etVeces.visibility = if (pos == 1) View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        spRep.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            Repeticion.entries.map { it.etiqueta })
        spRep.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = actualizarDias()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        val idEditar = intent.getIntExtra(Programador.EXTRA_ID, -1)
        val idReplicar = intent.getIntExtra(EXTRA_REPLICAR, -1)
        original = if (idEditar >= 0) Repositorio.obtener(this, idEditar) else null
        val base = original ?: if (idReplicar >= 0) Repositorio.obtener(this, idReplicar) else null
        pendienteOrigen = intent.getIntExtra(Pendientes.EXTRA_PEND_ID, -1)
        replica = original == null && base != null
        if (base != null) {
            etTitulo.setText(base.titulo)
            etNota.setText(base.nota)
            fechaHora = Calculo.zdt(base.proxima)
            if (replica) {
                // Réplica: conserva fecha y hora si son futuras; si no, arranca en la hora actual.
                if (base.proxima <= System.currentTimeMillis()) fechaHora = ZonedDateTime.now().withSecond(0).withNano(0)
            } else if (!base.activo && fechaHora.toLocalDate().isBefore(LocalDate.now())) {
                // Vencido de un día anterior: la fecha arranca en hoy.
                fechaHora = ZonedDateTime.of(LocalDate.now(), fechaHora.toLocalTime(), fechaHora.zone)
            }
            spRep.setSelection(base.repeticion.ordinal)
            checks.forEach { it.isChecked = (it.tag as Int) in base.dias }
            spOrdinal.setSelection((base.semanaMes - 1).coerceIn(0, 4))
            spDiaSemana.setSelection((base.diaSemana - 1).coerceIn(0, 6))
            if (base.limite > 0) { spTerminar.setSelection(1); etVeces.setText(base.limite.toString()) }
            cbAlarma.isChecked = base.alarma
            swSms.isChecked = !base.sinSms
            seleccion += base.contactos ?: Contactos.defaults(this).map { it.id }
            excluidos += base.excluidos
            anticipos += base.anticipaciones
        } else {
            cbAlarma.isChecked = Ajustes.alarmaPorDefecto(this)
            swSms.isChecked = Contactos.smsHabilitado(this) && !SuspensionSms.activa(this)
            seleccion += Contactos.defaults(this).map { it.id }
            fechaHora = ZonedDateTime.now().withSecond(0).withNano(0)
            spOrdinal.setSelection(((fechaHora.dayOfMonth - 1) / 7).coerceAtMost(3))
            spDiaSemana.setSelection(fechaHora.dayOfWeek.value - 1)
        }
        val r = original
        if (r != null) {
            title = "Editar recordatorio"
            if (r.limite > 0) { tvVeces.text = "Ya sonó ${r.ocurrencias} de ${r.limite} veces."; tvVeces.visibility = View.VISIBLE }
            if (r.sinSms || r.historialSms.isNotEmpty()) findViewById<TextView>(R.id.tvSmsAnulado).apply {
                visibility = View.VISIBLE
                text = (if (r.sinSms) "SMS anulado para este recordatorio (solo WhatsApp). Para reactivarlo, " +
                    "desmarcá «Anular envío de SMS» al guardar.\n" else "") +
                    (if (r.historialSms.isEmpty()) "" else "Historial de SMS:\n" + r.historialSms.joinToString("\n") { "• $it" })
            }
            btnBorrar.visibility = View.VISIBLE
            btnBorrar.setOnClickListener { confirmarBorrado(r) { finish() } }
            if (!r.cumplido && !r.archivado) findViewById<Button>(R.id.btnCumplir).apply {
                visibility = View.VISIBLE
                setOnClickListener { confirmarCumplir(r.id) { finish() } }
            }
            if (r.cumplido || r.archivado) findViewById<TextView>(R.id.tvEstado).apply {
                visibility = View.VISIBLE
                text = (if (r.cumplido) "Cumplido el ${Formato.completo(r.cumplidoEn)}. " else "") +
                    (if (r.archivado) "Archivado. " else "") + "Si cambiás la fecha u hora y guardás, vuelve a Próximos."
            }
            btnReplicar.visibility = View.VISIBLE
            btnReplicar.setOnClickListener {
                startActivity(Intent(this, EditarActivity::class.java).putExtra(EXTRA_REPLICAR, r.id))
                finish()
            }
        } else {
            title = if (replica) "Nuevo recordatorio (réplica)" else "Nuevo recordatorio"
            if (pendienteOrigen >= 0 && estado == null) {
                title = "Nuevo recordatorio (desde Pendientes)"
                etTitulo.setText(intent.getStringExtra(Pendientes.EXTRA_PEND_TITULO) ?: "")
                etNota.setText(intent.getStringExtra(Pendientes.EXTRA_PEND_NOTA) ?: "")
            }
        }
        msInicial = fechaHora.toInstant().toEpochMilli()
        // Si Android cerró la pantalla mientras estaba en segundo plano, se recupera lo que se estaba editando.
        if (estado != null) {
            fechaHora = Calculo.zdt(estado.getLong("fecha", msInicial))
            estado.getIntArray("sel")?.let { seleccion.clear(); seleccion += it.toList() }
            estado.getIntArray("excl")?.let { excluidos.clear(); excluidos += it.toList() }
            swSms.isChecked = estado.getBoolean("sms", swSms.isChecked)
            smsTocado = estado.getBoolean("smsTocado", false)
            estado.getString("antic")?.let { j ->
                val a = org.json.JSONArray(j)
                anticipos.clear(); anticipos += List(a.length()) { Anticipacion.desdeJson(a.getJSONObject(it)) }
            }
        }
        armarAnticipos()
        swSms.setOnCheckedChangeListener { _, _ -> smsTocado = true; actualizarSms() }
        actualizarSms()
        actualizarBotones()
        actualizarContactos()
        btnContactos.setOnClickListener { elegirContactos(seleccion) { excluidos.retainAll(seleccion); actualizarContactos() } }

        btnFecha.setOnClickListener {
            DatePickerDialog(this, { _, a, m, d ->
                fechaHora = ZonedDateTime.of(LocalDate.of(a, m + 1, d), fechaHora.toLocalTime(), fechaHora.zone)
                actualizarBotones()
            }, fechaHora.year, fechaHora.monthValue - 1, fechaHora.dayOfMonth).show()
        }
        btnHora.setOnClickListener {
            // El selector arranca en la hora actual.
            elegirHora(LocalTime.now().withSecond(0).withNano(0)) { t ->
                fechaHora = ZonedDateTime.of(fechaHora.toLocalDate(), t, fechaHora.zone)
                actualizarBotones()
            }
        }
        findViewById<Button>(R.id.btnGuardar).setOnClickListener { guardar() }
    }

    private fun repeticionElegida() = Repeticion.entries[spRep.selectedItemPosition]

    private fun actualizarBotones() {
        val ms = fechaHora.toInstant().toEpochMilli()
        btnFecha.text = Formato.fecha(ms)
        btnHora.text = Formato.hora(ms)
        if (::filaAnticipos.isInitialized) armarAnticipos()
    }

    private fun actualizarDias() {
        val rep = repeticionElegida()
        val semanal = rep == Repeticion.SEMANAL
        filaDias.visibility = if (semanal) View.VISIBLE else View.GONE
        if (semanal && checks.none { it.isChecked }) checks[fechaHora.dayOfWeek.value - 1].isChecked = true
        filaNSemana.visibility = if (rep == Repeticion.NSEMANA) View.VISIBLE else View.GONE
        filaTerminar.visibility = if (rep == Repeticion.NINGUNA) View.GONE else View.VISIBLE
        if (::filaAnticipos.isInitialized) armarAnticipos()
    }

    private fun aviso(texto: String) = Toast.makeText(this, texto, Toast.LENGTH_LONG).show()

    private fun guardar() {
        val titulo = etTitulo.text.toString().trim()
        if (titulo.isEmpty()) { aviso("Escribí un título"); return }
        val rep = repeticionElegida()
        val dias = checks.filter { it.isChecked }.map { it.tag as Int }.toMutableSet()
        if (rep == Repeticion.SEMANAL && dias.isEmpty()) { aviso("Elegí al menos un día"); return }
        var limite = 0
        if (rep != Repeticion.NINGUNA && spTerminar.selectedItemPosition == 1) {
            limite = etVeces.text.toString().toIntOrNull() ?: 0
            if (limite < 1) { aviso("Indicá después de cuántas veces termina"); return }
        }
        val ms = fechaHora.toInstant().toEpochMilli()
        val ahora = System.currentTimeMillis()
        if (rep == Repeticion.NINGUNA && ms <= ahora) { aviso("Elegí una fecha y hora futura"); return }
        val o = original
        val suspendidos = SuspensionSms.activa(this)

        val r = Recordatorio(
            id = o?.id ?: Repositorio.nuevoId(this),
            titulo = titulo,
            nota = etNota.text.toString().trim(),
            proxima = ms,
            repeticion = rep,
            dias = if (rep == Repeticion.SEMANAL) dias else mutableSetOf(),
            diaMes = fechaHora.dayOfMonth,
            activo = true,
            alarma = cbAlarma.isChecked,
            contactos = seleccion.toMutableSet(),
            sinSms = when {
                suspendidos -> true
                !Contactos.smsHabilitado(this) -> o?.sinSms ?: true   // bloqueado: se mantiene (nuevo = inactivo)
                else -> !swSms.isChecked
            },
            historialSms = (o?.historialSms ?: mutableListOf()).toMutableList().apply {
                if (o == null && suspendidos) add("Creado con SMS suspendidos/anulados el ${Formato.completo(ahora)}")
            },
            semanaMes = spOrdinal.selectedItemPosition + 1,
            diaSemana = spDiaSemana.selectedItemPosition + 1,
            limite = limite,
            // Si se reactiva un vencido, el conteo vuelve a cero.
            ocurrencias = if (o != null && o.activo) o.ocurrencias else 0,
            excluidos = excluidos.filter { it in seleccion }.toMutableSet(),
            anticipaciones = anticipos.toMutableList()
        )
        val cambioFecha = o == null || ms != msInicial || rep != o.repeticion || r.dias != o.dias ||
            r.semanaMes != o.semanaMes || r.diaSemana != o.diaSemana || r.limite != o.limite
        // Cumplido o archivado sin cambio de fecha/hora: se guardan los cambios y conserva su estado (no suena).
        if (o != null && (o.cumplido || o.archivado) && !cambioFecha) {
            r.cumplido = o.cumplido; r.cumplidoEn = o.cumplidoEn; r.ocurrencia = o.ocurrencia
            r.archivado = o.archivado; r.activo = o.activo; r.proxima = o.proxima; r.ocurrencias = o.ocurrencias
            Repositorio.guardar(this, r)
            aviso("Cambios guardados")
            finish()
            return
        }
        r.ultimaVez = o?.ultimaVez ?: 0
        r.revisar = (o?.revisar == true) && !cambioFecha   // con fecha nueva, la marca «Revisar» ya no aplica
        Calculo.ajustarInicio(r, ahora)
        // Cancela las alarmas anteriores (incluida una posposición pendiente). La notificación vieja
        // queda en la bandeja hasta que suene la nueva.
        Programador.cancelar(this, r.id)
        Repositorio.guardar(this, r)
        Programador.programar(this, r)
        // Recordatorio creado desde Pendientes: el pendiente se elimina recién ahora, ya guardado.
        if (o == null && pendienteOrigen >= 0) { Pendientes.borrar(this, pendienteOrigen); pendienteOrigen = -1 }
        aviso("Guardado para el " + Formato.completo(r.proxima))
        // "Omitir SMS para esta edición": marcado si no cambió la fecha, la hora ni la repetición.
        if (o != null && o.sinSms != r.sinSms) Registro.anotar(this, "#${r.id} SMS " + if (r.sinSms) "inactivo" else "activo")
        // Fecha anterior: solo si cambió la fecha/hora (para {estado}).
        val anterior = if (o != null && o.proxima != r.proxima) o.proxima else 0L
        confirmarAvisos(r, if (o == null) Envios.NUEVO else Envios.EDITADO, omitirPorDefecto = !cambioFecha,
            anterior = anterior) { finish() }
    }
}
