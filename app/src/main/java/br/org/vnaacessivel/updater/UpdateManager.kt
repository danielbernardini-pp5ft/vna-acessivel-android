package br.org.vnaacessivel.updater

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import br.org.vnaacessivel.BuildConfig
import br.org.vnaacessivel.ui.UpdateActivity
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class UpdateState(
    val latestVersionCode: Int = 0,
    val latestVersionName: String = "",
    val apkPath: String = "",
    val notes: String = "",
    val message: String = "",
    val lastCheckedAt: Long = 0L,
) {
    val isReady: Boolean
        get() = latestVersionCode > BuildConfig.VERSION_CODE && apkPath.isNotEmpty() && File(apkPath).isFile
}

enum class InstallResult {
    STARTED,
    NEEDS_UNKNOWN_SOURCES_PERMISSION,
    NO_APK,
}

object UpdateManager {

    private const val PREFS = "vna_update_state"
    private const val CHANNEL_ID = "vna_updates"
    private const val NOTIFICATION_ID = 4201
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private val lock = Any()

    fun manifestUrl(): String = BuildConfig.UPDATE_MANIFEST_URL.trim()

    fun state(context: Context): UpdateState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return UpdateState(
            latestVersionCode = prefs.getInt("latest_version_code", 0),
            latestVersionName = prefs.getString("latest_version_name", "").orEmpty(),
            apkPath = prefs.getString("apk_path", "").orEmpty(),
            notes = prefs.getString("notes", "").orEmpty(),
            message = prefs.getString("message", "").orEmpty(),
            lastCheckedAt = prefs.getLong("last_checked_at", 0L),
        )
    }

    private fun saveState(context: Context, state: UpdateState) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("latest_version_code", state.latestVersionCode)
            .putString("latest_version_name", state.latestVersionName)
            .putString("apk_path", state.apkPath)
            .putString("notes", state.notes)
            .putString("message", state.message)
            .putLong("last_checked_at", state.lastCheckedAt)
            .apply()
    }

    fun shouldPrompt(context: Context, versionCode: Int): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getInt("prompted_version_code", 0) < versionCode
    }

    fun markPrompted(context: Context, versionCode: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("prompted_version_code", versionCode)
            .apply()
    }

    /**
     * Verifica o manifesto, baixa o APK quando há versão nova e verifica o SHA-256.
     * Bloqueante: deve rodar fora da thread principal.
     */
    fun checkAndDownloadBlocking(context: Context): UpdateState = synchronized(lock) {
        val checkedAt = System.currentTimeMillis()
        val checker = UpdateChecker(
            manifestUrl = manifestUrl(),
            currentVersionCode = BuildConfig.VERSION_CODE,
        )
        val result = checker.check()
        val newState = when (result) {
            UpdateCheckResult.NotConfigured -> UpdateState(
                message = "Endereço de atualizações não configurado neste build. " +
                    "Configure vnaUpdateUrl ao gerar o aplicativo.",
                lastCheckedAt = checkedAt,
            )
            is UpdateCheckResult.UpToDate -> UpdateState(
                message = "Você já está na versão mais recente (${BuildConfig.VERSION_NAME}).",
                lastCheckedAt = checkedAt,
            )
            is UpdateCheckResult.Error -> {
                val previous = state(context)
                if (previous.isReady) {
                    previous.copy(
                        message = "Não foi possível verificar atualizações agora " +
                            "(${result.message}). A versão ${previous.latestVersionName} já está " +
                            "baixada e verificada; toque em Instalar atualização.",
                        lastCheckedAt = checkedAt,
                    )
                } else {
                    UpdateState(message = result.message, lastCheckedAt = checkedAt)
                }
            }
            is UpdateCheckResult.Available -> handleAvailable(context, result.manifest, checkedAt)
        }
        saveState(context, newState)
        if (newState.isReady) {
            postUpdateNotification(context, newState)
        }
        newState
    }

    private fun handleAvailable(context: Context, manifest: UpdateManifest, checkedAt: Long): UpdateState {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        val apkFile = File(dir, "vna-acessivel-${manifest.versionCode}.apk")
        return try {
            if (!isValidCachedApk(apkFile, manifest.sha256)) {
                downloadApk(manifest, apkFile)
            }
            UpdateState(
                latestVersionCode = manifest.versionCode,
                latestVersionName = manifest.versionName,
                apkPath = apkFile.absolutePath,
                notes = manifest.releaseNotes,
                message = "Atualização ${manifest.versionName} baixada e verificada. Toque em Instalar atualização.",
                lastCheckedAt = checkedAt,
            )
        } catch (exc: Exception) {
            UpdateState(
                message = "Falha ao baixar a atualização: ${exc.message ?: "erro desconhecido"}",
                lastCheckedAt = checkedAt,
            )
        }
    }

    private fun isValidCachedApk(file: File, expectedSha256: String?): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (expectedSha256 == null) return true
        return sha256OfFile(file) == expectedSha256
    }

    private fun downloadApk(manifest: UpdateManifest, destination: File) {
        val temp = File(destination.parentFile, destination.name + ".part")
        if (temp.exists()) temp.delete()
        val connection = URL(manifest.apkUrl).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", "VnaAcessivel-Updater")
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            if (connection.contentLengthLong > MAX_APK_BYTES) {
                throw IllegalStateException("APK maior que o limite permitido.")
            }
            var total = 0L
            connection.inputStream.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        if (total > MAX_APK_BYTES) {
                            throw IllegalStateException("APK maior que o limite permitido.")
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (total <= 0L) throw IllegalStateException("Download vazio.")
            if (manifest.sha256 != null && sha256OfFile(temp) != manifest.sha256) {
                throw IllegalStateException("O SHA-256 do APK não confere com o manifesto.")
            }
            if (destination.exists()) destination.delete()
            if (!temp.renameTo(destination)) {
                temp.copyTo(destination, overwrite = true)
                temp.delete()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256OfFile(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun postUpdateNotification(context: Context, state: UpdateState) {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        ensureChannel(context)
        val intent = Intent(context, UpdateActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Atualização do VNA Acessível")
            .setContentText("Versão ${state.latestVersionName} disponível. Toque para instalar.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Versão ${state.latestVersionName} baixada e verificada." +
                        if (state.notes.isNotEmpty()) " ${state.notes}" else ""
                )
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Sem permissão de notificação: o aviso aparece ao abrir o aplicativo.
        }
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Atualizações do aplicativo",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Avisos de versões novas baixadas e prontas para instalar."
        }
        manager.createNotificationChannel(channel)
    }

    /** Abre o instalador do Android; o usuário confirma a instalação na tela do sistema. */
    fun install(context: Context): InstallResult {
        val current = state(context)
        val apk = File(current.apkPath)
        if (!current.isReady || !apk.isFile) return InstallResult.NO_APK
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return InstallResult.NEEDS_UNKNOWN_SOURCES_PERMISSION
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return InstallResult.STARTED
    }

    fun currentVersionLabel(): String = "Versão instalada: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
}
