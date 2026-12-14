package dev.inkpatch

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import java.io.*
import java.security.KeyStore
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

class Disk(val dir: File, val limit: Long = 256L * 1024 * 1024) {
    fun save(key: String, value: Serializable) {
        dir.mkdirs()
        val tmp = File.createTempFile("write", null, dir)
        tmp.outputStream().buffered().use { out ->
            ObjectOutputStream(out).use { it.writeObject(value) }
        }
        check(tmp.renameTo(File(dir, key)))
        var size = 0L
        dir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.forEach {
                size += it.length()
                if (size > limit) it.delete()
            }
    }

    fun load(key: String) =
        runCatching {
                val f = File(dir, key)
                f.setLastModified(System.currentTimeMillis())
                ObjectInputStream(f.inputStream().buffered()).use { it.readObject() }
            }
            .getOrNull()

    @Synchronized
    fun clear(prefix: String = "") {
        dir.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
    }
}

class Store(context: Context) {
    val codeFont = File(context.noBackupFilesDir, "code.font")
    internal val compiler by lazy { Compiler(context.applicationContext) }
    val checker = File(context.applicationInfo.nativeLibraryDir, "libpatchtree_nav.so")
    internal val syntax = File(context.applicationInfo.nativeLibraryDir, "libpatchtree_syntax.so")
    internal val palettes by lazy {
        readPalettes(context.assets.open("themes.json").bufferedReader().use { it.readText() })
    }
    val prefs = context.getSharedPreferences("settings", 0)
    val cache = Disk(File(context.noBackupFilesDir, "cache"))
    internal val external = ExternalPackages(cache, checker)
    val indexes = Disk(File(context.noBackupFilesDir, "indexes"), 16L * 1024 * 1024)
    val work = Disk(File(context.noBackupFilesDir, "work"), Long.MAX_VALUE)

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    fun connect(id: String, token: String) {
        val key =
            keys().getKey(hash(id), null)
                ?: KeyGenerator.getInstance(KEY_ALGORITHM_AES, "AndroidKeyStore")
                    .apply {
                        init(
                            KeyGenParameterSpec.Builder(
                                    hash(id),
                                    PURPOSE_ENCRYPT or PURPOSE_DECRYPT,
                                )
                                .setBlockModes(BLOCK_MODE_GCM)
                                .setEncryptionPaddings(ENCRYPTION_PADDING_NONE)
                                .build()
                        )
                    }
                    .generateKey()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val data = cipher.iv + cipher.doFinal(token.toByteArray())
        check(
            prefs.edit().putString("account:$id", Base64.getEncoder().encodeToString(data)).commit()
        )
    }

    @Synchronized
    fun disconnect(id: String) {
        keys().deleteEntry(hash(id))
        prefs.edit().remove("account:$id").apply()
    }

    fun api(id: String): Api {
        val gh = id.startsWith("GitHub ")
        return Api(gh, Http(if (gh) "https://api.github.com" else id.split(' ')[1]) { secret(id) })
    }

    @Synchronized
    private fun secret(id: String): String {
        val data = Base64.getDecoder().decode(prefs.getString("account:$id", ""))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            keys().getKey(hash(id), null),
            GCMParameterSpec(128, data, 0, 12),
        )
        val raw = cipher.doFinal(data, 12, data.size - 12).decodeToString()
        if (!raw.startsWith("oauth:")) return raw
        var token = org.json.JSONObject(raw.removePrefix("oauth:"))
        if (token.getLong("expires") < System.currentTimeMillis() + 60000L) {
            token =
                gitlabToken(
                    Http(id.split(' ')[1]) { null },
                    token.getString("client"),
                    org.json
                        .JSONObject()
                        .put("grant_type", "refresh_token")
                        .put("refresh_token", token.getString("refresh_token")),
                )
            connect(id, "oauth:" + token)
        }
        return token.getString("access_token")
    }
}
