package com.example.speech

import android.content.Context
import android.util.Log
import com.example.data.VoskLanguageModel
import com.example.data.VoskModelStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

private const val TAG = "VoskModelManager"

class VoskModelManager(private val context: Context) {

    private val modelsRootDir: File
        get() = File(context.filesDir, "vosk_models").apply { mkdirs() }

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val _modelStatuses = MutableStateFlow<Map<String, VoskModelStatus>>(emptyMap())
    val modelStatuses: StateFlow<Map<String, VoskModelStatus>> = _modelStatuses.asStateFlow()

    suspend fun refreshStatusesAsync() = withContext(Dispatchers.IO) {
        refreshStatuses()
    }

    fun refreshStatuses() {
        val map = VoskLanguageModel.entries.associate { model ->
            val dir = resolveModelDir(model)
            val status = if (dir != null) {
                VoskModelStatus.Ready(dir.absolutePath)
            } else {
                VoskModelStatus.NotDownloaded
            }
            model.id to status
        }
        _modelStatuses.value = map
    }

    fun resolveModelDir(model: VoskLanguageModel): File? {
        val target = File(modelsRootDir, model.folderName)
        if (isValidVoskModelDir(target)) return target
        val nested = File(target, model.folderName)
        if (isValidVoskModelDir(nested)) return nested
        return null
    }

    private fun isValidVoskModelDir(dir: File): Boolean {
        if (!dir.exists() || !dir.isDirectory) return false
        val hasConf = File(dir, "conf").exists()
        val hasAm = File(dir, "am").exists()
        return hasConf && hasAm
    }

    private fun updateStatus(modelId: String, status: VoskModelStatus) {
        _modelStatuses.value = _modelStatuses.value.toMutableMap().apply {
            put(modelId, status)
        }
    }

    suspend fun downloadAndInstall(model: VoskLanguageModel): Result<String> =
        withContext(Dispatchers.IO) {
            val zipFile = File(modelsRootDir, "${model.id}.zip.part")
            val extractStagingDir = File(modelsRootDir, "${model.id}_staging")
            val finalDir = File(modelsRootDir, model.folderName)

            try {
                updateStatus(model.id, VoskModelStatus.Downloading(0f, 0f, 0f))

                val request = Request.Builder().url(model.downloadUrl).build()
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IllegalStateException("Lỗi tải xuống HTTP ${response.code}")
                    }
                    val body = response.body ?: throw IllegalStateException("Phản hồi tải về rỗng")
                    val totalBytes = body.contentLength()
                    val totalMb = if (totalBytes > 0) totalBytes / (1024f * 1024f) else 0f

                    body.byteStream().use { input ->
                        FileOutputStream(zipFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            var bytesReadTotal = 0L
                            var lastEmitMs = 0L
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                bytesReadTotal += read

                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L) {
                                    lastEmitMs = now
                                    val progress = if (totalBytes > 0) {
                                        (bytesReadTotal.toFloat() / totalBytes).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    updateStatus(
                                        model.id,
                                        VoskModelStatus.Downloading(
                                            progress = progress,
                                            downloadedMb = bytesReadTotal / (1024f * 1024f),
                                            totalMb = totalMb
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                updateStatus(model.id, VoskModelStatus.Extracting)
                extractStagingDir.deleteRecursively()
                extractStagingDir.mkdirs()

                val canonicalStaging = extractStagingDir.canonicalPath
                ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        val outFile = File(extractStagingDir, entry.name)
                        if (!outFile.canonicalPath.startsWith(canonicalStaging + File.separator)) {
                            throw SecurityException("Đường dẫn tệp nén không hợp lệ: ${entry.name}")
                        }
                        if (entry.isDirectory) {
                            outFile.mkdirs()
                        } else {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { fos ->
                                while (true) {
                                    val count = zis.read(buffer)
                                    if (count == -1) break
                                    fos.write(buffer, 0, count)
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }

                finalDir.deleteRecursively()
                val candidates = extractStagingDir.listFiles()?.filter { it.isDirectory }.orEmpty()
                val sourceDir = if (candidates.size == 1 && isValidVoskModelDir(candidates.first())) {
                    candidates.first()
                } else {
                    extractStagingDir
                }

                if (!isValidVoskModelDir(sourceDir)) {
                    throw IllegalStateException("Gói mô hình Vosk không hợp lệ sau khi giải nén.")
                }

                if (!sourceDir.renameTo(finalDir)) {
                    sourceDir.copyRecursively(finalDir, overwrite = true)
                    extractStagingDir.deleteRecursively()
                }

                zipFile.delete()
                extractStagingDir.deleteRecursively()

                updateStatus(model.id, VoskModelStatus.Ready(finalDir.absolutePath))
                Result.success(finalDir.absolutePath)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to install Vosk model ${model.id}", e)
                zipFile.delete()
                extractStagingDir.deleteRecursively()
                val msg = e.localizedMessage ?: "Không thể tải mô hình ngoại tuyến."
                updateStatus(model.id, VoskModelStatus.Error(msg))
                Result.failure(e)
            }
        }

    suspend fun deleteModel(model: VoskLanguageModel) = withContext(Dispatchers.IO) {
        File(modelsRootDir, model.folderName).deleteRecursively()
        updateStatus(model.id, VoskModelStatus.NotDownloaded)
    }
}
