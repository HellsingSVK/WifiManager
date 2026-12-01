package com.example.wifimanager.report

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import com.example.wifimanager.analysis.*
import com.example.wifimanager.model.LanDevice
import com.example.wifimanager.scan.PublicIpInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Všetky údaje, ktoré sa dostanú do reportu. */
data class AuditData(
    val generatedAt: Long,
    val device: String,
    val android: String,
    val connection: ConnectionInfo?,
    val diag: ActiveDiagnosticsState,
    val signal: List<RssiSample>,
    val aps: List<ApInfo>,
    val reports: List<NetworkSecurityReport>,
    val publicIp: PublicIpInfo?,
    val lan: List<LanDevice>,
    val roam: List<RoamEvent>,
    val mobile: MobileSnapshot?,
    val trackers: List<TrackerAlert>
)

object ReportBuilder {
    private fun fmt(t: Long) = SimpleDateFormat("d.M.yyyy HH:mm:ss", Locale.getDefault()).format(Date(t))
    private fun f1(v: Double?) = v?.let { "%.1f".format(Locale.US, it) } ?: "–"
    private fun f0(v: Double?) = v?.let { "%.0f".format(Locale.US, it) } ?: "–"

    private fun outDir(ctx: Context) = File(ctx.cacheDir, "reports").apply { mkdirs() }
    private fun stamp() = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    /** Zhrnutie kvality pripojenia – použiteľné ako dôkaz pre poskytovateľa. */
    fun evidence(d: AuditData): List<String> {
        val out = mutableListOf<String>()
        val g = d.diag.gatewayPing
        val n = d.diag.internetPing
        if (g != null) out += "Router (brána ${d.connection?.gateway ?: "?"}): odozva ${f0(g.avgMs)} ms, jitter ${f1(g.jitterMs)} ms, strata ${g.lossPercent} % (${g.received}/${g.sent} paketov)."
        if (n != null) out += "Internet (1.1.1.1): odozva ${f0(n.avgMs)} ms, jitter ${f1(n.jitterMs)} ms, strata ${n.lossPercent} % (${n.received}/${n.sent} paketov)."
        if (d.diag.downloadMbps != null || d.diag.uploadMbps != null)
            out += "Rýchlosť (Cloudflare): sťahovanie ${f1(d.diag.downloadMbps)} Mb/s, odosielanie ${f1(d.diag.uploadMbps)} Mb/s."
        if (g != null && n != null) {
            out += when {
                g.lossPercent >= 30 -> "Záver: problém je medzi zariadením a routerom (signál alebo rušenie Wi-Fi)."
                n.lossPercent >= 50 && g.lossPercent < 20 -> "Záver: router odpovedá, ale internet nie – pravdepodobný výpadok u poskytovateľa."
                g.lossPercent >= 10 || n.lossPercent >= 10 -> "Záver: nestabilné pripojenie so stratami paketov."
                else -> "Záver: odozva a straty sú v norme."
            }
        }
        if (out.isEmpty()) out += "Aktívne testy neboli spustené. Pred exportom spusti test odozvy a rýchlosti v detaile siete."
        return out
    }

    private fun counts(d: AuditData) = Triple(
        d.reports.count { it.risk == RiskLevel.CRITICAL },
        d.reports.count { it.risk == RiskLevel.MEDIUM },
        d.reports.count { it.risk == RiskLevel.SECURE }
    )

    private fun channelCounts(d: AuditData): Map<String, Map<Int, Int>> =
        d.aps.groupBy { NetworkAnalyzer.band(it.freq) }.mapValues { (_, v) ->
            v.groupingBy { NetworkAnalyzer.channelNumber(it.freq) }.eachCount().toSortedMap()
        }

