package com.numberone.numberone.domain.repository

import com.numberone.numberone.domain.model.CardSecrets
import com.numberone.numberone.domain.model.IssueResult
import com.numberone.numberone.domain.model.VirtualCard
import com.numberone.numberone.domain.model.VirtualCardOrder
import com.numberone.numberone.domain.model.VirtualCardPackage

interface VirtualCardRepository {
    suspend fun packages(): Result<List<VirtualCardPackage>>
    suspend fun myOrders(): Result<List<VirtualCardOrder>>
    suspend fun myCards(): Result<List<VirtualCard>>

    /** Debits the wallet atomically and creates a pending order. The server sets the price. */
    suspend fun purchase(packageBalance: Double, packagePrice: Double, holderName: String): Result<VirtualCardOrder>

    /** Asks the server to fulfil a pending order (manual alert, or automatic issuance if enabled). */
    suspend fun requestIssue(orderId: String): Result<IssueResult>

    /** Fetches full card details for a card with a provider id. Results are not cached. */
    suspend fun revealDetails(cardId: String): Result<CardSecrets>
}
