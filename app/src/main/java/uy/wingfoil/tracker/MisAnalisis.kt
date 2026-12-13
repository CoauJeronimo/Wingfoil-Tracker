package uy.wingfoil.tracker

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.provider.MediaStore
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * "Mis análisis": lista de los análisis ya hechos (nombre + fecha) para abrir el PDF, el KML o el Excel
 * directamente, sin volver a analizar ni buscar en la carpeta de Descargas.
 */
object MisAnalisis {

    private class Item(val dir: File, val r: JSONObject) {
        val out = File(dir, "analisis")
        val orden: String get() {
            val f = r.optString("fecha").split("-")
            return if (f.size == 3) f[2] + f[1] + f[0] + r.optString("hora_inicio") else dir.name
        }
    }

    private fun leer(a: Activity): List<Item> =
        (TrackService.sessionsRoot(a).listFiles() ?: emptyArray()).mapNotNull { d ->
            val f = File(d, "analisis/resultados.json")
            if (!f.exists()) null else try { Item(d, JSONObject(f.readText())) } catch (_: Exception) { null }
        }.sortedByDescending { it.orden }

    fun mostrar(a: Activity) {
        val L = leer(a)
        if (L.isEmpty()) {
            AlertDialog.Builder(a).setTitle("Mis análisis")
                .setMessage("Todavía no hay análisis. Tocá \"Analizar\" en una sesión guardada y después aparece acá.")
                .setPositiveButton("OK", null).show()
            return
        }
        val dens = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * dens).toInt()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        lateinit var dlg: AlertDialog
        for (it in L) {
            val r = it.r
            val nombre = SessionInfo.get(it.dir, "nombre").ifEmpty { r.optString("nombre") }
            val fecha = r.optString("fecha").replace('-', '/')
            val disc = if (r.optString("disciplina") == "windsurf") "Windsurf" else "Wingfoil"
            val lugar = SessionInfo.get(it.dir, "lugar").ifEmpty { r.optString("lugar") }
            val km = r.optDouble("distancia_km", Double.NaN)
            val vmax = r.optDouble("vmax20", Double.NaN)
            val row = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(30, 41, 59))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { bottomMargin = dp(8) }
                isClickable = true
                setOnClickListener { _ -> dlg.dismiss(); abrir(a, it) }
            }
            row.addView(TextView(a).apply {
                text = "📄  " + (if (nombre.isNotEmpty()) "$nombre · $fecha" else "$disc $fecha")
                textSize = 16f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            })
            row.addView(TextView(a).apply {
                val partes = ArrayList<String>()
                if (nombre.isNotEmpty()) partes.add(disc)
                partes.add(r.optString("hora_inicio").take(5) + " a " + r.optString("hora_fin").take(5))
                if (lugar.isNotEmpty()) partes.add(lugar)
                if (!km.isNaN()) partes.add(String.format(Locale("es"), "%.1f km", km))
                if (!vmax.isNaN()) partes.add(String.format(Locale("es"), "máx %.1f kn", vmax))
                text = partes.joinToString(" · ")
                textSize = 13f; setTextColor(Color.rgb(148, 163, 184)); setPadding(0, dp(3), 0, 0)
            })
            box.addView(row)
        }
        dlg = AlertDialog.Builder(a).setTitle("Mis análisis (${L.size})")
            .setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton("Cerrar", null).show()
    }

    /** Uri en Descargas del archivo del análisis (el que guardó la app al analizar); si ya no está, lo vuelve a guardar. */
    private fun uriDe(a: Activity, it: Item, ext: String, mime: String): Uri? {
        val arr = SessionInfo.load(it.dir).optJSONArray("descargas")
        if (arr != null) for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("tipo") != "analisis") continue
            val u = Uri.parse(o.optString("uri"))
            val nom = nombreDe(a, u) ?: continue          // borrado de Descargas
            if (nom.lowercase(Locale.US).endsWith(ext)) return u
        }
        val f = it.out.listFiles()?.firstOrNull { f -> f.name.lowercase(Locale.US).endsWith(ext) } ?: return null
        val name = when (ext) { ".pdf" -> "${it.dir.name}_analisis.pdf"; else -> it.dir.name + ext }
        val u = try { Analysis.saveToDownloads(a, f, mime, name = name) } catch (_: Exception) { null } ?: return null
        SessionInfo.addDownload(it.dir, u, "analisis")
        return u
    }

    private fun nombreDe(a: Activity, u: Uri): String? = try {
        a.contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) { null }

    private const val PDF = "application/pdf"
    private const val KML = "application/vnd.google-earth.kml+xml"
    private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    private fun abrir(a: Activity, it: Item) {
        val nombre = SessionInfo.get(it.dir, "nombre").ifEmpty { "Análisis" }
        val titulo = nombre + " · " + it.r.optString("fecha").replace('-', '/')
        val ops = arrayOf("📄  Ver PDF", "🌍  Abrir KML (Google Earth)", "📊  Abrir Excel", "📤  Compartir PDF + KML")
        AlertDialog.Builder(a).setTitle(titulo)
            .setItems(ops) { _, w ->
                when (w) {
                    0 -> ver(a, uriDe(a, it, ".pdf", PDF), PDF, "un visor de PDF")
                    1 -> ver(a, uriDe(a, it, ".kml", KML), KML, "Google Earth")
                    2 -> ver(a, uriDe(a, it, ".xlsx", XLSX), XLSX, "una app de planillas (Excel o Google Sheets)")
                    3 -> {
                        val uris = ArrayList<Uri>().apply {
                            uriDe(a, it, ".pdf", PDF)?.let { u -> add(u) }; uriDe(a, it, ".kml", KML)?.let { u -> add(u) }
                        }
                        if (uris.isEmpty()) { toast(a, "No se encontraron los archivos del análisis"); return@setItems }
                        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                            type = "*/*"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                            putExtra(Intent.EXTRA_SUBJECT, "Análisis $titulo"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        a.startActivity(Intent.createChooser(send, "Compartir análisis"))
                    }
                }
            }
            .setNegativeButton("Volver") { _, _ -> mostrar(a) }
            .show()
    }

    private fun ver(a: Activity, u: Uri?, mime: String, app: String) {
        if (u == null) { toast(a, "No se encontró el archivo. Volvé a analizar la sesión."); return }
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            try {   // sin app para ese tipo: que Android ofrezca las que haya
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(u, "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Abrir con"))
            } catch (_: Exception) { toast(a, "No hay $app instalado") }
        }
    }

    private fun toast(a: Activity, s: String) = Toast.makeText(a, s, Toast.LENGTH_LONG).show()
}
