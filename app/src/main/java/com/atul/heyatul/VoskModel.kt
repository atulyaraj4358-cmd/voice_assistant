package com.atul.heyatul

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** Downloads the small offline English model used only for the "Hey Atul" wake word. */
object VoskModel {
    const val NAME = "vosk-model-small-en-us-0.15"
    private const val ZIP_URL = "https://alphacephei.com/vosk/models/${NAME}.zip"

    fun dir(c: Context) = File(c.filesDir, NAME)

    fun ready(c: Context) = File(dir(c), "am").exists() && File(dir(c), "conf").exists()

    fun download(c: Context, onProgress: (Int) -> Unit) {
        val zip = File(c.cacheDir, "model.zip")
        val conn = URL(ZIP_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 30000
        val total = conn.contentLength.toLong()

        conn.inputStream.use { input ->
            zip.outputStream().use { out ->
                val buf = ByteArray(65536)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) onProgress((done * 90 / total).toInt())
                }
            }
        }

        val root = c.filesDir.canonicalPath
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var e = zin.nextEntry
            while (e != null) {
                val f = File(c.filesDir, e.name)
                if (!f.canonicalPath.startsWith(root)) throw Exception("Bad zip entry")
                if (e.isDirectory) {
                    f.mkdirs()
                } else {
                    f.parentFile?.mkdirs()
                    f.outputStream().use { zin.copyTo(it) }
                }
                e = zin.nextEntry
            }
        }
        zip.delete()
        onProgress(100)
    }
}
