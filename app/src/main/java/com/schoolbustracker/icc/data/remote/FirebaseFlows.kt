package com.schoolbustracker.icc.data.remote

import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.Query as RtdbQuery
import com.google.firebase.database.ValueEventListener
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** Lifecycle-friendly listeners: the Firebase listener is removed as soon as the collector stops. */
fun Query.snapshots(): Flow<QuerySnapshot> = callbackFlow {
    val reg = addSnapshotListener { snap, err ->
        if (err != null) close(err) else if (snap != null) trySend(snap)
    }
    awaitClose { reg.remove() }
}

fun DocumentReference.snapshots(includeMetadata: Boolean = false): Flow<DocumentSnapshot> = callbackFlow {
    val mode = if (includeMetadata) MetadataChanges.INCLUDE else MetadataChanges.EXCLUDE
    val reg = addSnapshotListener(mode) { snap, err ->
        if (err != null) close(err) else if (snap != null) trySend(snap)
    }
    awaitClose { reg.remove() }
}

class RtdbException(val error: DatabaseError) : Exception(error.message)

fun RtdbQuery.values(): Flow<DataSnapshot> = callbackFlow {
    val l = object : ValueEventListener {
        override fun onDataChange(snapshot: DataSnapshot) { trySend(snapshot) }
        override fun onCancelled(error: DatabaseError) { close(RtdbException(error)) }
    }
    addValueEventListener(l)
    awaitClose { removeEventListener(l) }
}
