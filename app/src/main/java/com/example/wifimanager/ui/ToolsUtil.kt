package com.example.wifimanager.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.wifimanager.scan.*
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
private fun Row2(k: String, v: String, color: androidx.compose.ui.graphics.Color = Pal.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(100.dp))
        Text(v, color = color, fontSize = 13.sp)
    }
}

// ============================================================ DNS lookup (DoH)
@Composable
fun DnsLookupCard() {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("example.com") }
    var type by remember { mutableStateOf("A") }
    var status by remember { mutableStateOf<String?>(null) }
    var rows by remember { mutableStateOf(listOf<DnsAnswer>()) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🔤 DNS lookup", "Záznamy domény cez DNS-over-HTTPS (Cloudflare)") {
            Pill(if (busy) "Hľadám…" else "▶ Hľadať", busy, Pal.Accent2) {
                if (!busy) {
                    busy = true; status = null; rows = emptyList()
                    scope.launch {
                        try { val (s, r) = DnsLookup.query(name, type); status = s; rows = r }
                        catch (e: Exception) { status = "Chyba: ${e.message ?: e.javaClass.simpleName}" }
                        finally { busy = false }
                    }
                }
            }
        }
        ToolField(name, { name = it }, "Doména")
        Spacer(Modifier.height(6.dp))
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("A", "AAAA", "MX", "TXT", "NS", "CNAME", "SOA")) { t -> Pill(t, type == t, Pal.Accent) { type = t } }
        }
        status?.let { Text(it, color = if (it == "OK") Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        rows.forEach { a ->
            Column(Modifier.padding(top = 6.dp)) {
                Text(a.data, color = Pal.Text, fontSize = 13.sp)
                Text("${a.type} • TTL ${a.ttl} s", color = Pal.Muted, fontSize = 11.sp)
            }
        }
    }
}

// ============================================================ kalkulačka podsiete
@Composable
fun SubnetCard() {
    var input by remember { mutableStateOf("192.168.1.10/24") }
    val r = remember(input) { SubnetCalc.calc(input) }
    GlassCard {
        CardTitle("🧮 Kalkulačka podsiete", "CIDR alebo IP + maska (napr. 10.0.0.5 255.255.255.0)")
        ToolField(input, { input = it }, "IP / CIDR")
        Spacer(Modifier.height(8.dp))
        if (r == null) Text("Neplatný zápis.", color = Pal.Warn, fontSize = 12.sp)
        else {
            Row2("Sieť", "${r.network}/${r.cidr}"); Row2("Maska", r.mask); Row2("Wildcard", r.wildcard)
            Row2("Broadcast", r.broadcast); Row2("Rozsah", "${r.first} – ${r.last}")
            Row2("Hostiteľov", "%,d".format(Locale.US, r.hosts)); Row2("Typ", r.kind)
        }
    }
}

// ============================================================ TLS a bezpečnostné hlavičky webu
@Composable
fun WebCheckCard() {
    val scope = rememberCoroutineScope()
    var host by remember { mutableStateOf("example.com") }
    var rep by remember { mutableStateOf<WebReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🌐 Kontrola webu", "TLS certifikát a bezpečnostné hlavičky") {
            Pill(if (busy) "Kontrolujem…" else "▶ Skontrolovať", busy, Pal.Accent2) {
                if (!busy) { busy = true; scope.launch { try { rep = WebCheck.check(host) } finally { busy = false } } }
            }
        }
        ToolField(host, { host = it }, "Doména (https)")
        val r = rep
        if (r != null) {
            Spacer(Modifier.height(8.dp))
            if (r.error != null) Text("⚠️ ${r.error}", color = Pal.Bad, fontSize = 13.sp)
            else {
                val col = if (r.score >= 75) Pal.Good else if (r.score >= 45) Pal.Warn else Pal.Bad
                Badge("Skóre ${r.score}/100", col)
                Spacer(Modifier.height(6.dp))
                Row2("TLS", "${r.tls ?: "–"} • ${r.cipher ?: ""}")
                Row2("Názov hostiteľa", if (r.hostnameOk) "✅ zodpovedá certifikátu" else "❌ nezodpovedá", if (r.hostnameOk) Pal.Good else Pal.Bad)
                Row2("Certifikát", "${r.subject ?: "–"} • vydal ${r.issuer ?: "–"}")
                Row2("Platnosť", r.daysLeft?.let { if (it < 0) "❌ vypršal" else if (it < 14) "⚠️ o $it dní" else "✅ ešte $it dní" } ?: "–")
                if (r.sans.isNotEmpty()) Row2("Alternatívne", r.sans.take(4).joinToString(", ") + if (r.sans.size > 4) " …" else "")
                Row2("HTTP kód", r.status?.toString() ?: "–")
                Spacer(Modifier.height(4.dp))
                r.headers.forEach { (k, v) ->
                    Row2(k, v?.take(60) ?: "chýba", if (v.isNullOrBlank() && k != "Server") Pal.Warn else Pal.Text)
                }
            }
        }
    }
}

