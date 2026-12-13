package com.numberone.numberone.data.repository

import com.numberone.numberone.core.log.AppLog
import com.numberone.numberone.data.remote.SupabaseVirtualCardDataSource
import com.numberone.numberone.domain.model.CardSecrets
import com.numberone.numberone.domain.model.IssueResult
import com.numberone.numberone.domain.model.VirtualCard
import com.numberone.numberone.domain.model.VirtualCardOrder
import com.numberone.numberone.domain.model.VirtualCardPackage
import com.numberone.numberone.domain.repository.VirtualCardRepository

class VirtualCardRepositoryImpl(
    private val source: SupabaseVirtualCardDataSource = SupabaseVirtualCardDataSource()
) : VirtualCardRepository {

    override suspend fun packages(): Result<List<VirtualCardPackage>> =
        runCatching { source.packages() }.onFailure { fail("packages") }

    override suspend fun myOrders(): Result<List<VirtualCardOrder>> =
        runCatching { source.myOrders() }.onFailure { fail("orders") }

    override suspend fun myCards(): Result<List<VirtualCard>> =
        runCatching { source.myCards() }.onFailure { fail("cards") }

    override suspend fun purchase(packageBalance: Double, packagePrice: Double, holderName: String): Result<VirtualCardOrder> =
        runCatching { source.purchase(ADS_FUNDING_TIER, packageBalance, packagePrice, holderName.trim()) }
            .onFailure { fail("purchase") }

    override suspend fun requestIssue(orderId: String): Result<IssueResult> =
        runCatching { source.issue(orderId) }.onFailure { fail("issue") }

    override suspend fun revealDetails(cardId: String): Result<CardSecrets> =
        runCatching { source.reveal(cardId) }.onFailure { fail("reveal") }

    // Log the operation and the exception type only. Never the message or any payload.
    private fun fail(operation: String) {
        AppLog.warn("VirtualCards", "$operation failed")
    }

    private companion object {
        const val ADS_FUNDING_TIER = "ads_funding"
    }
}
