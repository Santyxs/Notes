package com.santos.tareas

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Comprueba si hay una nueva versión publicada como GitHub Release en el
 * repositorio del proyecto y, si la hay, descarga el APK directamente
 * (sin pasar por el navegador) desde la propia app, y abre el instalador.
 *
 * Cada push a `main` genera automáticamente (vía GitHub Actions) un Release
 * público con tag "v<versionCode>" y el APK adjunto como asset.
 */
object UpdateManager {

    private const val REPO_OWNER = "Santyxs"
    private const val REPO_NAME = "Notes"
    private const val LATEST_RELEASE_URL =
        "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"


    data class UpdateInfo(
        val versionCode: Int,
        val tagName: String,
        val downloadUrl: String,
        val releaseNotes: String
    )

    sealed class CheckResult {
        data class UpdateAvailable(val info: UpdateInfo) : CheckResult()
        object UpToDate : CheckResult()
        data class Error(val message: String) : CheckResult()
    }

    /** Consulta el último Release en GitHub. Debe llamarse en un hilo de fondo. */
    fun checkForUpdate(context: Context): CheckResult {
        return try {
            val json = fetchJson(LATEST_RELEASE_URL)
                ?: return CheckResult.Error(context.getString(R.string.actualizacion_error_red))

            val tagName = json.optString("tag_name", "")
            val remoteVersionCode = tagName.trim().removePrefix("v").toIntOrNull()
                ?: return CheckResult.Error(context.getString(R.string.actualizacion_error_formato))

            val currentVersionCode = BuildConfig.VERSION_CODE

            if (remoteVersionCode <= currentVersionCode) {
                return CheckResult.UpToDate
            }

            val assets = json.optJSONArray("assets")
            var apkUrl: String? = null
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name", "")
                    if (name.endsWith(".apk")) {
                        apkUrl = asset.optString("browser_download_url").ifEmpty { null }
                        break
                    }
                }
            }

            if (apkUrl == null) {
                return CheckResult.Error(context.getString(R.string.actualizacion_error_apk))
            }

            CheckResult.UpdateAvailable(
                UpdateInfo(
                    versionCode = remoteVersionCode,
                    tagName = tagName,
                    downloadUrl = apkUrl,
                    releaseNotes = json.optString("body", "")
                )
            )
        } catch (e: Exception) {
            CheckResult.Error(context.getString(R.string.actualizacion_error_red))
        }
    }

    private fun fetchJson(urlString: String): JSONObject? {
        val connection = URL(urlString).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null

            val reader = BufferedReader(InputStreamReader(connection.inputStream))
            val text = reader.use { it.readText() }
            JSONObject(text)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Descarga el APK desde la propia app informando del progreso (0-100).
     * Debe llamarse en un hilo de fondo.
     */
    fun downloadUpdate(context: Context, info: UpdateInfo, onProgress: (Int) -> Unit): File? {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val outFile = File(dir, "update.apk")
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(info.downloadUrl).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = true
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null

            val totalSize = connection.contentLength
            var totalRead = 0L

            connection.inputStream.use { input ->
                outFile.outputStream().use { output ->
                    val buffer = ByteArray(8 * 1024)
                    var lastProgress = -1
                    while (true) {
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) break
                        output.write(buffer, 0, bytesRead)
                        totalRead += bytesRead
                        if (totalSize > 0) {
                            val progress = (totalRead * 100 / totalSize).toInt()
                            if (progress != lastProgress) {
                                lastProgress = progress
                                onProgress(progress)
                            }
                        }
                    }
                }
            }
            // Una descarga cortada daría un APK corrupto: no se ofrece instalarlo.
            if (totalSize > 0 && totalRead != totalSize.toLong()) {
                outFile.delete()
                null
            } else {
                outFile
            }
        } catch (e: Exception) {
            outFile.delete()
            null
        } finally {
            connection?.disconnect()
        }
    }

    /** Abre el instalador del sistema para el APK ya descargado. */
    fun installApk(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
    }
}