    // =============================================================== HTML
    private fun esc(s: String?) = (s ?: "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun svgChart(s: List<RssiSample>): String {
        if (s.size < 2) return "<p class='m'>Nedostatok meraní pre graf signálu.</p>"
        val w = 640; val h = 150
        val t0 = s.first().timeMs; val t1 = maxOf(s.last().timeMs, t0 + 1)
        fun x(t: Long) = (t - t0).toDouble() / (t1 - t0) * (w - 50) + 40
        fun y(d: Int) = ((-30 - d) / 70.0 * (h - 20)).coerceIn(0.0, (h - 20).toDouble()) + 10
        val pts = s.joinToString(" ") { "%.1f,%.1f".format(Locale.US, x(it.timeMs), y(it.dbm)) }
        val grid = listOf(-40, -60, -80).joinToString("") {
            "<line x1='40' x2='$w' y1='%.1f' y2='%.1f' stroke='#ddd'/><text x='4' y='%.1f' font-size='10' fill='#888'>$it</text>"
                .format(Locale.US, y(it), y(it), y(it) + 3)
        }
        return "<svg viewBox='0 0 $w $h' width='100%' style='background:#fafafa;border:1px solid #ddd'>$grid" +
            "<polyline fill='none' stroke='#1565c0' stroke-width='2' points='$pts'/></svg>"
    }

