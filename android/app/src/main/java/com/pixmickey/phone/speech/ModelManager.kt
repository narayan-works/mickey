package com.pixmickey.phone.speech

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object ModelManager {
    private const val PARAKEET_DIR_NAME = "parakeet-tdt-0.6b-v2-int8"
    private const val PARAKEET_BASE_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/main"

    val PARAKEET_FILES = listOf(
        "encoder.int8.onnx",
        "decoder.int8.onnx",
        "joiner.int8.onnx",
        "tokens.txt"
    )

    private const val ZIPFORMER_DIR_NAME = "streaming-zipformer-en-int8"
    private const val ZIPFORMER_BASE_URL =
        "https://huggingface.co/csukuangfj/sherpa-onnx-streaming-zipformer-en-2023-06-26/resolve/main"

    val ZIPFORMER_FILES = listOf(
        "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
        "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
        "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx",
        "tokens.txt"
    )

    fun resolveModelDir(context: Context): File? =
        resolveDir(context, PARAKEET_DIR_NAME, PARAKEET_FILES)

    fun resolveZipformerDir(context: Context): File? =
        resolveDir(context, ZIPFORMER_DIR_NAME, ZIPFORMER_FILES)

    fun isModelAvailable(context: Context): Boolean = resolveModelDir(context) != null

    fun isZipformerAvailable(context: Context): Boolean = resolveZipformerDir(context) != null

    private fun resolveDir(context: Context, dirName: String, files: List<String>): File? {
        val candidates = listOfNotNull(
            File(context.filesDir, "models/$dirName"),
            context.getExternalFilesDir("models")?.let { File(it, dirName) }
        )
        return candidates.firstOrNull { dir ->
            files.all { name ->
                val f = File(dir, name)
                f.exists() && f.length() > 0L
            }
        }
    }

    suspend fun downloadModel(
        context: Context,
        onProgress: (String) -> Unit
    ): Result<File> = downloadFiles(context, PARAKEET_DIR_NAME, PARAKEET_BASE_URL, PARAKEET_FILES, onProgress)

    suspend fun downloadZipformer(
        context: Context,
        onProgress: (String) -> Unit
    ): Result<File> = downloadFiles(context, ZIPFORMER_DIR_NAME, ZIPFORMER_BASE_URL, ZIPFORMER_FILES, onProgress)

    private suspend fun downloadFiles(
        context: Context,
        dirName: String,
        baseUrl: String,
        files: List<String>,
        onProgress: (String) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val targetDir = File(context.filesDir, "models/$dirName").apply { mkdirs() }
            for ((idx, fileName) in files.withIndex()) {
                val dest = File(targetDir, fileName)
                if (dest.exists() && dest.length() > 0L) continue

                val tmp = File(targetDir, "$fileName.tmp")
                onProgress("Downloading $fileName (${idx + 1}/${files.size})...")

                val conn = (URL("$baseUrl/$fileName").openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15_000
                    readTimeout = 30_000
                }
                val totalBytes = conn.contentLengthLong
                var downloaded = 0L
                var lastPct = -1

                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100) / totalBytes).toInt()
                                if (pct != lastPct && pct % 5 == 0) {
                                    lastPct = pct
                                    onProgress("Downloading $fileName ($pct%)...")
                                }
                            } else {
                                val mb = downloaded / (1024 * 1024)
                                onProgress("Downloading $fileName (${mb} MB)...")
                            }
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                if (!tmp.renameTo(dest)) {
                    throw IllegalStateException("Failed to rename $fileName.tmp")
                }
            }
            onProgress("Model ready")
            targetDir
        }
    }
}
