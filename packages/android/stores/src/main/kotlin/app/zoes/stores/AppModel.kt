package app.zoes.stores

import app.zoes.client.CredentialVault
import app.zoes.client.Credentials
import app.zoes.client.Pairer
import app.zoes.client.PairingLink
import app.zoes.client.PairingResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient

/** Every machine this phone is paired with. Used from `scope`'s thread only. */
class AppModel(
    private val vault: CredentialVault,
    private val scope: CoroutineScope,
    private val phoneName: String,
    private val http: OkHttpClient = OkHttpClient(),
    private val drafts: Drafts = Drafts.None,
) {
    private val _hosts = MutableStateFlow<List<HostModel>>(emptyList())
    private val _selected = MutableStateFlow<String?>(null)

    val hosts: StateFlow<List<HostModel>> = _hosts.asStateFlow()

    /** The machine the home screen shows, by its device id. */
    val selected: StateFlow<String?> = _selected.asStateFlow()

    fun host(id: String?) = hosts.value.firstOrNull { it.id == id }

    fun start() {
        if (hosts.value.isNotEmpty()) return
        vault.all().sortedBy { it.machineName.lowercase() }.forEach(::open)
    }

    fun select(id: String) {
        if (host(id) != null) _selected.value = id
    }

    /** Pairing again with a machine replaces its old record. */
    suspend fun pair(link: PairingLink): PairingResult {
        val result = Pairer.pair(link.host, link.code, phoneName, http)
        if (result is PairingResult.Paired) {
            hosts.value.filter { it.credentials.host == link.host }.forEach { forget(it.id) }
            val credentials = Credentials(link.host, result.ok.token, result.ok.deviceId, link.name, Credentials.newClientId())
            vault.save(credentials)
            _selected.value = open(credentials).id
        }
        return result
    }

    /** Drops the machine from this phone. The machine still lists the phone until it is removed there. */
    fun forget(id: String) {
        val host = host(id) ?: return
        host.stop()
        vault.remove(id)
        drafts.forget(id)
        _hosts.value -= host
        if (_selected.value == id) _selected.value = hosts.value.firstOrNull()?.id
    }

    /** A machine whose link ended for good is dialed again from nothing: it may have been updated since. */
    fun restart(id: String) {
        val old = host(id) ?: return
        old.stop()
        val host = HostModel(old.credentials, scope, http, drafts)
        _hosts.value = hosts.value.map { if (it === old) host else it }
        host.start()
    }

    /** The app came to the front: a link that sat through the background is dialed at once. */
    fun foregrounded() = hosts.value.forEach { it.reconnectNow() }

    private fun open(credentials: Credentials): HostModel {
        val host = HostModel(credentials, scope, http, drafts)
        _hosts.value += host
        if (_selected.value == null) _selected.value = host.id
        host.start()
        return host
    }
}
