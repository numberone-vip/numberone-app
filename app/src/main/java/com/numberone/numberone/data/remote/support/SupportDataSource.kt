package com.numberone.numberone.data.remote.support

import com.numberone.numberone.core.diagnostics.ConflictForensicsEngine
import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

@Serializable
data class SupportMessageDto(
    val id: String,
    val user_id: String? = null,
    val contact_email: String? = null,
    val thread_id: String? = null,
    val sender_role: String,
    val message_text: String,
    val is_read: Boolean = false,
    val created_at: String
)

/** One conversation for the admin inbox (a thread). */
@Serializable
data class SupportThreadDto(
    val thread_id: String,
    val thread_key: String,
    val thread_user_id: String? = null,
    val guest_email: String? = null,
    val customer_email: String? = null,
    val thread_status: String = "open",
    val last_message: String = "",
    val last_at: String = "",
    val unread_count: Int = 0
)

@Serializable
private data class NewSupportMessage(
    val user_id: String? = null,
    val contact_email: String? = null,
    val thread_id: String? = null,
    val sender_role: String,
    val message_text: String
)

/**
 * Thrown when a support call cannot be made because there is no valid signed-in session,
 * or the session is still rejected after one refresh attempt.
 *
 * Polling loops MUST catch this and stop (do not retry). Re-start polling only after
 * the user signs in again.
 */
class SupportSessionExpiredException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Support chat data access. RLS and the RPCs are the security boundary.
 *
 * Every authenticated call goes through [authed], which:
 *  1. skips the request entirely (throws [SupportSessionExpiredException]) when there is no session,
 *     so anonymous calls never reach Postgres as the `anon` role;
 *  2. on a 401 / permission-denied failure, refreshes the session once and retries once;
 *  3. if still unauthorized, throws [SupportSessionExpiredException] so callers stop polling.
 */
object SupportDataSource {
    private const val TABLE = "support_messages"
    private val client get() = SupabaseClientProvider.client

    /** True when the error is an authorization failure (HTTP 401 or Postgres 42501 permission denied). */
    private fun Throwable.isAuthFailure(): Boolean {
        val msg = (message ?: "").lowercase()
        return msg.contains("401") ||
            msg.contains("unauthorized") ||
            msg.contains("jwt") ||
            msg.contains("permission denied") ||
            msg.contains("42501")
    }

    /**
     * Runs [block] only with a valid session. Refreshes once on auth failure, then gives up.
     */
    private suspend fun <T> authed(block: suspend () -> T): T {
        if (client.auth.currentSessionOrNull() == null) {
            throw SupportSessionExpiredException("not signed in")
        }
        return try {
            SupabaseClientProvider.withAuth { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!e.isAuthFailure()) throw e

            // Exactly one refresh attempt.
            val refreshed = try {
                client.auth.refreshCurrentSession()
                client.auth.currentSessionOrNull() != null
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                false
            }
            if (!refreshed) throw SupportSessionExpiredException("session refresh failed", e)

            try {
                SupabaseClientProvider.withAuth { block() }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e2: Exception) {
                if (e2.isAuthFailure()) {
                    val traceId = ConflictForensicsEngine.newTraceId("support_auth")
                        ConflictForensicsEngine.recordApiResult(
                            traceId = traceId,
                            source = "SupportDataSource.authed",
                            httpCode = 401,
                            hasSessionToken = client.auth.currentSessionOrNull() != null,
                            detail = e2.message ?: "still unauthorized after refresh"
                        )
                        throw SupportSessionExpiredException("still unauthorized after refresh", e2)
                }
                throw e2
            }
        }
    }

    /** Customer: own messages across threads, oldest first (RLS). Empty when signed out. */
    suspend fun myMessages(): List<SupportMessageDto> {
        val uid = client.auth.currentUserOrNull()?.id ?: return emptyList()
        return authed {
            client.from(TABLE).select {
                filter { eq("user_id", uid) }
                order("created_at", Order.ASCENDING)
            }.decodeList<SupportMessageDto>()
        }
    }

