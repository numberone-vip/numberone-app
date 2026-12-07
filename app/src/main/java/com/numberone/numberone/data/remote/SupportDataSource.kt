package com.numberone.numberone.data.remote

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class SupportMessageDto(
    val id: String,
    val user_id: String? = null,
    val contact_email: String? = null,
    val sender_role: String,
    val message_text: String,
    val is_read: Boolean = false,
    val created_at: String
)

@Serializable
private data class NewSupportMessage(
    val user_id: String? = null,
    val contact_email: String? = null,
    val sender_role: String,
    val message_text: String
)

/** Support chat data access. RLS on support_messages is the security boundary. */
object SupportDataSource {
    private const val TABLE = "support_messages"
    private val client get() = SupabaseClientProvider.client

    /** Customer: own messages only (enforced by RLS). */
    suspend fun myMessages(): List<SupportMessageDto> {
        val uid = client.auth.currentUserOrNull()?.id ?: return emptyList()
        return client.from(TABLE).select {
            filter { eq("user_id", uid) }
            order("created_at", Order.ASCENDING)
        }.decodeList<SupportMessageDto>()
    }

    suspend fun sendAsCustomer(text: String) {
        val uid = client.auth.currentUserOrNull()?.id ?: error("not signed in")
        client.from(TABLE).insert(NewSupportMessage(user_id = uid, sender_role = "user", message_text = text))
    }

    /** Guest (password recovery): goes through the rate-limited RPC. Returns the stored message id. */
    suspend fun submitGuestMessage(email: String, text: String): String =
        client.postgrest.rpc(
            "submit_guest_support_message",
            buildJsonObject {
                put("p_email", email)
                put("p_message", text)
            }
        ).decodeAs<String>()

    /** Admin: newest messages across all customers and guests (RLS allows admins only). */
    suspend fun adminRecentMessages(limit: Long = 500): List<SupportMessageDto> =
        client.from(TABLE).select {
            order("created_at", Order.DESCENDING)
            limit(limit)
        }.decodeList<SupportMessageDto>()

    suspend fun adminReply(target: SupportMessageDto, text: String) {
        client.from(TABLE).insert(
            NewSupportMessage(
                user_id = target.user_id,
                contact_email = target.contact_email,
                sender_role = "admin",
                message_text = text
            )
        )
    }

    suspend fun markRead(id: String) {
        client.from(TABLE).update({ set("is_read", true) }) {
            filter { eq("id", id) }
        }
    }
}
