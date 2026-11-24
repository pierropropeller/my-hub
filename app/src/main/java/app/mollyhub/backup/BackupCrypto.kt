package app.mollyhub.backup

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class WrongPasswordException : Exception("匯出密碼不對")

/** Password-based encryption for the tokens in an export: PBKDF2-SHA256 → AES-256-GCM. */
object BackupCrypto {
    private const val ITERATIONS = 210_000
    private val rng = SecureRandom()

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    fun encrypt(plain: ByteArray, password: String, iterations: Int = ITERATIONS): JSONObject {
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(password, salt, iterations), GCMParameterSpec(128, iv))
        val b64 = Base64.getEncoder()
        return JSONObject().put("kdf", "PBKDF2WithHmacSHA256").put("iterations", iterations)
            .put("salt", b64.encodeToString(salt)).put("iv", b64.encodeToString(iv))
            .put("data", b64.encodeToString(c.doFinal(plain)))
    }

    fun decrypt(o: JSONObject, password: String): ByteArray {
        val d = Base64.getDecoder()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(password, d.decode(o.getString("salt")), o.getInt("iterations")),
            GCMParameterSpec(128, d.decode(o.getString("iv"))))
        return try { c.doFinal(d.decode(o.getString("data"))) } catch (e: javax.crypto.AEADBadTagException) { throw WrongPasswordException() }
    }
}
