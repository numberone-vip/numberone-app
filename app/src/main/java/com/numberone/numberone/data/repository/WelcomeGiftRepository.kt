package com.numberone.numberone.data.repository

import com.numberone.numberone.data.remote.supabase.SupabaseClientProvider

import com.numberone.numberone.data.remote.supabase.rpcRaw

import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The gift number is decided and stored on the server. The app only displays it. */
data class WelcomeGift(val phoneNumber: String)

object WelcomeGiftRepository {
    /** Returns the user's gift, claiming one if eligible. Null when there is no gift. */
    suspend fun getOrClaim(): WelcomeGift? {
        val raw = SupabaseClientProvider.client.postgrest.rpcRaw("get_or_claim_welcome_gift")
        val obj = Json.parseToJsonElement(raw).jsonObject
        val available = obj["available"]?.jsonPrimitive?.content == "true"
        if (!available) return null
        val phone = obj["phone_number"]?.takeIf { it !is JsonPrimitive || it.isString }?.jsonPrimitive?.content
        return phone?.takeIf { it.isNotBlank() }?.let { WelcomeGift(it) }
    }
}
