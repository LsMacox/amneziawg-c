/*
 * AwgParamsSync — авто-подтягивание obfs-параметров с сервера (форк для vpn-config).
 *
 * Зачем: на сервере включена СУТОЧНАЯ ротация обфускации AmneziaWG (Jc/Jmin/Jmax/
 * S1-4/H1-4/I1 меняются каждый день в 04:00 UTC). Статичный конфиг в приложении
 * после ротации перестаёт подходить → handshake падает. Этот модуль периодически
 * тянет актуальные obfs с того же params.json, что и роутер/canary, и применяет
 * их к активному туннелю БЕЗ ручного ре-импорта.
 *
 * PSK/ключи НЕ трогаем — телефон не участвует в PSK-ротации (она router-only).
 * Меняем только obfs-строки [Interface]. Эквивалент роутерного awg-params-pull /
 * canary-awg-sync, но внутри Android-клиента.
 */
package org.amnezia.awg.util

import android.util.Log
import org.amnezia.awg.backend.Tunnel
import org.amnezia.awg.config.Config
import org.amnezia.awg.model.TunnelManager
import java.io.BufferedReader
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL

object AwgParamsSync {
    private const val TAG = "AwgParamsSync"

    // params.json текущей ротации (CF-домен — анти-throttle на мобиле, как canary).
    // Подставляется под конкретный инстанс (token). Можно вынести в настройки позже.
    const val PARAMS_URL =
        "https://c.alwesai.shop/sub/4ef181417955c6d1132080ac-params.json"

    // конфиг-ключ → ключ в params.json.  Числовые и строковые отдельно.
    private val NUM = listOf(
        "Jc" to "jc", "Jmin" to "jmin", "Jmax" to "jmax",
        "S1" to "s1", "S2" to "s2", "S3" to "s3", "S4" to "s4",
    )
    private val STR = listOf(
        "H1" to "h1", "H2" to "h2", "H3" to "h3", "H4" to "h4", "I1" to "i1",
    )

    private fun fetch(url: String): String? = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
        }
        if (c.responseCode == 200)
            c.inputStream.bufferedReader().use { it.readText() }
        else null
    } catch (e: Exception) {
        Log.w(TAG, "fetch failed: ${e.message}")
        null
    }

    private fun jsonNum(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)

    private fun jsonStr(json: String, key: String): String? =
        Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(json)?.groupValues?.get(1)

    // вернуть conf-текст с заменёнными obfs-строками (PSK/ключи/endpoint не трогаем).
    private fun applyObfs(confText: String, json: String): String {
        var t = confText
        for ((ck, jk) in NUM) jsonNum(json, jk)?.let { v ->
            t = Regex("(?m)^$ck\\s*=.*$").replace(t, "$ck = $v")
        }
        for ((ck, jk) in STR) jsonStr(json, jk)?.let { v ->
            t = Regex("(?m)^$ck\\s*=.*$").replace(t, "$ck = ${Regex.escapeReplacement(v)}")
        }
        return t
    }

    /** Синхронизировать obfs всех ПОДНЯТЫХ туннелей с сервером. true = что-то применили. */
    suspend fun sync(tunnelManager: TunnelManager): Boolean {
        val json = fetch(PARAMS_URL) ?: return false
        var changed = false
        for (tunnel in tunnelManager.getTunnels()) {
            if (tunnel.state != Tunnel.State.UP) continue
            val cfg = tunnel.config ?: continue
            val oldIface = cfg.getInterface().toAwgQuickString()
            val newText = applyObfs(cfg.toAwgQuickString(), json)
            val newCfg = try {
                Config.parse(BufferedReader(StringReader(newText)))
            } catch (e: Exception) {
                Log.w(TAG, "reparse failed for ${tunnel.name}: ${e.message}")
                continue
            }
            if (newCfg.getInterface().toAwgQuickString() != oldIface) {
                Log.i(TAG, "obfs changed for ${tunnel.name} → re-applying")
                // setTunnelConfig дергает backend.setState(tunnel, state, cfg):
                // если туннель UP — переустанавливает с новым obfs (reconnect).
                tunnelManager.setTunnelConfig(tunnel, newCfg)
                changed = true
            }
        }
        return changed
    }
}