    suspend fun sendAsCustomer(text: String) {
        val uid = client.auth.currentUserOrNull()?.id ?: error("not signed in")
        authed {
            client.from(TABLE).insert(NewSupportMessage(user_id = uid, sender_role = "user", message_text = text))
        }
    }

    /** Customer: 'open', 'closed' or 'none' for their latest conversation. */
    suspend fun myThreadStatus(): String = authed {
        client.postgrest.rpc("support_my_thread_status", buildJsonObject {}).decodeAs<String>()
    }

    suspend fun unreadCount(): Int = authed {
        client.postgrest.rpc("support_unread_count", buildJsonObject {}).decodeAs<Int>()
    }

    suspend fun markCustomerRead(ids: List<String>) {
        if (ids.isEmpty()) return
        authed {
            client.postgrest.rpc("support_mark_read_customer", buildJsonObject {
                putJsonArray("p_ids") { ids.forEach { add(JsonPrimitive(it)) } }
            })
            Unit
        }
    }

    /**
     * Either side: refresh presence (used for the "online" indicator).
     * Throws [SupportSessionExpiredException] when signed out; the caller's poll loop must stop.
     */
    suspend fun heartbeat() {
        authed {
            client.postgrest.rpc("support_heartbeat", buildJsonObject {})
            Unit
        }
    }

    /** Customer: is the support team active in the last 60 seconds? */
    suspend fun adminOnline(): Boolean = authed {
        client.postgrest.rpc("support_admin_online", buildJsonObject {}).decodeAs<Boolean>()
    }

    /** Admin: is this customer active in the last 60 seconds? */
    suspend fun customerOnline(userId: String): Boolean = authed {
        client.postgrest.rpc("support_customer_online", buildJsonObject { put("p_user", userId) }).decodeAs<Boolean>()
    }

    /** Guest (password recovery): rate-limited RPC. Returns the stored message id. No session required. */
    suspend fun submitGuestMessage(email: String, text: String): String =
        client.postgrest.rpc("submit_guest_support_message", buildJsonObject {
            put("p_email", email)
            put("p_message", text)
        }).decodeAs<String>()

    /** Admin: conversation inbox, newest activity first. */
    suspend fun adminThreads(): List<SupportThreadDto> = authed {
        client.postgrest.rpc("admin_support_threads", buildJsonObject {}).decodeList<SupportThreadDto>()
    }

    /** Admin: messages of one conversation, oldest first. */
    suspend fun threadMessages(threadId: String): List<SupportMessageDto> = authed {
        client.from(TABLE).select {
            filter { eq("thread_id", threadId) }
            order("created_at", Order.ASCENDING)
        }.decodeList<SupportMessageDto>()
    }

    /** Admin: total unread customer messages (badge on the support tab). */
    suspend fun adminUnreadTotal(): Int = authed {
        client.postgrest.rpc("admin_unread_total", buildJsonObject {}).decodeAs<Int>()
    }

    /** Admin: reply inside a conversation. */
    suspend fun adminReply(thread: SupportThreadDto, text: String) {
        authed {
            client.from(TABLE).insert(
                NewSupportMessage(
                    user_id = thread.thread_user_id,
                    contact_email = thread.guest_email,
                    thread_id = thread.thread_id,
                    sender_role = "admin",
                    message_text = text
                )
            )
        }
    }

    /** Admin: close a conversation now. Returns true when it was open. */
    suspend fun closeThread(threadId: String): Boolean = authed {
        client.postgrest.rpc("admin_close_support_thread", buildJsonObject { put("p_thread", threadId) }).decodeAs<Boolean>()
    }

    suspend fun markRead(id: String) {
        authed {
            client.from(TABLE).update({ set("is_read", true) }) {
                filter { eq("id", id) }
            }
            Unit
        }
    }
}