// ============================================================ mDNS / Bonjour
@Composable
fun MdnsCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(listOf<MdnsService>()) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("📣 Bonjour / mDNS", "Služby ponúkané zariadeniami v sieti") {
            Pill(if (busy) "Hľadám…" else "▶ Hľadať", busy, Pal.Accent2) {
                if (!busy) {
                    busy = true; list = emptyList()
                    scope.launch { try { MdnsBrowser(ctx).browse { list = it } } finally { busy = false } }
                }
            }
        }
        if (busy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Pal.Accent2, trackColor = Pal.Surface)
        list.forEach { s ->
            Column(Modifier.padding(top = 8.dp)) {
                Text(s.name, color = Pal.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("${s.type.removePrefix("_")} • ${s.ip ?: "?"}:${s.port}", color = Pal.Accent2, fontSize = 12.sp)
                if (s.txt.isNotEmpty()) Text(s.txt.take(3).joinToString(" • ").take(90), color = Pal.Muted, fontSize = 11.sp)
            }
        }
        if (!busy && list.isEmpty()) Text("Hľadanie trvá asi 8 sekúnd.", color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

// ============================================================ IPv6
@Composable
fun Ipv6Card() {
    val scope = rememberCoroutineScope()
    var r by remember { mutableStateOf<Ipv6Result?>(null) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("6️⃣ Test IPv6", "Adresa, DNS a dostupnosť internetu cez IPv6") {
            Pill(if (busy) "Testujem…" else "▶ Spustiť", busy, Pal.Accent2) {
                if (!busy) { busy = true; scope.launch { try { r = Ipv6Test.run() } finally { busy = false } } }
            }
        }
        r?.let {
            Row2("Lokálna IPv6", it.localGlobal ?: "žiadna globálna")
            Row2("DNS AAAA", if (it.aaaaOk) "✅ funguje" else "❌ nefunguje")
            Row2("Internet", if (it.reachable) "✅ ${it.publicV6}" else "❌ nedostupný")
            Text(it.verdict, color = if (it.reachable) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

// ============================================================ NTP
@Composable
fun NtpCard() {
    val scope = rememberCoroutineScope()
    var r by remember { mutableStateOf<NtpResult?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    GlassCard {
        CardTitle("🕐 Kontrola času (NTP)", "Porovná čas telefónu s pool.ntp.org") {
            Pill(if (busy) "Meriam…" else "▶ Spustiť", busy, Pal.Accent2) {
                if (!busy) {
                    busy = true; err = null
                    scope.launch {
                        try { r = NtpCheck.query() } catch (e: Exception) { err = "NTP server neodpovedá (UDP 123 môže byť blokovaný)." }
                        finally { busy = false }
                    }
                }
            }
        }
        r?.let {
            val off = it.offsetMs
            Row2("Odchýlka", "%+.0f ms".format(off), if (kotlin.math.abs(off) < 1000) Pal.Good else Pal.Warn)
            Row2("Odozva", "%.0f ms • stratum %d".format(it.rttMs, it.stratum))
            Text(
                if (kotlin.math.abs(off) < 1000) "Čas je presný." else "Čas telefónu sa líši o ${"%.1f".format(kotlin.math.abs(off) / 1000)} s – zapni automatický čas v nastaveniach.",
                color = if (kotlin.math.abs(off) < 1000) Pal.Good else Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp)
            )
        }
        err?.let { Text("⚠️ $it", color = Pal.Warn, fontSize = 12.sp) }
    }
}
