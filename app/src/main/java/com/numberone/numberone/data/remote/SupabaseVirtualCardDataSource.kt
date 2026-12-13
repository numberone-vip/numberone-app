package com.numberone.numberone.data.remote

import com.numberone.numberone.domain.model.CardSecrets
import com.numberone.numberone.domain.model.IssueResult
import com.numberone.numberone.domain.model.VirtualCard
import com.numberone.numberone.domain.model.VirtualCardOrder
import com.numberone.numberone.domain.model.VirtualCardPackage
import io.github.jan.supabase.functions.functions
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.ktor.client.call.body
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Thin Supabase layer. No logging here: responses can contain card data. */
class SupabaseVirtualCardDataSource {
    private val supabase = SupabaseClientProvider.client

    suspend fun packages(): List<VirtualCardPackage> =
        rpcJson.decodeFromString<List<VirtualCardPackage>>(supabase.postgrest.from("ads_funding_packages").select().data)
            .filter { it.isActive }
            .sortedBy { it.balanceUsd }

    suspend fun myOrders(): List<VirtualCardOrder> =
        supabase.postgrest.from("virtual_card_orders").select {
            order(column = "created_at", order = Order.DESCENDING)
        }.data.let { rpcJson.decodeFromString<List<VirtualCardOrder>>(it) }

    suspend fun myCards(): List<VirtualCard> =
        supabase.postgrest.from("virtual_cards").select {
            order(column = "created_at", order = Order.DESCENDING)
        }.data.let { rpcJson.decodeFromString<List<VirtualCard>>(it) }

    suspend fun purchase(tier: String, cardBalance: Double, price: Double, holderName: String): VirtualCardOrder =
        supabase.postgrest.rpcDecode<VirtualCardOrder>(
            "purchase_virtual_card",
            buildJsonObject {
                put("p_tier", tier)
                put("p_card_balance", cardBalance)
                put("p_price", price)
                put("p_holder_name", holderName)
            }
        )

    suspend fun issue(orderId: String): IssueResult {
        val response = supabase.functions.invoke(
            function = "issue-virtual-card",
            body = buildJsonObject { put("order_id", orderId) }
        )
        return response.body<IssueResult>()
    }

    suspend fun reveal(cardId: String): CardSecrets {
        val response = supabase.functions.invoke(
            function = "get-virtual-card-details",
            body = buildJsonObject { put("card_id", cardId) }
        )
        return response.body<CardSecrets>()
    }
}