    fun html(ctx: Context, d: AuditData): File {
        val (crit, med, sec) = counts(d)
        val sb = StringBuilder()
        sb.append("""<!doctype html><html lang="sk"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Audit WiFi siete</title><style>
body{font-family:system-ui,Segoe UI,Arial,sans-serif;max-width:900px;margin:24px auto;padding:0 16px;color:#222}
h1{margin-bottom:0}h2{border-bottom:2px solid #1a237e;color:#1a237e;padding-bottom:4px;margin-top:28px}
table{border-collapse:collapse;width:100%;font-size:13px}td,th{border:1px solid #ddd;padding:4px 6px;text-align:left}th{background:#eef}
.m{color:#777;font-size:12px}.bad{color:#c62828;font-weight:600}.warn{color:#e65100;font-weight:600}.ok{color:#2e7d32;font-weight:600}
.box{background:#f5f7ff;border-left:4px solid #1a237e;padding:8px 12px;margin:8px 0}.bar{background:#1565c0;height:10px;display:inline-block}
@media print{body{margin:0}}</style></head><body>""")
        sb.append("<h1>Audit WiFi siete</h1><p class='m'>Vygenerované ${esc(fmt(d.generatedAt))} • ${esc(d.device)} • ${esc(d.android)}</p>")

        sb.append("<h2>Súhrn</h2><p>V okolí bolo nájdených <b>${d.reports.size}</b> prístupových bodov: <span class='bad'>$crit kritických</span>, <span class='warn'>$med so stredným rizikom</span>, <span class='ok'>$sec bezpečných</span>.</p>")

        val c = d.connection
        sb.append("<h2>Pripojenie</h2>")
        if (c == null) sb.append("<p class='m'>Zariadenie nebolo pripojené k WiFi.</p>") else {
            sb.append("<table><tr><th>Sieť (SSID)</th><td>${esc(c.ssid)}</td><th>BSSID</th><td>${esc(c.bssid)}</td></tr>" +
                "<tr><th>IP adresa</th><td>${esc(c.ownIp)}/${c.prefix}</td><th>Brána</th><td>${esc(c.gateway)}</td></tr>" +
                "<tr><th>DNS</th><td>${esc(c.dns.joinToString(", "))}</td><th>Linka / signál</th><td>${c.linkSpeedMbps} Mb/s • ${c.rssi} dBm</td></tr>" +
                "<tr><th>Captive portál</th><td>${if (c.captivePortal) "áno" else "nie"}</td><th>Internet overený</th><td>${if (c.validated) "áno" else "nie"}</td></tr></table>")
        }

        sb.append("<h2>Kvalita pripojenia (dôkaz pre poskytovateľa)</h2>")
        evidence(d).forEach { sb.append("<div class='box'>${esc(it)}</div>") }
        sb.append("<p class='m'>Merané zariadením ${esc(d.device)} dňa ${esc(fmt(d.generatedAt))}.</p>")

        sb.append("<h2>Stabilita signálu</h2>${svgChart(d.signal)}")

        d.publicIp?.let { p ->
            sb.append("<h2>Verejná IP a poskytovateľ</h2><table><tr><th>IPv4</th><td>${esc(p.ipv4 ?: "–")}</td><th>IPv6</th><td>${esc(p.ipv6 ?: "–")}</td></tr>" +
                "<tr><th>Poskytovateľ</th><td>${esc(p.isp ?: "–")} ${esc(p.asn ?: "")}</td><th>Krajina</th><td>${esc(p.country ?: "–")} ${esc(p.city ?: "")}</td></tr>" +
                "<tr><th>VPN</th><td>${if (p.vpnActive) "aktívna" else "nie"}</td><th></th><td></td></tr></table>")
        }

        sb.append("<h2>Bezpečnosť okolitých sietí</h2><table><tr><th>SSID</th><th>BSSID</th><th>dBm</th><th>Pásmo / kanál</th><th>Zabezpečenie</th><th>Riziko</th><th>Výrobca</th></tr>")
        d.reports.forEach { r ->
            val cls = when (r.risk) { RiskLevel.CRITICAL -> "bad"; RiskLevel.MEDIUM -> "warn"; RiskLevel.SECURE -> "ok" }
            sb.append("<tr><td>${esc(r.ssid)}</td><td>${esc(r.bssid)}</td><td>${r.signalDbm}</td><td>${esc(r.band)} / ${r.channel.channel}</td>" +
                "<td>${esc(r.securityLabel)}</td><td class='$cls'>${esc(r.risk.label)}</td><td>${esc(r.vendor ?: "–")}</td></tr>")
        }
        sb.append("</table>")
        val issues = d.reports.filter { it.risk != RiskLevel.SECURE || it.evilTwin != null }
        if (issues.isNotEmpty()) {
            sb.append("<h3>Zistené problémy</h3><ul>")
            issues.forEach { r ->
                r.issues.filter { it.risk != RiskLevel.SECURE }.forEach { sb.append("<li><b>${esc(r.ssid)}</b>: ${esc(it.text)}</li>") }
                r.evilTwin?.let { sb.append("<li class='bad'><b>${esc(r.ssid)}</b>: možný Evil Twin (rovnaký názov, nižšie zabezpečenie)</li>") }
            }
            sb.append("</ul>")
        }

        sb.append("<h2>Zaťaženie kanálov</h2>")
        channelCounts(d).forEach { (band, m) ->
            sb.append("<h3>${esc(band)}</h3><table>")
            m.forEach { (ch, n) -> sb.append("<tr><td style='width:70px'>kanál $ch</td><td><span class='bar' style='width:${n * 24}px'></span> $n AP</td></tr>") }
            sb.append("</table>")
        }

        if (d.lan.isNotEmpty()) {
            sb.append("<h2>Zariadenia v lokálnej sieti (${d.lan.size})</h2><table><tr><th>IP</th><th>Názov</th><th>Typ</th><th>MAC</th><th>Výrobca</th><th>Otvorené porty</th></tr>")
            d.lan.forEach { l ->
                sb.append("<tr><td>${esc(l.ip)}</td><td>${esc(l.hostname ?: l.info ?: "–")}</td><td>${esc(l.kind.second)}</td><td>${esc(l.mac ?: "–")}</td><td>${esc(l.vendor ?: "–")}</td><td>${esc(l.ports.joinToString(", "))}</td></tr>")
            }
            sb.append("</table>")
        }

        if (d.roam.isNotEmpty()) {
            sb.append("<h2>Roaming (prepnutia medzi AP)</h2><table><tr><th>Čas</th><th>Z BSSID</th><th>Na BSSID</th><th>Signál</th></tr>")
            d.roam.take(40).forEach { e ->
                sb.append("<tr><td>${esc(fmt(e.time))}</td><td>${esc(e.fromBssid)}</td><td>${esc(e.toBssid)}</td><td>${e.rssiBefore ?: "?"} → ${e.rssiAfter ?: "?"} dBm</td></tr>")
            }
            sb.append("</table>")
        }

        d.mobile?.let { m ->
            sb.append("<h2>Mobilná sieť</h2><p>${esc(m.operator ?: "–")} • ${esc(m.connection)}${if (m.roaming) " • roaming" else ""}</p>")
            m.cells.firstOrNull()?.let { c ->
                sb.append("<table><tr><th>Cell ID</th><td>${esc(c.cellId ?: "–")}</td><th>Pásmo</th><td>${esc(c.bandText ?: "–")}</td></tr>" +
                    "<tr><th>RSRP</th><td>${c.rsrp ?: "–"} dBm</td><th>RSRQ / SINR</th><td>${c.rsrq ?: "–"} dB / ${c.sinr ?: "–"} dB</td></tr></table>")
            }
        }

        if (d.trackers.isNotEmpty()) {
            sb.append("<h2>Možné sledovacie zariadenia</h2><ul>")
            d.trackers.forEach { sb.append("<li class='bad'>${esc(it.name)} – ${it.minutes} min, ${it.places} miest, ~${it.distanceM} m</li>") }
            sb.append("</ul>")
        }
        sb.append("<p class='m'>Report vygenerovala aplikácia WiFi Manažér. Vzdialenosti a polohy sú odhady zo sily signálu.</p></body></html>")

        return File(outDir(ctx), "audit-${stamp()}.html").also { it.writeText(sb.toString()) }
    }

