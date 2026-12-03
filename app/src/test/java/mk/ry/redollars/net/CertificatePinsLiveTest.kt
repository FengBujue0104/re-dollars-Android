package mk.ry.redollars.net

import mk.ry.redollars.di.AppModule
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Live TLS handshake checks against the real hosts (needs network egress).
 * Set env LIVE_CERT_TESTS=false to skip them on an offline machine.
 */
class CertificatePinsLiveTest {
    private val hosts = listOf("rd.ry.mk", "up.ry.mk", "auth.ry.mk", "lsky.ry.mk", "bgm.tv", "lain.bgm.tv")

    private fun liveEnabled(): Boolean = System.getenv("LIVE_CERT_TESTS") != "false"

    private fun client(hosts: List<String>, pins: List<String>): OkHttpClient {
        val builder = CertificatePinner.Builder()
        hosts.forEach { host -> pins.forEach { pin -> builder.add(host, pin) } }
        return OkHttpClient.Builder().certificatePinner(builder.build()).build()
    }

    private fun get(client: OkHttpClient, host: String): Int =
        client.newCall(Request.Builder().url("https://$host/").build()).execute().use { it.code }

    /** OkHttp may retry another route/TLS spec after a pin failure and surface that later
     *  error instead; the original pinning failure is then attached as a suppressed exception. */
    private fun pinningFailure(t: Throwable): SSLPeerUnverifiedException? {
        val seen = mutableSetOf<Throwable>()
        val queue = ArrayDeque(listOf(t))
        while (queue.isNotEmpty()) {
            val e = queue.removeFirst()
            if (!seen.add(e)) continue
            if (e is SSLPeerUnverifiedException && e.message.orEmpty().contains("Certificate pinning failure")) return e
            e.cause?.let(queue::add)
            queue.addAll(e.suppressed)
        }
        return null
    }

    private fun assertPinFailure(client: OkHttpClient, host: String, label: String) {
        val thrown = try {
            val code = get(client, host)
            fail("$label pins unexpectedly accepted $host with HTTP $code")
            return
        } catch (e: java.io.IOException) {
            e
        }
        val pinFailure = pinningFailure(thrown)
        if (pinFailure == null) {
            thrown.printStackTrace()
            fail("$label $host failed, but not with a pinning failure: $thrown")
        }
        println("$label $host FAIL ${pinFailure!!.message?.lineSequence()?.first()} (surfaced as ${thrown.javaClass.simpleName})")
    }

    /** The exact production client from AppModule connects to every pinned host. */
    @Test
    fun productionPinsConnect() {
        assumeTrue(liveEnabled())
        val prod = AppModule.provideOkHttp()
        hosts.forEach { host ->
            val code = get(prod, host)
            println("PROD $host HTTPS $code")
            assertTrue(code in 100..599)
        }
    }

    /** v1.4.1 shipped YE1+YE2 only for *.ry.mk: that still matches up.ry.mk (back on YE1)
     *  but cannot connect to rd.ry.mk after the 2026-12-02 ZeroSSL switch. */
    @Test
    fun v141PinsFailOnRdRyMk() {
        assumeTrue(liveEnabled())
        val v141 = listOf(
            "sha256/brzvtCELCIZUo4sD/qPX0ccRtPsd3DY6RfmxpOU9oB4=",
            "sha256/s/tdAOmUzd8syaTuqfgGvFcn6DzA5Cmb+Vby1ST+U3Y=",
        )
        assertPinFailure(client(listOf("rd.ry.mk"), v141), "rd.ry.mk", "V1.4.1")
    }

    /** v1.4.2 shipped YE1+YE2+WE1+R4 for *.ry.mk: rd.ry.mk moved to ZeroSSL on 2026-12-02 and must reject it. */
    @Test
    fun v142PinsFailOnRdRyMk() {
        assumeTrue(liveEnabled())
        val v142 = listOf(
            "sha256/brzvtCELCIZUo4sD/qPX0ccRtPsd3DY6RfmxpOU9oB4=",
            "sha256/s/tdAOmUzd8syaTuqfgGvFcn6DzA5Cmb+Vby1ST+U3Y=",
            "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=",
            "sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=",
        )
        assertPinFailure(client(listOf("rd.ry.mk"), v142), "rd.ry.mk", "V1.4.2")
    }

    /** Each new ZeroSSL pin alone is enough for rd.ry.mk (intermediate and Sectigo E46 backup). */
    @Test
    fun zeroSslPinsEachConnectRdRyMk() {
        assumeTrue(liveEnabled())
        listOf(
            "ZeroSSL-CA2" to "sha256/xwyjb5aN7tSRWj02XSZa2cKGLxXLdKHUBfLT/7twjhQ=",
            "Sectigo-E46" to "sha256/sLVjNUaFYfW7n6EtgBeEpjOlcnBdNPMrZDRF36iwBdE=",
        ).forEach { (label, pin) ->
            val code = get(client(listOf("rd.ry.mk"), listOf(pin)), "rd.ry.mk")
            println("$label-ONLY rd.ry.mk HTTPS $code")
            assertTrue(code in 100..599)
        }
    }

    /** Each GTS pin alone is enough for lsky.ry.mk (currently on WE1; intermediate and root backup both work). */
    @Test
    fun gtsPinsEachConnectLskyRyMk() {
        assumeTrue(liveEnabled())
        listOf(
            "WE1" to "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=",
            "GTS-R4" to "sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=",
        ).forEach { (label, pin) ->
            val code = get(client(listOf("lsky.ry.mk"), listOf(pin)), "lsky.ry.mk")
            println("$label-ONLY lsky.ry.mk HTTPS $code")
            assertTrue(code in 100..599)
        }
    }

    /** Obsolete leaf pins (pre-v1.4.1 *.ry.mk leaves) are rejected by every ry.mk host. */
    @Test
    fun obsoleteLeafPinsFail() {
        assumeTrue(liveEnabled())
        val obsolete = listOf(
            "sha256/Nna/qm7tawbg1k2+WPynsaxzTVl+fpU2LLouasFdqP8=",
            "sha256/nWN7PSep5XDQdge5zK24CnCRXHr3KvzhKEGxsdqCX9E=",
            "sha256/lOsdd9qcRNoS+JkYZYpo5QwEoW4smzwhvpAPYORVkDk=",
        )
        listOf("rd.ry.mk", "up.ry.mk", "auth.ry.mk").forEach { host ->
            assertPinFailure(client(listOf(host), obsolete), host, "OBSOLETE")
        }
    }

    @Test
    fun websocketOpensWithProductionPins() {
        assumeTrue(liveEnabled())
        val opened = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>()
        val ws = AppModule.provideOkHttp().newWebSocket(
            Request.Builder().url("wss://rd.ry.mk/ws").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    println("WEBSOCKET rd.ry.mk OPEN HTTP ${response.code}")
                    opened.countDown()
                    webSocket.close(1000, "pin smoke complete")
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failure.set(t)
                    opened.countDown()
                }
            },
        )
        assertTrue("WebSocket did not open in 20 seconds", opened.await(20, TimeUnit.SECONDS))
        ws.cancel()
        assertNull("WebSocket failed: ${failure.get()}", failure.get())
    }
}
