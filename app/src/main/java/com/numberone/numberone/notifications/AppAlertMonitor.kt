package com.numberone.numberone.notifications

import android.content.Context
import com.numberone.numberone.core.localization.tr
import com.numberone.numberone.core.localization.trf
import com.numberone.numberone.di.AppContainer
import com.numberone.numberone.domain.model.isOpenStatus
import com.numberone.numberone.presentation.util.needsAdminAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object AppAlertMonitor {
    private const val PREFS = "numberone_seen_alerts"
    private const val ACTIVE_PREFS = "numberone_active_alerts"
    /** A verification-code notification is useless after its code window closes. */
    private const val SMS_CODE_NOTIFICATION_TIMEOUT_MS = 20L * 60L * 1000L

    private fun markActive(context: Context, key: String, id: Int) {
        context.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE).edit().putInt(key, id).apply()
    }

    /** Removes admin alerts whose item is no longer open (approved, rejected, or handled elsewhere). */
    private fun pruneInactive(context: Context, open: Set<String>, checkedPrefixes: Set<String>) {
        val sp = context.getSharedPreferences(ACTIVE_PREFS, Context.MODE_PRIVATE)
        val edit = sp.edit()
        sp.all.forEach { (key, value) ->
            val checked = checkedPrefixes.any { key.startsWith(it) }
            if (checked && key !in open && value is Int) {
                SmsNotifications.cancel(context, value)
                edit.remove(key)
            }
        }
        edit.apply()
    }

    private fun isNew(context: Context, key: String): Boolean {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.getBoolean(key, false)) return false
        sp.edit().putBoolean(key, true).apply()
        return true
    }

    suspend fun checkAndNotify(context: Context) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        SmsNotifications.ensureChannel(appCtx)
        if (!SmsNotifications.canPost(appCtx)) return@withContext

        // 1. Customer notifications (unread in-app alerts + new virtual SMS codes)
        runCatching {
            val notifs = AppContainer.engagementRepository.getMyNotifications().getOrNull().orEmpty()
            notifs.filter { it.isUnread }.take(5).forEach { n ->
                if (isNew(appCtx, "notif_${n.id}")) {
                    SmsNotifications.show(
                        context = appCtx,
                        id = ("notif_"+ n.id).hashCode(),
                        title = n.title.ifBlank { "Number One"},
                        body = n.body.ifBlank { tr("لديك إشعار جديد في التطبيق") }
                    )
                }
            }
        }

        runCatching {
            val latest = AppContainer.virtualNumberRepository.latestActivation().getOrNull()
            if (latest != null && !latest.smsCode.isNullOrBlank()) {
                val sig = "sms_${latest.activationId}_${latest.smsCode}"
                if (isNew(appCtx, sig)) {
                    SmsNotifications.show(
                        context = appCtx,
                        id = SmsNotifications.notifyId(latest.activationId),
                        title = tr("وصل رمز تحقق SMS جديد"),
                        body = trf("الرقم {0} • افتح التطبيق لقراءة الرمز.", latest.phone),
                        timeoutMs = SMS_CODE_NOTIFICATION_TIMEOUT_MS
                    )
                }
            }
        }

        // 2. Admin alerts. Each alert closes once its item is no longer open.
        val isAdmin = runCatching { AppContainer.userRepository.isAdmin().getOrDefault(false) }.getOrDefault(false)
        if (isAdmin) {
            val open = mutableSetOf<String>()
            val checked = mutableSetOf<String>()

            runCatching {
                val orders = AppContainer.adminRepository.listOrders().getOrNull()
                if (orders != null) {
                    checked += "adm_order_"
                    orders.filter { it.needsAdminAction() }.forEach { o ->
                        val key = "adm_order_${o.id}"
                        val nid = ("adm_order_"+ o.id).hashCode()
                        open += key
                        if (isNew(appCtx, key)) {
                            SmsNotifications.show(
                                context = appCtx,
                                id = nid,
                                title = tr("طلب رقم جديد يحتاج قرارك"),
                                body = trf("الخدمة: {0} • المبلغ: {1} USDT", o.serviceName.ifBlank { tr("رقم خاص") }, o.price)
                            )
                            markActive(appCtx, key, nid)
                        }
                    }
                }
            }

            runCatching {
                val shams = AppContainer.adminRepository.listShamCashTopUps().getOrNull()
                if (shams != null) {
                    checked += "adm_sham_"
                    shams.filter { isOpenStatus(it.status) && !it.receiptPath.isNullOrBlank() }.forEach { s ->
                        val key = "adm_sham_${s.id}"
                        val nid = ("adm_sham_"+ s.id).hashCode()
                        open += key
                        if (isNew(appCtx, key)) {
                            SmsNotifications.show(
                                context = appCtx,
                                id = nid,
                                title = tr("إيصال شام كاش جديد"),
                                body = trf("طلب شحن بقيمة {0} بانتظار المراجعة.", s.paidAmount)
                            )
                            markActive(appCtx, key, nid)
                        }
                    }
                }
            }

            runCatching {
                val deps = AppContainer.adminRepository.listDeposits().getOrNull()
                if (deps != null) {
                    checked += "adm_dep_"
                    deps.filter { isOpenStatus(it.status) && it.requestedAmount > 0.0 }.forEach { d ->
                        val key = "adm_dep_${d.id}"
                        val nid = ("adm_dep_"+ d.id).hashCode()
                        open += key
                        if (isNew(appCtx, key)) {
                            // Show the unit the user actually paid in, not a fixed "USDT".
                            val (title, body) = when (d.paymentMethod) {
                                "SHAM_CASH_SYP" -> tr("طلب إيداع ل.س جديد (شام كاش)") to
                                    trf("مبلغ {0} ل.س بانتظار التحقق.", d.paidAmount ?: d.requestedAmount)
                                "SHAM_CASH_USD" -> tr("طلب إيداع USD جديد (شام كاش)") to
                                    trf("مبلغ {0} USD بانتظار التحقق.", d.paidAmount ?: d.requestedAmount)
                                else -> tr("طلب إيداع USDT جديد") to
                                    trf("مبلغ {0} USDT بانتظار التحقق.", d.requestedAmount)
                            }
                            SmsNotifications.show(
                                context = appCtx,
                                id = nid,
                                title = title,
                                body = body
                            )
                            markActive(appCtx, key, nid)
                        }
                    }
                }
            }

            pruneInactive(appCtx, open, checked)
        }
    }
}