    // =============================================================== PDF
    private class Pdf {
        val doc = PdfDocument()
        private var page: PdfDocument.Page? = null
        private var c: Canvas = Canvas()
        private var y = 0f
        private var n = 0
        private val W = 595f; private val H = 842f; private val M = 36f
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        init { newPage() }

        fun newPage() {
            page?.let { doc.finishPage(it) }
            n++
            page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, n).create())
            c = page!!.canvas; y = M
        }
        private fun ensure(h: Float) { if (y + h > H - M) newPage() }
        fun space(h: Float) { y += h }

        private fun wrap(t: String, maxW: Float): List<String> {
            val out = mutableListOf<String>()
            var line = ""
            for (w in t.split(' ')) {
                val cand = if (line.isEmpty()) w else "$line $w"
                if (p.measureText(cand) <= maxW) line = cand else { if (line.isNotEmpty()) out += line; line = w }
            }
            if (line.isNotEmpty()) out += line
            return out.ifEmpty { listOf("") }
        }

        fun text(t: String, size: Float = 10f, bold: Boolean = false, color: Int = 0xFF222222.toInt(), indent: Float = 0f) {
            p.textSize = size; p.isFakeBoldText = bold; p.color = color
            wrap(t, W - 2 * M - indent).forEach { line ->
                ensure(size * 1.5f); y += size * 1.2f
                c.drawText(line, M + indent, y, p); y += size * 0.25f
            }
        }

        fun heading(t: String) {
            space(10f); ensure(34f)
            text(t, 14f, true, 0xFF1A237E.toInt())
            p.color = 0xFF1A237E.toInt(); p.strokeWidth = 1f
            c.drawLine(M, y + 2, W - M, y + 2, p); y += 6
        }

        private fun fit(t: String, maxW: Float): String {
            if (p.measureText(t) <= maxW) return t
            var s = t
            while (s.isNotEmpty() && p.measureText("$s…") > maxW) s = s.dropLast(1)
            return "$s…"
        }

        fun row(cells: List<String>, xs: List<Float>, bold: Boolean = false, color: Int = 0xFF222222.toInt()) {
            val size = 8.5f
            p.textSize = size; p.isFakeBoldText = bold; p.color = color
            ensure(size * 1.8f); y += size * 1.25f
            cells.forEachIndexed { i, t ->
                val right = xs.getOrNull(i + 1) ?: (W - M)
                c.drawText(fit(t, right - xs[i] - 4f), xs[i], y, p)
            }
            y += size * 0.4f
        }

        fun chart(s: List<RssiSample>) {
            if (s.size < 2) { text("Nedostatok meraní pre graf signálu.", 9f, color = 0xFF777777.toInt()); return }
            val h = 110f; ensure(h + 10); val top = y + 4; val left = M + 26; val right = W - M; val bottom = top + h
            p.style = Paint.Style.STROKE; p.color = 0xFFBBBBBB.toInt(); p.strokeWidth = 0.8f
            c.drawRect(left, top, right, bottom, p)
            p.textSize = 7.5f; p.isFakeBoldText = false
            listOf(-40, -60, -80).forEach { d ->
                val gy = top + ((-30 - d) / 70f) * h
                c.drawLine(left, gy, right, gy, p)
                p.style = Paint.Style.FILL; p.color = 0xFF777777.toInt(); c.drawText("$d", M, gy + 3, p)
                p.style = Paint.Style.STROKE; p.color = 0xFFBBBBBB.toInt()
            }
            val t0 = s.first().timeMs; val t1 = maxOf(s.last().timeMs, t0 + 1)
            p.color = 0xFF1565C0.toInt(); p.strokeWidth = 1.6f
            var px = 0f; var py = 0f
            s.forEachIndexed { i, a ->
                val x = left + (a.timeMs - t0).toFloat() / (t1 - t0) * (right - left)
                val yy = (top + ((-30 - a.dbm) / 70f) * h).coerceIn(top, bottom)
                if (i > 0) c.drawLine(px, py, x, yy, p)
                px = x; py = yy
            }
            p.style = Paint.Style.FILL
            y = bottom + 6
        }

        fun finish(file: File) {
            page?.let { doc.finishPage(it) }; page = null
            file.outputStream().use { doc.writeTo(it) }
            doc.close()
        }
    }

    fun pdf(ctx: Context, d: AuditData): File {
        val (crit, med, sec) = counts(d)
        val g = Pdf()
        val grey = 0xFF666666.toInt()
        g.text("Audit WiFi siete", 20f, true, 0xFF1A237E.toInt())
        g.text("Vygenerované ${fmt(d.generatedAt)} • ${d.device} • ${d.android}", 9f, color = grey)

        g.heading("Súhrn")
        g.text("Nájdených prístupových bodov: ${d.reports.size} – kritických $crit, stredné riziko $med, bezpečných $sec.")

        g.heading("Pripojenie")
        val c = d.connection
        if (c == null) g.text("Zariadenie nebolo pripojené k WiFi.", color = grey) else {
            g.text("SSID: ${c.ssid}   BSSID: ${c.bssid ?: "–"}")
            g.text("IP: ${c.ownIp ?: "–"}/${c.prefix}   Brána: ${c.gateway ?: "–"}   DNS: ${c.dns.joinToString(", ").ifEmpty { "–" }}")
            g.text("Linka: ${c.linkSpeedMbps} Mb/s   Signál: ${c.rssi} dBm   Captive portál: ${if (c.captivePortal) "áno" else "nie"}   Internet overený: ${if (c.validated) "áno" else "nie"}")
        }

        g.heading("Kvalita pripojenia (dôkaz pre poskytovateľa)")
        evidence(d).forEach { g.text("• $it", indent = 6f) }

        g.heading("Stabilita signálu")
        g.chart(d.signal)

        d.publicIp?.let { pi ->
            g.heading("Verejná IP a poskytovateľ")
            g.text("IPv4: ${pi.ipv4 ?: "–"}   IPv6: ${pi.ipv6 ?: "–"}")
            g.text("Poskytovateľ: ${pi.isp ?: "–"} ${pi.asn ?: ""}   Krajina: ${pi.country ?: "–"} ${pi.city ?: ""}   VPN: ${if (pi.vpnActive) "aktívna" else "nie"}")
        }

        g.heading("Bezpečnosť okolitých sietí")
        val xs = listOf(36f, 150f, 250f, 280f, 335f, 440f, 495f)
        g.row(listOf("SSID", "BSSID", "dBm", "Kanál", "Zabezpečenie", "Riziko", "Výrobca"), xs, bold = true)
        d.reports.take(45).forEach { r ->
            val col = when (r.risk) { RiskLevel.CRITICAL -> 0xFFC62828.toInt(); RiskLevel.MEDIUM -> 0xFFE65100.toInt(); RiskLevel.SECURE -> 0xFF2E7D32.toInt() }
            g.row(listOf(r.ssid, r.bssid, "${r.signalDbm}", "${r.band.substringBefore(' ')}/${r.channel.channel}", r.securityLabel, r.risk.label, r.vendor ?: "–"), xs, color = col)
        }
        val problems = d.reports.flatMap { r ->
            r.issues.filter { it.risk != RiskLevel.SECURE }.map { "${r.ssid}: ${it.text}" } +
                listOfNotNull(r.evilTwin?.let { "${r.ssid}: možný Evil Twin (rovnaký názov, nižšie zabezpečenie)" })
        }
        if (problems.isNotEmpty()) {
            g.space(6f); g.text("Zistené problémy", 11f, true)
            problems.take(30).forEach { g.text("• $it", 9f, indent = 6f) }
        }

        g.heading("Zaťaženie kanálov")
        channelCounts(d).forEach { (band, m) ->
            g.text("$band: " + m.entries.joinToString("   ") { "kanál ${it.key}: ${it.value} AP" }, 9f)
        }

        if (d.lan.isNotEmpty()) {
            g.heading("Zariadenia v lokálnej sieti (${d.lan.size})")
            val lx = listOf(36f, 120f, 250f, 340f, 430f)
            g.row(listOf("IP", "Názov", "Typ", "MAC", "Porty"), lx, bold = true)
            d.lan.take(60).forEach { l ->
                g.row(listOf(l.ip, l.hostname ?: l.info ?: "–", l.kind.second, l.mac ?: "–", l.ports.joinToString(",")), lx)
            }
        }

        if (d.roam.isNotEmpty()) {
            g.heading("Roaming (prepnutia medzi AP)")
            val rx = listOf(36f, 140f, 250f, 360f)
            g.row(listOf("Čas", "Z BSSID", "Na BSSID", "Signál"), rx, bold = true)
            d.roam.take(40).forEach { e -> g.row(listOf(fmt(e.time), e.fromBssid, e.toBssid, "${e.rssiBefore ?: "?"} -> ${e.rssiAfter ?: "?"} dBm"), rx) }
        }

        d.mobile?.let { m ->
            g.heading("Mobilná sieť")
            g.text("${m.operator ?: "–"} • ${m.connection}${if (m.roaming) " • roaming" else ""}")
            m.cells.firstOrNull()?.let { c0 ->
                g.text("Cell ID: ${c0.cellId ?: "–"}   Pásmo: ${c0.bandText ?: "–"}   RSRP: ${c0.rsrp ?: "–"} dBm   RSRQ: ${c0.rsrq ?: "–"} dB   SINR: ${c0.sinr ?: "–"} dB")
            }
        }

        if (d.trackers.isNotEmpty()) {
            g.heading("Možné sledovacie zariadenia")
            d.trackers.forEach { g.text("• ${it.name}: ${it.minutes} min, ${it.places} miest, ~${it.distanceM} m", color = 0xFFC62828.toInt()) }
        }
        g.space(10f)
        g.text("Report vygenerovala aplikácia WiFi Manažér. Vzdialenosti a polohy sú odhady zo sily signálu.", 8f, color = grey)

        return File(outDir(ctx), "audit-${stamp()}.pdf").also { g.finish(it) }
    }
}
