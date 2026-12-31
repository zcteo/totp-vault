package io.github.zcteo.totpvault

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * 加密存储：整个条目列表序列化后由 AndroidKeyStore 主 key 以 AES-256-GCM 加密，
 * 写入应用私有目录 vault.bin。每次保存生成新的随机 IV，并以“临时文件 + rename”原子替换。
 * 文件格式：MAGIC(4) | VERSION(1) | IV(12) | 密文+标签(16)
 */
object VaultStore {
    private const val FILE_NAME = "vault.bin"
    private const val MAGIC = "TVLT"
    private const val FORMAT_VERSION = 1
    private const val IV_SIZE = 12
    private const val TAG_BITS = 128

    private var cache: List<TotpEntry>? = null
    private val writeExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Synchronized
    fun entries(context: Context): List<TotpEntry> {
        cache?.let { return it }
        val loaded = readFile(context)
        cache = loaded
        return loaded
    }

    @Synchronized
    fun reload(context: Context): List<TotpEntry> {
        cache = null
        return entries(context)
    }

    fun find(context: Context, id: String?): TotpEntry? =
        if (id.isNullOrBlank()) null else entries(context).firstOrNull { it.id == id }

    /** 密钥（secret）相同的条目视为重复，返回 false 且不保存。 */
    @Synchronized
    fun add(context: Context, entry: TotpEntry): Boolean {
        val list = entries(context).toMutableList()
        if (list.any { sameIdentity(it, entry) }) return false
        list.add(entry)
        save(context, list)
        return true
    }

    /** 批量添加：跳过与已有条目或本批次重复的项，返回实际新增数量。 */
    @Synchronized
    fun addAll(context: Context, items: List<TotpEntry>): Int {
        val list = entries(context).toMutableList()
        var added = 0
        for (entry in items) {
            if (list.any { sameIdentity(it, entry) }) continue
            list.add(entry)
            added++
        }
        if (added > 0) save(context, list)
        return added
    }

    @Synchronized
    fun update(context: Context, entry: TotpEntry): Boolean {
        val list = entries(context).toMutableList()
        val index = list.indexOfFirst { it.id == entry.id }
        if (index < 0) throw LocalizedException(R.string.error_entry_not_found)
        if (list.any { it.id != entry.id && sameIdentity(it, entry) }) return false
        list[index] = entry
        save(context, list)
        return true
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        val list = entries(context).filterNot { it.id == id }
        save(context, list)
    }

    /** 调整条目顺序（长按拖动排序）；只接受与当前集合相同的条目。 */
    @Synchronized
    fun reorder(context: Context, ordered: List<TotpEntry>) {
        val current = entries(context)
        if (ordered.size != current.size) return
        if (ordered.map { it.id }.toSet() != current.map { it.id }.toSet()) return
        save(context, ordered)
    }

    /** 只看密钥：secret 相同即视为相同账户（重复）。 */
    private fun sameIdentity(a: TotpEntry, b: TotpEntry): Boolean = a.secret == b.secret

    /** 立即更新内存缓存，加密与 fsync 写盘放到后台单线程队列，避免调用方卡顿。 */
    private fun save(context: Context, list: List<TotpEntry>) {
        cache = list
        val appContext = context.applicationContext
        writeExecutor.execute {
            try {
                writeFile(appContext, list)
            } catch (e: Exception) {
                mainHandler.post {
                    Toast.makeText(
                        appContext,
                        appContext.getString(R.string.save_failed, e.displayMessage(appContext)),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    private fun writeFile(context: Context, list: List<TotpEntry>) {
        val target = File(context.filesDir, FILE_NAME)
        val tmp = File(context.filesDir, "$FILE_NAME.tmp")
        val encrypted = encrypt(serialize(list).toByteArray(Charsets.UTF_8))
        FileOutputStream(tmp).use { out ->
            out.write(encrypted)
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw LocalizedException(R.string.error_write_vault_failed)
        }
    }

    private fun readFile(context: Context): List<TotpEntry> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()
        val raw = file.readBytes()
        if (raw.size < 4 + 1 + IV_SIZE || String(raw, 0, 4, Charsets.US_ASCII) != MAGIC) {
            throw LocalizedException(R.string.error_vault_invalid_format)
        }
        val version = raw[4].toInt() and 0xFF
        if (version != FORMAT_VERSION) {
            throw LocalizedException(R.string.error_vault_unsupported_version, listOf(version))
        }
        val iv = raw.copyOfRange(5, 5 + IV_SIZE)
        val ciphertext = raw.copyOfRange(5 + IV_SIZE, raw.size)
        val plain = try {
            decrypt(iv, ciphertext).toString(Charsets.UTF_8)
        } catch (e: Exception) {
            throw LocalizedException(R.string.error_vault_decrypt_failed, cause = e)
        }
        return parse(plain)
    }

    private fun aad(version: Int): ByteArray = "$MAGIC:$version".toByteArray(Charsets.UTF_8)

    private fun encrypt(payload: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(MasterKey.CIPHER_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, MasterKey.getOrCreate())
        cipher.updateAAD(aad(FORMAT_VERSION))
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(payload)
        return ByteArray(4 + 1 + iv.size + ciphertext.size).apply {
            MAGIC.toByteArray(Charsets.US_ASCII).copyInto(this, 0)
            this[4] = FORMAT_VERSION.toByte()
            iv.copyInto(this, 5)
            ciphertext.copyInto(this, 5 + iv.size)
        }
    }

    private fun decrypt(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(MasterKey.CIPHER_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, MasterKey.getOrCreate(), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad(FORMAT_VERSION))
        return cipher.doFinal(ciphertext)
    }

    private fun serialize(entries: List<TotpEntry>): String {
        val arr = JSONArray()
        entries.forEach { arr.put(it.toJson()) }
        return JSONObject().put("version", FORMAT_VERSION).put("entries", arr).toString()
    }

    private fun parse(text: String): List<TotpEntry> {
        val root = JSONObject(text)
        val arr = root.optJSONArray("entries") ?: JSONArray()
        val list = ArrayList<TotpEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            list.add(TotpEntry.fromJson(obj))
        }
        return list
    }
}
