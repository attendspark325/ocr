package ai.scriptum.ocr.data.repo

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GuestPresenceRepository @Inject constructor(
    private val database: FirebaseDatabase,
) {
    private val _status = MutableStateFlow("Offline")
    val status: StateFlow<String> = _status.asStateFlow()

    private var connectedRef: DatabaseReference? = null
    private var presenceRef: DatabaseReference? = null
    private var connectionListener: ValueEventListener? = null
    private var activeUid: String? = null

    @Synchronized
    fun start(uid: String) {
        if (activeUid == uid && connectionListener != null) return
        stop()
        activeUid = uid
        val ownPresence = database.getReference("presence").child(uid)
        val connection = database.getReference(".info/connected")
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                if (snapshot.getValue(Boolean::class.javaObjectType) != true) {
                    _status.value = "Offline"
                    return
                }
                _status.value = "Connecting"
                ownPresence.onDisconnect().setValue(presenceValue("offline"))
                    .addOnSuccessListener {
                        ownPresence.setValue(presenceValue("online"))
                            .addOnSuccessListener { _status.value = "Online" }
                            .addOnFailureListener { _status.value = "Error: ${it.message ?: "presence write failed"}" }
                    }
                    .addOnFailureListener { _status.value = "Error: ${it.message ?: "disconnect handler failed"}" }
            }

            override fun onCancelled(error: DatabaseError) {
                _status.value = "Error: ${error.message}"
            }
        }
        connectedRef = connection
        presenceRef = ownPresence
        connectionListener = listener
        _status.value = "Connecting"
        connection.addValueEventListener(listener)
    }

    @Synchronized
    fun stop() {
        presenceRef?.setValue(presenceValue("offline"))
        connectionListener?.let { listener -> connectedRef?.removeEventListener(listener) }
        connectedRef = null
        presenceRef = null
        connectionListener = null
        activeUid = null
        _status.value = "Offline"
    }

    fun reportFailure(message: String) {
        _status.value = "Error: $message"
    }

    private fun presenceValue(state: String): Map<String, Any> = mapOf(
        "state" to state,
        "lastChanged" to ServerValue.TIMESTAMP,
    )
}
