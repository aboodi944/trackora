package com.example.data

/**
 * Reminders (Trackora 1.x Reminders): one read-only list of what needs attention, built from the
 * local reservation, loan, license and stock records. Nothing here writes data.
 */
enum class ReminderKind { PICKUP, LOAN, LICENSE, WARRANTY, STOCK }
enum class ReminderLevel { URGENT, SOON }

data class Reminder(
    val kind: ReminderKind,
    val level: ReminderLevel,
    val id: String,
    val title: String,
    /** Date the reminder is about (yyyy-MM-dd), or "" for stock. */
    val date: String,
    /** Days from today to [date]; negative when past. For stock, units below minimum. */
    val days: Long
)

object ReminderRules {
    const val PICKUP_DAYS = 7L
    /** Expired warranties stay on the list for this many days, then drop off. */
    const val WARRANTY_EXPIRED_DAYS = 30L

    /** Scope every typed input before projecting custody IDs. Room already scopes its queries. */
    fun buildForWorkspace(
        workspaceId: String,
        today: String,
        reservations: List<AssetReservation>,
        loans: List<CustodyLoan>,
        activeCustody: List<ActiveCustody>,
        licenses: List<SoftwareLicense>,
        stock: List<Consumable>,
        financials: List<AssetFinancials> = emptyList(),
        assets: List<AssetEntity> = emptyList()
    ): List<Reminder> = build(
        today = today,
        reservations = reservations.filter { it.workspaceId == workspaceId },
        loans = loans.filter { it.workspaceId == workspaceId },
        activeAssignments = activeCustody.asSequence()
            .filter { it.workspaceId == workspaceId }.map { it.assignmentEventId }.toSet(),
        licenses = licenses.filter { it.workspaceId == workspaceId },
        stock = stock.filter { it.workspaceId == workspaceId },
        financials = financials.filter { it.workspaceId == workspaceId },
        assets = assets.filter { it.workspaceId == workspaceId }
    )

    /** Legacy pure entry point: callers must already scope [activeAssignments] to their loans. */
    fun build(
        today: String,
        reservations: List<AssetReservation>,
        loans: List<CustodyLoan>,
        activeAssignments: Set<String>,
        licenses: List<SoftwareLicense>,
        stock: List<Consumable>,
        financials: List<AssetFinancials> = emptyList(),
        assets: List<AssetEntity> = emptyList()
    ): List<Reminder> {
        val out = mutableListOf<Reminder>()
        reservations.filter { it.isUpcoming(today) }.forEach { r ->
            val days = LicenseRules.daysUntil(r.pickupDate, today) ?: return@forEach
            if (days <= PICKUP_DAYS) out += Reminder(ReminderKind.PICKUP,
                if (days <= 0) ReminderLevel.URGENT else ReminderLevel.SOON, r.id, "${r.assetTag} · ${r.recipient}", r.pickupDate, days)
        }
        loans.filter { it.assignmentEventId in activeAssignments }.forEach { l ->
            val days = LicenseRules.daysUntil(l.dueDate, today) ?: return@forEach
            when (LoanRules.standing(l, today)) {
                LoanStanding.OVERDUE -> out += Reminder(ReminderKind.LOAN, ReminderLevel.URGENT, l.assignmentEventId,
                    "${l.assetTag} · ${l.personName}", l.dueDate, days)
                LoanStanding.DUE_SOON -> out += Reminder(ReminderKind.LOAN, ReminderLevel.SOON, l.assignmentEventId,
                    "${l.assetTag} · ${l.personName}", l.dueDate, days)
                LoanStanding.ON_TIME -> Unit
            }
        }
        licenses.filter { !it.archived }.forEach { s ->
            val days = LicenseRules.daysUntil(s.renewalDate, today) ?: return@forEach
            when (LicenseRules.renewalState(s, today)) {
                RenewalState.EXPIRED -> out += Reminder(ReminderKind.LICENSE, ReminderLevel.URGENT, s.id, s.name, s.renewalDate, days)
                RenewalState.DUE_SOON -> out += Reminder(ReminderKind.LICENSE, ReminderLevel.SOON, s.id, s.name, s.renewalDate, days)
                else -> Unit
            }
        }
        val liveAssets = assets.filter { !it.isArchived }.associateBy { it.workspaceId to it.id }
        financials.forEach { f ->
            val asset = liveAssets[f.workspaceId to f.assetId] ?: return@forEach
            val days = LicenseRules.daysUntil(f.warrantyExpires, today) ?: return@forEach
            when (FinancialRules.warrantyState(f, today)) {
                WarrantyState.EXPIRED -> if (days >= -WARRANTY_EXPIRED_DAYS) out += Reminder(ReminderKind.WARRANTY,
                    ReminderLevel.URGENT, asset.id, "${asset.assetTag} · ${asset.manufacturer} ${asset.model}".trim(), f.warrantyExpires, days)
                WarrantyState.EXPIRING -> out += Reminder(ReminderKind.WARRANTY, ReminderLevel.SOON, asset.id,
                    "${asset.assetTag} · ${asset.manufacturer} ${asset.model}".trim(), f.warrantyExpires, days)
                else -> Unit
            }
        }
        stock.filter { it.isLow }.forEach { c ->
            out += Reminder(ReminderKind.STOCK, if (c.quantity == 0L) ReminderLevel.URGENT else ReminderLevel.SOON,
                c.id, "${c.name} · ${c.location}", "", c.minimum - c.quantity)
        }
        return out.sortedWith(compareBy({ it.level }, { it.date.ifEmpty { "9999" } }, { it.kind }, { it.title.lowercase() }))
    }
}
