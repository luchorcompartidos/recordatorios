# DESARROLLO — Recordatorios

> Archivo para retomar el trabajo en un chat nuevo.
> Uso: *"Seguimos con Recordatorios, etapa [X.Y]. Leé `DESARROLLO.md` del repo luchorcompartidos/recordatorios."*
> Mantenerlo corto (idealmente menos de 1 página). Lo viejo va resumido en "Historial".

---

## 1. Ficha rápida
| Campo | Valor |
|---|---|
| App | Recordatorios |
| Repo | luchorcompartidos/recordatorios |
| URL publicada | APK en Releases: `recordatorios-X.Y.Z.apk` (Mi Panel busca la última Release) |
| Tipo | Android APK (Kotlin nativo, compilado en GitHub Actions) |
| Estado | En uso |
| Última versión (Release) | **v1.2.4** — 2026-12-06 |
| Se conecta con | WhatsApp y SMS (avisos a contactos) · a futuro núcleo `luchorcompartidos/nucleo-android` |
| Dispositivos viejos (Android 5/6) | No — un solo APK desde **Android 10** (v1.2.4), sin perjudicar a los celulares nuevos; no se busca llegar a Android 5/6. Lo aprendido va a la sección 7 de `plantilla/APK-DISPOSITIVOS-VIEJOS.md` (repo home), solo si cambia algo de compatibilidad |

## 2. Etapa actual
**Etapa — Migración al núcleo compartido: en espera**
- Objetivo: reemplazar alarmas, notificaciones, posponer, ajustes, registro y versión por el núcleo `nucleo-android` (submódulo `nucleo/`), sin perder datos ni configuración.
- Hecho: el núcleo (0.5.0) ya salió de Mensajes a su propio repo y conserva los ids de canales y las claves "ajustes" / "registro" de esta app.
- En curso: — (no se toca el código hasta que Mensajes v0.0.9 esté probado en el celular).
- Aparte (v1.2.4): mínimo bajado a Android 10 con un solo APK. *Falta probar en un equipo con Android 10–13.* Al migrar al núcleo, sus controles por versión (núcleo 0.10.0+) reemplazan los de `Compat.kt`.

## 3. Próximos pasos
1. Probar la v1.2.4 en el celular (Android 15: debe andar igual que antes) y, si se puede, en un equipo con Android 10–13.
2. Esperar que se pruebe Mensajes v0.0.9 (prueba del núcleo en uso real).
3. Migrar en partes, con Release por parte: (a) submódulo `nucleo/` + `submodules: true` en `compilar.yml`; (b) reemplazar `Avisos.kt` (Programador, Ajustes, Notificador, receivers) y `Posposicion`/`Registro` por los del núcleo, con un `Manejador` propio; (c) `Version.kt` → `VersionGitHub` del núcleo.
4. Alinear la apertura de WhatsApp con Mensajes (`EnviarWhatsappActivity` acá vs `WhatsApp.abrir` allá).

## 4. Decisiones tomadas
- 2026-11-06 App nativa Kotlin compilada en GitHub Actions (se descartó PWA con Web Push); sin Android Studio.
- 2026-11-06 v1: crear, editar, borrar y repetir (diaria, semanal, mensual); Android 14 como mínimo; posponer 10 min.
- 2026-11-14 APK con número de versión en el nombre ("Opción B"); Mi Panel busca la última Release.
- 2026-11-17 SemVer estándar (`[patch]` / `[minor]` / `[major]`; sin marca o `[skip release]` = compilación de prueba).
- 2026-11-17 Diseño «Agenda» (propuesta C) con tema claro/oscuro (por defecto el del sistema) y opción en Ajustes.
- 2026-11-23 Se migrará al núcleo `nucleo-android` en etapa aparte, cuando esté probado en Mensajes.
- 2026-12-06 Un solo APK desde Android 10 (antes Android 14) — más equipos, sin perjudicar a los nuevos: solo controles por `SDK_INT`.

## 5. Pendientes / dudas abiertas
- [ ] ¿Pasar `Contactos`/`Agenda` y las pantallas comunes al núcleo al migrar?
- [ ] Al migrar, unificar el link de WhatsApp: acá `wa.me/...`, en Mensajes `api.whatsapp.com/send`.
- [ ] ¿Link de nombre fijo (`recordatorios.apk`) en cada Release, como Mensajes, para Mi Panel?

## 6. Datos técnicos clave
- Archivos (`app/src/main/java/com/misrecordatorios/app/`): `Modelo.kt` (`Recordatorio`, `Repeticion`, `Repositorio`, `Posposicion`, `Calculo`), `Avisos.kt` (`Programador`, `Ajustes`, `Notificador`, `Estados`, receivers), `Pantallas.kt` (`MainActivity`, `EditarActivity`, `PosponerActivity`, `AlarmaActivity`), `Contactos.kt` (`Contactos`, `Envios`, `EnviarWhatsappActivity`, `Cambios`, `SuspensionSms`, `Agenda`), `Extras.kt` (`Registro`, `Copia`, `Apariencia`, `AjustesActivity`), `Pendientes.kt`, `Version.kt` (`VersionGitHub`).
- Paquete `com.misrecordatorios.app`; minSdk 29 (Android 10), compileSdk/targetSdk 35. `Compat.kt`: alarmas exactas (12+), pantalla completa (14+), permiso de notificaciones (13+), `SmsManager` (12+) y tema elegido en Android 10–11 (`ActividadBase`, base de todas las pantallas). Toda función de Android más nueva que la 10 va con `if (Build.VERSION.SDK_INT >= …)`: el paso «Revisar funciones nuevas» de `compilar.yml` (lint NewApi) corta la publicación si falta. Permisos: notificaciones, alarma exacta, arranque, pantalla completa, INTERNET, `SEND_SMS`, `READ_CONTACTS`.
- Datos: SharedPreferences ("ajustes", "pendientes", "vista", etc.); copias de seguridad JSON en una carpeta elegida (`recordatorios-copia-previa.json` / `-actual.json`).
- Configuración: Secrets `KEYSTORE_B64` y `KEYSTORE_PASS` (los mismos que usa Mensajes). Respaldo en `secretos-github.txt` (nunca subirlo al repo).
- Cómo se publica: push a `main` → `compilar.yml` compila el APK y, con marca, crea tag + Release con `recordatorios-X.Y.Z.apk`.
- Releases: según `ESTANDAR-VERSIONES.md` del repo home (`[major]` / `[minor]` / `[patch]` / `[skip release]` en el commit; cambios que no tocan la app van sin release).

## 7. Historial (resumido)
- v1.0.1–v1.0.16 2026-11-06/07 — Versión 1 y mejoras (subidas manuales desde la web): ABM, repeticiones, notificaciones con Hecho/Posponer.
- v1.1.0–v1.1.1 2026-11-14 — Nuevo esquema de versiones; reprograma alarmas al abrir y avisa batería restringida.
- v1.1.2 2026-11-17 — Changelog y aviso de versión nueva desde Releases.
- v1.2.0–v1.2.3 2026-11-17 — Diseño «Agenda» con temas, tira semanal, cumplido a tiempo, archivar desde el menú.
- 2026-11-23 — DESARROLLO.md creado (sin release).
- v1.2.4 2026-12-06 — Un solo APK desde Android 10 (`Compat.kt`, `ActividadBase`) y control de funciones nuevas en el CI.

---
*Al cerrar cada sesión: actualizar secciones 1, 2, 3 y 7, y subir el archivo al repo.*
