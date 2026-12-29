package com.luncher.launcher.settings.smarthome

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import org.json.JSONArray
import org.json.JSONObject

internal data class LocalEndpoint(val ip: String, val port: Int, val pin: String? = null) {
    init { require(isPrivateAddress(ip) && port in 1..65535) { "Select a private LAN IPv4 address." } }
    companion object {
        fun isPrivateAddress(ip: String): Boolean {
            val p=ip.split('.')
            if(p.size!=4 || p.any { it.isEmpty() || it.length>3 || it.any { c -> c !in '0'..'9' } }) return false
            val n=p.map { it.toIntOrNull() ?: return false }
            if(n.any { it !in 0..255 } || p.zip(n).any { (s,v) -> s!=v.toString() }) return false
            return n[0]==10 || n[0]==192 && n[1]==168 || n[0]==172 && n[1] in 16..31
        }
    }
}

/** Bounded direct LAN HTTP only, never follows redirects, resolves hostnames, or uploads data elsewhere.
 * Hue uses HTTPS with a user-approved certificate identity; Philips's verified legacy HTTP interface
 * is confined to a private numeric endpoint, without changing the app-wide cleartext policy. */
internal interface LanTransport {
    fun request(endpoint: LocalEndpoint, method: String, path: String, json: JSONObject? = null): String
}
internal class DirectLanTransport : LanTransport {
    override fun request(endpoint: LocalEndpoint, method: String, path: String, json: JSONObject?): String {
        require(method in setOf("GET","POST","PUT","DELETE"))
        require(path.startsWith("/") && !path.startsWith("//") && path.none { it=='\r' || it=='\n' || it==' ' })
        val raw=Socket()
        return raw.use {
            raw.connect(InetSocketAddress(endpoint.ip,endpoint.port),2500)
            raw.soTimeout=if(endpoint.port==1516) 10000 else 4000
            val socket=endpoint.pin?.let { tls(raw,endpoint.ip,endpoint.port,it,false) } ?: raw
            socket.use {
                val body=json?.toString()?.toByteArray(Charsets.UTF_8) ?: byteArrayOf()
                val header="$method $path HTTP/1.1\r\nHost: ${endpoint.ip}:${endpoint.port}\r\nAccept: application/json\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\n\r\n"
                socket.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(body); flush() }
                readResponse(BufferedInputStream(socket.getInputStream()))
            }
        }
    }
    companion object {
        private const val LIMIT=2*1024*1024
        /** Certificate probe transmits no HTTP or token. Pairing is a separate explicit step. */
        fun certificate(ip: String, port: Int=443): String {
            LocalEndpoint(ip,port)
            return Socket().use { raw ->
                raw.connect(InetSocketAddress(ip,port),2500); raw.soTimeout=4000
                tls(raw,ip,port,null,true).use { finger(it.session.peerCertificates.first() as X509Certificate) }
            }
        }
        private fun finger(cert:X509Certificate)=MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it.toInt() and 255) }
        private fun tls(raw:Socket, ip:String,port:Int,pin:String?,probe:Boolean): SSLSocket {
            val manager=object:X509TrustManager {
                override fun getAcceptedIssuers():Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain:Array<X509Certificate>,authType:String) = throw java.security.cert.CertificateException()
                override fun checkServerTrusted(chain:Array<X509Certificate>,authType:String) {
                    val leaf=chain.firstOrNull() ?: throw java.security.cert.CertificateException("Missing bridge certificate")
                    if(!probe && (pin==null || finger(leaf)!=pin)) throw java.security.cert.CertificateException("Bridge identity changed; reconnect to the bridge")
                }
            }
            val context=SSLContext.getInstance("TLS").apply { init(null,arrayOf(manager),SecureRandom()) }
            return (context.socketFactory.createSocket(raw,ip,port,true) as SSLSocket).apply {
                soTimeout=if(port==1516) 10000 else 4000
                enabledProtocols=enabledProtocols.filter { it=="TLSv1.2" || it=="TLSv1.3" }.toTypedArray()
                startHandshake()
            }
        }
        private fun line(input:InputStream):String {
            val out=ByteArrayOutputStream()
            while(out.size()<8192) {
                val b=input.read()
                if(b<0) throw java.io.IOException("Incomplete local response")
                if(b==10) return out.toString("US-ASCII").trimEnd('\r')
                out.write(b)
            }
            throw java.io.IOException("Oversize response header")
        }
        private fun readResponse(input:InputStream):String {
            val status=line(input).split(' ').getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("Invalid local response")
            if(status !in 200..299) throw java.io.IOException("Local device returned HTTP $status")
            val headers=mutableMapOf<String,String>()
            repeat(100) {
                val l=line(input)
                if(l.isEmpty()) {
                    val out=ByteArrayOutputStream()
                    fun count(n:Int) {
                        require(n>=0 && n<=LIMIT-out.size()) { "Local response too large" }
                        val buffer=ByteArray(minOf(n.coerceAtLeast(1),8192))
                        var left=n
                        while(left>0) { val read=input.read(buffer,0,minOf(left,buffer.size))
                            if(read<0) throw java.io.IOException("Incomplete local response")
                            out.write(buffer,0,read); left-=read
                        }
                    }
                    if(headers["transfer-encoding"]?.contains("chunked",true)==true) {
                        while(true) { val n=line(input).substringBefore(';').trim().toIntOrNull(16) ?: throw java.io.IOException("Invalid chunk")
                            if(n==0) break
                            count(n); require(line(input).isEmpty())
                        }
                    } else if(headers.containsKey("content-length")) count(headers.getValue("content-length").toInt())
                    else { val buf=ByteArray(8192); while(true) {val n=input.read(buf);if(n<0) break;require(out.size()+n<=LIMIT);out.write(buf,0,n)} }
                    return out.toString("UTF-8")
                }
                val i=l.indexOf(':')
                if(i>0) headers[l.substring(0,i).lowercase()]=l.substring(i+1).trim()
            }
            throw java.io.IOException("Too many local response headers")
        }
    }
}
internal fun json(text:String)=JSONObject(text)
internal fun obj(vararg fields:Pair<String,Any>):JSONObject=JSONObject().apply { fields.forEach { put(it.first,it.second) } }
internal fun JSONObject.keysList():List<String> = keys().asSequence().toList()
