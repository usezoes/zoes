package app.zoes.client

import kotlin.random.Random
import kotlinx.serialization.Serializable

/** What the phone keeps for one paired machine. */
@Serializable
data class Credentials(
    /** `name:port` of the machine's pocketd. */
    val host: String,
    val deviceToken: String,
    /** This phone's id on that machine, from `pair.ok`; it keys the record. */
    val deviceId: String,
    val machineName: String,
    /** The id this phone says hello with. */
    val clientId: String,
) {
    companion object {
        /** `android-<ms base36>-<8 random>`. */
        fun newClientId(nowMs: Long = System.currentTimeMillis(), random: Random = Random): String {
            val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
            val tail = (1..8).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
            return "android-${nowMs.toString(36)}-$tail"
        }
    }
}

/** Where every paired machine's credentials are kept; the app's own is backed by the Android Keystore. */
interface CredentialVault {
    fun all(): List<Credentials>

    fun save(credentials: Credentials)

    fun remove(deviceId: String)
}
