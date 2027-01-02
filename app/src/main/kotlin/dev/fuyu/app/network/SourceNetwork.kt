package dev.fuyu.app.network

import dev.fuyu.app.data.roomPreferences

import android.content.Context
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.CookieJar
import android.content.SharedPreferences
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy

enum class SourceDns(val id: String, val title: String, val endpoint: String?, vararg val bootstrap: String) {
    SYSTEM("system", "", null),
    CLOUDFLARE("cloudflare", "Cloudflare", "https://cloudflare-dns.com/dns-query", "1.1.1.1", "1.0.0.1"),
    GOOGLE("google", "Google Public DNS", "https://dns.google/dns-query", "8.8.8.8", "8.8.4.4"),
    QUAD9("quad9", "Quad9", "https://dns.quad9.net/dns-query", "9.9.9.9", "149.112.112.112"),
    ADGUARD("adguard", "AdGuard DNS", "https://dns.adguard-dns.com/dns-query", "94.140.14.14", "94.140.15.15"),
    ADGUARD_UNFILTERED("adguard_unfiltered", "AdGuard DNS", "https://unfiltered.adguard-dns.com/dns-query", "94.140.14.140", "94.140.14.141");

    companion object {
        fun read(prefs: SharedPreferences): SourceDns {
            val id = prefs.getString("dohProvider", null)
            return entries.firstOrNull { it.id == id }
                ?: if (prefs.getBoolean("cloudflareDns", false)) CLOUDFLARE else SYSTEM
        }

        fun write(prefs: SharedPreferences, provider: SourceDns) {
            prefs.edit().putString("dohProvider", provider.id).remove("cloudflareDns").apply()
        }
    }
}

class SourceNetwork(context: Context) {
    val prefs = context.roomPreferences("fuyu_network")

    companion object {
        fun decodeCertificate(bytes: ByteArray): java.security.cert.X509Certificate =
            java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as java.security.cert.X509Certificate
    }

    fun client(builder: OkHttpClient.Builder): OkHttpClient {
        val host = prefs.getString("proxyHost", "").orEmpty()
        if (host.isNotBlank()) {
            val address = InetSocketAddress.createUnresolved(host, prefs.getInt("proxyPort", 8080))
            builder.proxy(Proxy(Proxy.Type.HTTP, address))
        }
        val dns = SourceDns.read(prefs)
        dns.endpoint?.let { endpoint ->
            // Do not attach website session cookies to the DNS resolver.
            val dnsClient = builder.build().newBuilder().cookieJar(CookieJar.NO_COOKIES).build()
            val resolver = DnsOverHttps.Builder()
                .client(dnsClient)
                .url(endpoint.toHttpUrl())
                .bootstrapDnsHosts(*dns.bootstrap.map { InetAddress.getByName(it) }.toTypedArray())
                .build()
            builder.dns(resolver)
        }
        prefs.getString("sourceCertificate", null)?.let { encoded ->
            val certificate = decodeCertificate(android.util.Base64.decode(encoded, android.util.Base64.DEFAULT))
            val trust = okhttp3.tls.HandshakeCertificates.Builder().addPlatformTrustedCertificates()
                .addTrustedCertificate(certificate).build()
            builder.sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
        }
        return builder.build()
    }
}
