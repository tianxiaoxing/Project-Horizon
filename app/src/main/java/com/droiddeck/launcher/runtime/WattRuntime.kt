package com.droiddeck.launcher.runtime

import android.content.Context
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Base64
import android.util.Log
import com.droiddeck.launcher.core.FileUtils
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import org.json.JSONObject

internal object WattRuntime {
    private const val TAG = "WattRuntime"
    private const val BASE = "/opt/horizon-watt"
    private const val APP = "$BASE/app"
    private const val STEAM_PROFILE = "$BASE/profile/steam"
    private const val DESKTOP_PROFILE = "$BASE/profile/desktop"
    private const val PORT = 26561
    private const val HOST = "127.0.0.1"
    private const val COMMUNITY = "steamcommunity.com"
    private const val CERT = "data/Steam++/Plugins/Accelerator/SteamTools.Certificate.cer"

    private fun preferences(context: Context) = context.getSharedPreferences("horizon_watt", Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = preferences(context).getBoolean("withSteam", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("withSteam", enabled).apply()
    }

    fun startDesktop(context: Context, root: File, environment: Map<String, String>): Process {
        require(!environment["DISPLAY"].isNullOrBlank()) { "Watt Toolkit needs an active desktop display" }
        return start(context, root, DESKTOP_PROFILE, environment, null)
    }

    fun startSteam(context: Context, root: File, log: File): Process =
        start(context, root, STEAM_PROFILE, emptyMap(), log)

    fun awaitSteamEnvironment(root: File, process: Process, starting: () -> Boolean): List<String>? {
        val profileDir = File(root, STEAM_PROFILE.removePrefix("/"))
        val certificate = File(profileDir, CERT)
        val nss = File(profileDir, "home/.pki/nssdb/cert9.db")
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (starting() && process.isAlive && SystemClock.elapsedRealtime() < deadline) {
            if (nss.isFile && certificate.isFile && answersWithCertificate(certificate)) {
                val pac = "function FindProxyForURL(url,host){" +
                    "if(host==='store.steampowered.com'||host==='$COMMUNITY'||host==='www.$COMMUNITY')" +
                    "return 'PROXY $HOST:$PORT; DIRECT';return 'DIRECT';}"
                val encoded = Base64.encodeToString(pac.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                return listOf("DD_WATT_STEAM_HOME=$STEAM_PROFILE/home",
                    "DD_WATT_STEAM_PAC=data:application/x-ns-proxy-autoconfig;base64,$encoded")
            }
            SystemClock.sleep(200)
        }
        return null
    }

    private fun start(context: Context, root: File, profile: String, display: Map<String, String>, log: File?): Process {
        val steam = log != null
        // PRoot expects the per-user path. The kernel can use either alias in process maps.
        val prootRoot = File(root.path.replaceFirst(Regex("^/data/data/"), "/data/user/0/"))
        val app = File(prootRoot, APP.removePrefix("/"))
        val profileDir = File(prootRoot, profile.removePrefix("/"))
        check(File(app, "horizon/watt-compat.so").isFile) { "Bundled Watt Toolkit is incomplete" }
        check(LinuxRuntime.prootSource(context) == LinuxRuntime.PROOT_PACK) { "Watt Toolkit needs the bundled Linux runtime" }

        for (directory in listOf("home", "config", "data", "cache", "tmp")) {
            val target = File(profileDir, directory)
            check(target.isDirectory || target.mkdirs()) { "Could not create the Watt Toolkit profile" }
        }
        Os.chmod(File(profileDir, "tmp").path, OsConstants.S_IRWXU)
        if (steam) {
            val general = File(profileDir, "data/Steam++/Settings/GeneralSettings.json")
            val options = if (general.isFile) JSONObject(general.readText()) else JSONObject()
            val settings = options.optJSONObject("GeneralSettings") ?: JSONObject().also { options.put("GeneralSettings", it) }
            settings.put("GPU", false)
            settings.put("NativeOpenGL", false)
            check(FileUtils.writeString(general, options.toString())) { "Could not prepare Watt Toolkit's background display" }
        }
        val settings = File(profileDir, "data/Steam++/Plugins/Accelerator/Settings/ProxySettings.json")
        val json = if (settings.isFile) JSONObject(settings.readText()) else JSONObject()
        val proxy = json.optJSONObject("ProxySettings") ?: JSONObject().also { json.put("ProxySettings", it) }
        proxy.put("ProxyMode", "System")
        proxy.put("SystemProxyIp", HOST)
        proxy.put("SystemProxyPortId", PORT)
        proxy.put("IsEnableScript", false)
        proxy.put("Socks5ProxyEnable", false)
        proxy.put("TwoLevelAgentEnable", false)
        proxy.put("ProgramStartupRunProxy", steam)
        check(FileUtils.writeString(settings, json.toString())) { "Could not save the Watt Toolkit proxy settings" }

        val hosts = File(profileDir, "hosts")
        File(prootRoot, "etc/hosts").copyTo(hosts, overwrite = true)
        val binds = mutableListOf("/dev", "/proc", "/sys", prootRoot.parentFile!!.path, "${app.path}:${app.path}",
            "${hosts.path}:/etc/hosts", "${File(app, "horizon/bin/pkexec").path}:/usr/bin/pkexec",
            "${File(profileDir, "tmp").path}:/hwt")
        if (app.path.startsWith("/data/user/0/")) {
            val otherAppPath = "/data/data/" + app.path.removePrefix("/data/user/0/")
            binds += "${app.path}:$otherAppPath!"
        }
        if (!steam) {
            val desktopRuntime = LinuxRuntime.lastBinds(context).lastOrNull { it.endsWith(":/run/droiddeck") }
            if (desktopRuntime != null) binds += desktopRuntime
        }
        val key = checkNotNull(ProotFastPath.key(prootRoot, binds)) { "Could not prepare Watt Toolkit's IPC mapping" }
        val command = LinuxRuntime.prootPrefix(context, prootRoot, APP).apply {
            binds.forEach { add("-b"); add(it) }
            addAll(listOf("/usr/bin/env", "-i", "HOME=$profile/home", "XDG_CONFIG_HOME=$profile/config",
                "XDG_DATA_HOME=$profile/data", "XDG_CACHE_HOME=$profile/cache", "TMPDIR=/hwt",
                "LANG=C.UTF-8", "XDG_CURRENT_DESKTOP=GNOME", "GSETTINGS_BACKEND=memory",
                "PATH=$APP/horizon/bin:/usr/local/bin:/usr/bin:/bin", "HORIZON_WATT_HOST_APP=${app.path}",
                "LD_LIBRARY_PATH=$APP",
                "LD_PRELOAD=$APP/horizon/watt-compat.so:/usr/local/lib/libddsession.so:${ProotFastPath.LIBRARY}"))
            // PRoot uses ! to preserve the destination spelling. The fast path takes literal paths.
            addAll(ProotFastPath.guestEnv(prootRoot, binds.map { it.removeSuffix("!") }, key))
            if (steam) {
                addAll(listOf("XDG_RUNTIME_DIR=/hwt", "LIBGL_ALWAYS_SOFTWARE=1", "GDK_BACKEND=x11"))
                add("$APP/horizon/watt-session")
            } else {
                add("XDG_RUNTIME_DIR=/run/droiddeck")
                listOf("DISPLAY", "XAUTHORITY").forEach { name -> display[name]?.let { add("$name=$it") } }
                add("/usr/bin/dbus-run-session")
                add("--")
            }
            add("$APP/Steam++")
        }
        return ProcessBuilder(command).directory(prootRoot).redirectErrorStream(true).apply {
            environment().apply {
                clear()
                put("PROOT_LOADER", LinuxRuntime.prootLoader(context).path)
                put("PROOT_TMP_DIR", LinuxRuntime.prootTempDir(context).path)
                ProotFastPath.hostEnv(key).let { (name, value) -> put(name, value) }
                LinuxRuntime.prootLibraryPath(context).takeIf { it.isNotEmpty() }?.let { put("LD_LIBRARY_PATH", it) }
            }
            if (log != null) redirectOutput(log)
        }.start()
    }

    private fun answersWithCertificate(certificate: File): Boolean = try {
        val ca = certificate.inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("Watt Toolkit", ca)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val tls = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
        Socket().use { socket ->
            socket.connect(InetSocketAddress(HOST, PORT), 250)
            socket.soTimeout = 800
            socket.getOutputStream().write("CONNECT $COMMUNITY:443 HTTP/1.1\r\nHost: $COMMUNITY:443\r\n\r\n".toByteArray(Charsets.US_ASCII))
            val response = socket.getInputStream()
            val headers = StringBuilder()
            while (!headers.endsWith("\r\n\r\n") && headers.length < 2048) {
                val byte = response.read()
                if (byte < 0) throw IOException("Watt Toolkit closed the connection")
                headers.append(byte.toChar())
            }
            if (!headers.startsWith("HTTP/1.1 200 ")) throw IOException("Watt Toolkit refused the connection")
            (tls.socketFactory.createSocket(socket, COMMUNITY, 443, false) as SSLSocket).use { verified ->
                verified.sslParameters = verified.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                verified.startHandshake()
            }
        }
        true
    } catch (e: Exception) {
        Log.d(TAG, "Watt Toolkit proxy is not ready: ${e.javaClass.simpleName}")
        false
    }
}
